package uniffi.concat_mobile

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lines two recordings of one moment up by their sound, for cuts between cameras. The method is the
 * desktop's (concat-media's sync.rs): each recording becomes how sharply it gets louder, a hundred
 * times a second, which two microphones in one room agree on even when their levels differ. The two
 * series are slid over one another coarsely, then finely about the best places.
 */
object SoundSync {
    private const val FINE = 100
    private const val COARSE = 10
    private const val CANDIDATES = 5
    private const val ENOUGH = 0.25f

    /** The other recording's time t is heard at the reference's t + [seconds]; [score] is 0..1. */
    data class Lag(val seconds: Double, val score: Float)

    private fun onsets(samples: FloatArray, rate: Int): FloatArray {
        val hop = max(rate / FINE, 1)
        val rises = FloatArray(samples.size / hop)
        var before = 0f
        for (step in rises.indices) {
            var sum = 0f
            for (i in step * hop until (step + 1) * hop) sum += samples[i] * samples[i]
            val level = ln(sqrt(sum / hop) + 1e-3f)
            if (step > 0) rises[step] = max(level - before, 0f)
            before = level
        }
        if (rises.isNotEmpty()) {
            val mean = rises.sum() / rises.size
            for (i in rises.indices) rises[i] -= mean
        }
        return rises
    }

    private fun likeness(reference: FloatArray, other: FloatArray, lag: Int, least: Int): Float? {
        val fromReference = max(lag, 0)
        val fromOther = max(-lag, 0)
        val overlap = min(reference.size - fromReference, other.size - fromOther)
        if (overlap < max(least, 1)) return null
        var both = 0f
        var a = 0f
        var b = 0f
        for (i in 0 until overlap) {
            val x = reference[fromReference + i]
            val y = other[fromOther + i]
            both += x * y
            a += x * x
            b += y * y
        }
        return if (a > 0f && b > 0f) both / sqrt(a * b) else null
    }

    /**
     * Where [other] falls in [reference], both mono at [rate], no further than [maxLag] seconds
     * either way. Null when nothing is alike enough to trust, or either is too short to tell.
     */
    fun lag(reference: FloatArray, other: FloatArray, rate: Int, maxLag: Double): Lag? {
        val a = onsets(reference, rate)
        val b = onsets(other, rate)
        val shorter = min(a.size, b.size)
        if (shorter < 2 * FINE) return null
        val least = max(shorter / 4, 2 * FINE)
        val limit = (max(maxLag, 0.0) * FINE).toInt()
        fun binned(series: FloatArray) = FloatArray((series.size + COARSE - 1) / COARSE) { bin ->
            var sum = 0f
            for (i in bin * COARSE until min((bin + 1) * COARSE, series.size)) sum += series[i]
            sum
        }
        val roughA = binned(a)
        val roughB = binned(b)
        val roughLimit = limit / COARSE
        val rough = (-roughLimit..roughLimit).mapNotNull { at ->
            likeness(roughA, roughB, at, least / COARSE)?.let { it to at }
        }.sortedByDescending { it.first }
        var best: Pair<Float, Int>? = null
        for ((_, at) in rough.take(CANDIDATES)) {
            for (step in at * COARSE - COARSE..at * COARSE + COARSE) {
                if (abs(step) > limit) continue
                val score = likeness(a, b, step, least) ?: continue
                if (best == null || score > best.first) best = score to step
            }
        }
        return best?.takeIf { it.first >= ENOUGH }?.let { Lag(it.second.toDouble() / FINE, it.first) }
    }

    /** Sound that runs forwards at the timeline's own pace, which lining up needs. */
    fun canSync(clip: ClipView): Boolean =
        !MediaKind.isPhoto(clip.sourcePath) && !clip.frozen && !clip.reversed && clip.speedCurve.size < 2 &&
            abs(clip.playbackRate - 1.0) < 1e-6

    /** The main-track clip the overlay [moving] lies over most, else the longest. */
    fun reference(clips: List<ClipView>, moving: ClipView): ClipView? =
        clips.filter { it.lane == 0u && it.id != moving.id && canSync(it) }.maxWithOrNull(
            compareBy<ClipView> {
                max(0.0, min(it.start + it.duration, moving.start + moving.duration) - max(it.start, moving.start))
            }.thenBy { it.duration },
        )

    /**
     * Moves the second camera [movingId] to where it was heard against [referenceId]. A head that
     * would fall before the timeline's start is cut off. Its sound goes silent, so that one
     * microphone is heard through every switch between the cameras.
     */
    fun place(project: EditProject, referenceId: String, movingId: String, seconds: Double): EditProject {
        val reference = project.clips.firstOrNull { it.id == referenceId } ?: error("Klip acuan tidak ada.")
        val moving = project.clips.firstOrNull { it.id == movingId } ?: error("Klip tidak ada.")
        val wanted = reference.start + seconds
        val cut = max(0.0, -wanted)
        require(cut < moving.duration - 0.1) { "Rekaman kedua selesai sebelum timeline dimulai." }
        val placed = moving.copy(
            start = max(0.0, wanted),
            duration = moving.duration - cut,
            sourceOffset = moving.sourceOffset + cut,
            volume = 0.0,
            motionVolume = emptyList(),
        )
        return project.copy(clips = project.clips.map { if (it.id == movingId) placed else it.copy() })
    }

    private fun isCamera(clip: ClipView): Boolean = clip.lane != 0u && !MediaKind.isPhoto(clip.sourcePath)

    private fun covers(clip: ClipView, atSec: Double): Boolean =
        atSec > clip.start - 0.05 && atSec < clip.start + clip.duration - 0.05

    /** The overlay rows that hold video, each one a further camera beside the main track. */
    fun cameraLanes(clips: List<ClipView>): List<UInt> = clips.filter(::isCamera).map { it.lane }.distinct().sorted()

    /** The camera on screen at [atSec]: the highest overlay that is showing, else the main track (0). */
    fun liveCamera(clips: List<ClipView>, atSec: Double): UInt =
        clips.filter { isCamera(it) && !it.off && covers(it, atSec) }.maxOfOrNull { it.lane } ?: 0u

    /**
     * Cuts to the camera on row [lane] (0 for the main track) from [atSec] on: that camera shows and
     * every other one is hidden, until the next cut already made.
     */
    fun switchTo(project: EditProject, lane: UInt, atSec: Double): EditProject {
        val here = project.clips.filter { isCamera(it) && covers(it, atSec) }
        require(lane == 0u || here.any { it.lane == lane }) { "Kamera itu tidak punya rekaman di titik ini." }
        var edited = project
        for (clip in here) {
            val hidden = clip.lane != lane
            if (clip.off != hidden) edited = setOffFrom(edited, clip.id, atSec, hidden)
        }
        return edited
    }

    private fun setOffFrom(project: EditProject, clipId: String, atSec: Double, off: Boolean): EditProject {
        val clip = project.clips.first { it.id == clipId }
        if (atSec - clip.start <= 0.05) {
            return project.copy(clips = project.clips.map { if (it.id == clipId) it.copy(off = off) else it.copy() })
        }
        val cut = EditOps.split(project, clipId, atSec)
        val before = project.clips.mapTo(HashSet()) { it.id }
        val tail = cut.clips.first { it.id !in before && it.start > clip.start + 0.025 }
        return cut.copy(clips = cut.clips.map { if (it.id == tail.id) it.copy(off = off) else it })
    }

    /**
     * Switches cameras at [atSec]: from there on the overlay [clipId] is hidden if it was showing,
     * and showing if it was hidden.
     */
    fun switchAt(project: EditProject, clipId: String, atSec: Double): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: error("Klip tidak ada.")
        require(clip.lane != 0u) { "Pilih kamera kedua di overlay." }
        val local = atSec - clip.start
        require(local > -0.05 && local < clip.duration - 0.05) { "Geser playhead ke dalam kamera kedua." }
        if (local <= 0.05) return project.copy(clips = project.clips.map { if (it.id == clipId) it.copy(off = !it.off) else it.copy() })
        val cut = EditOps.split(project, clipId, atSec)
        val before = project.clips.mapTo(HashSet()) { it.id }
        val tail = cut.clips.first { it.id !in before && it.start > clip.start + 0.025 }
        return cut.copy(clips = cut.clips.map { if (it.id == tail.id) it.copy(off = !it.off) else it })
    }
}
