package uniffi.concat_mobile

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class AudioItem(
    val id: String,
    val sourcePath: String,
    val start: Double,
    val duration: Double,
    val sourceOffset: Double,
    val volume: Double,
    val fadeIn: Double,
    val fadeOut: Double,
    val playbackRate: Double = 1.0,
    val pitchPreserve: Boolean = true,
    /** Volume keyframes, seconds from [start]; when present they replace [volume]. */
    val volumeKeys: List<Pair<Double, Double>> = emptyList(),
    /** A [VoiceStyle] name, or "" for the voice as recorded. */
    val voice: String = "",
)

data class TransitionCut(
    val id: String,
    val atSec: Double,
    val duration: Double,
    val outgoingId: String? = null,
    val incomingId: String? = null,
    /** Key from [TransitionStyle]. */
    val type: String = "dissolve",
)

internal data class TransitionBoundary(val outgoing: ClipView, val incoming: ClipView) {
    val atSec: Double get() = incoming.start
    val maxDuration: Double get() = minOf(outgoing.duration, incoming.duration, 2.0)
}

data class EditProject(
    val clips: List<ClipView>,
    val texts: List<TextOverlayItem>,
    val effects: List<String>,
    val video: VideoInfo,
    val watermark: Boolean = false,
    val audios: List<AudioItem> = emptyList(),
    val transitions: List<TransitionCut> = emptyList(),
    val speedPreset: String = "Normal",
    val coverImagePath: String = "",
    /** Timeline moments, in seconds, to cut and line things up against. */
    val markers: List<Double> = emptyList(),
    /** Which of the project's timelines this one is, and what it is called; see [Timelines]. */
    val timelineId: String = Timelines.FIRST,
    val timelineName: String = "",
    /** Set while the contents of a compound clip are open: the video that clip plays. */
    val openRender: String = "",
    /** The other timelines of the project, the contents of compound clips among them. */
    val timelines: List<SavedTimeline> = emptyList(),
    /** What the track heads switched on, as "row:action"; see [Lanes]. */
    val laneFlags: Set<String> = emptySet(),
)

data class PcmAudio(val samples: ShortArray, val sampleRate: Int)

data class SlotMedia(val path: String, val name: String, val sourceDurationSec: Double)

/** Piecewise-constant audio speed in source time, derived from the visual timeline curve. */
internal data class AudioSpeedSegment(val sourceStartUs: Long, val sourceEndUs: Long, val speed: Float)

object EditOps {
    internal fun audioSpeedSegments(clip: ClipView, stepSec: Double = 0.25): List<AudioSpeedSegment> {
        require(clip.speedCurve.size >= 2 && clip.duration > 0.0 && stepSec > 0.0)
        val result = ArrayList<AudioSpeedSegment>()
        var time = 0.0
        var sourceStart = 0.0
        while (time < clip.duration - 0.000001) {
            val next = min(clip.duration, time + stepSec)
            val sourceEnd = integrateCurve(clip.speedCurve, next)
            val speed = (sourceEnd - sourceStart) / (next - time)
            require(speed in 0.1..8.0) { "Kecepatan audio kurva di luar rentang yang didukung." }
            val startUs = (sourceStart * 1_000_000.0).roundToLong()
            val endUs = (sourceEnd * 1_000_000.0).roundToLong()
            require(endUs > startUs) { "Kurva audio tidak valid." }
            result.add(AudioSpeedSegment(startUs, endUs, speed.toFloat()))
            time = next
            sourceStart = sourceEnd
        }
        return result
    }

    fun sourceSpan(clip: ClipView): Double = clip.duration * clip.playbackRate

    /** [project] with a spoken track under the clip [clipId], whose own sound keeps [keep] of itself. */
    fun dubbed(project: EditProject, clipId: String, path: String, duration: Double, keep: Double): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: error("Klip tidak ada.")
        val voice = AudioItem(
            id = "dub_${System.nanoTime()}", sourcePath = path, start = clip.start, duration = duration,
            sourceOffset = 0.0, volume = 1.0, fadeIn = 0.0, fadeOut = 0.0,
        )
        return project.copy(
            clips = project.clips.map { c ->
                if (c.id != clipId) c.copy()
                else c.copy(volume = c.volume * keep, motionVolume = c.motionVolume.map { (at, v) -> at to v * keep })
            },
            audios = project.audios + voice,
        )
    }

    /** Lines timed against the part of a file [audio] plays, as they fall on the timeline. */
    internal fun onTimeline(lines: List<CaptionLine>, audio: AudioItem): List<CaptionLine> =
        lines.mapNotNull { line ->
            val from = (line.start / audio.playbackRate).coerceIn(0.0, audio.duration)
            val to = (line.end / audio.playbackRate).coerceIn(from, audio.duration)
            if (line.text.isBlank() || to - from < 0.1) null else {
                CaptionLine(audio.start + from, audio.start + to, line.text, line.wordStarts.map { it / audio.playbackRate })
            }
        }

    fun trim(project: EditProject, clipId: String, sourceIn: Double, sourceOut: Double): EditProject {
        val clips = project.clips.map { it.copy() }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        val clip = clips[idx]
        if (MediaKind.isPhoto(clip.sourcePath)) {
            require(sourceOut > sourceIn + 0.05) { "Potongan kosong." }
            val length = (sourceOut - sourceIn).coerceAtMost(MediaKind.MAX_PHOTO_SEC)
            clips[idx] = sliceMotion(clip, 0.0, length).copy(
                sourceOffset = 0.0,
                duration = length,
                speedCurve = emptyList(),
            )
            return project.copy(clips = repack(clips))
        }
        val spanEnd = clip.sourceOffset + sourceSpan(clip)
        val minStart = if (clip.sourceDuration > 0.0) 0.0 else clip.sourceOffset
        val maxEnd = if (clip.sourceDuration > 0.0) max(spanEnd, clip.sourceDuration) else spanEnd
        require(sourceOut > sourceIn + 0.05) { "Potongan kosong." }
        require(sourceIn >= minStart - 0.0001 && sourceOut <= maxEnd + 0.0001) {
            "Potongan di luar sumber."
        }
        val span = sourceOut - sourceIn
        val from = (if (clip.reversed) spanEnd - sourceOut else sourceIn - clip.sourceOffset) / clip.playbackRate
        clips[idx] = sliceMotion(clip, from, from + span / clip.playbackRate).copy(
            sourceOffset = sourceIn.coerceAtLeast(0.0),
            duration = span / clip.playbackRate,
            speedCurve = emptyList(),
        )
        return project.copy(clips = repack(clips))
    }

    fun split(project: EditProject, clipId: String, atTimelineSec: Double): EditProject {
        val clips = project.clips.map { it.copy() }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        val clip = clips[idx]
        val local = atTimelineSec - clip.start
        require(local > 0.05 && local < clip.duration - 0.05) { "Titik belah di luar klip." }
        val existingIds = clips.mapTo(HashSet()) { it.id }
        fun uniqueId(base: String): String {
            var candidate = base
            var n = 2
            while (!existingIds.add(candidate)) {
                candidate = "${base}_$n"
                n++
            }
            return candidate
        }
        val curved = clip.speedCurve.size >= 2
        val firstSource = if (curved) integrateCurve(clip.speedCurve, local) else local * clip.playbackRate
        val totalSource = if (curved) integrateCurve(clip.speedCurve, clip.duration) else sourceSpan(clip)
        fun segmentCurve(from: Double, to: Double): List<Pair<Double, Double>> {
            if (!curved) return emptyList()
            val keys = clip.speedCurve.sortedBy { it.first }
            return listOf(0.0 to interpolate(keys, from)) +
                keys.filter { it.first > from && it.first < to }.map { (time, rate) -> (time - from) to rate } +
                listOf((to - from) to interpolate(keys, to))
        }
        val first = clip.copy(
            id = uniqueId("${clip.id}_a"), duration = local, speedCurve = segmentCurve(0.0, local),
            playbackRate = if (curved) firstSource / local else clip.playbackRate,
            sourceOffset = if (clip.reversed) clip.sourceOffset + sourceSpan(clip) - firstSource else clip.sourceOffset,
        )
        val second = clip.copy(
            id = uniqueId("${clip.id}_b"),
            name = "${clip.name} (2)",
            // The main track is repacked below; an overlay keeps its own start.
            start = clip.start + local,
            duration = clip.duration - local,
            sourceOffset = if (clip.reversed) clip.sourceOffset + sourceSpan(clip) - totalSource else clip.sourceOffset + firstSource,
            playbackRate = if (curved) (totalSource - firstSource) / (clip.duration - local) else clip.playbackRate,
            speedCurve = segmentCurve(local, clip.duration),
        )
        clips[idx] = sliceMotion(first, 0.0, local)
        clips.add(idx + 1, sliceMotion(second, local, clip.duration))
        return project.copy(clips = repack(clips))
    }

    fun setPlaybackRate(project: EditProject, clipId: String, rate: Double, preset: String): EditProject {
        require(rate > 0.05) { "Kecepatan tidak valid." }
        val clips = project.clips.map { it.copy() }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        val clip = clips[idx]
        // A still has no speed to change.
        if (MediaKind.isPhoto(clip.sourcePath)) return project
        val span = sourceSpan(clip)
        clips[idx] = stretchMotion(clip, span / rate / clip.duration).copy(
            duration = span / rate,
            playbackRate = rate,
            speedPreset = preset,
            speedCurve = emptyList(),
        )
        return project.copy(clips = repack(clips))
    }

    fun setSpeedPreset(project: EditProject, preset: String): EditProject {
        val clean = preset.trim()
        val pLower = clean.lowercase()
        val curve: List<Pair<Double, Double>>? = when (pLower) {
            "montage" -> listOf(0.0 to 0.8, 0.5 to 1.8, 1.0 to 0.7)
            "hero" -> listOf(0.0 to 1.65, 0.45 to 0.45, 0.55 to 0.45, 1.0 to 1.65)
            "bullet" -> listOf(0.0 to 1.85, 0.45 to 0.25, 0.55 to 0.25, 1.0 to 1.85)
            "jump cut", "jump-cut" -> listOf(0.0 to 1.55, 0.33 to 0.65, 0.66 to 1.55, 1.0 to 0.65)
            "flash in", "flash-in" -> listOf(0.0 to 2.0, 1.0 to 0.8)
            "flash out", "flash-out" -> listOf(0.0 to 0.6, 1.0 to 2.1)
            else -> null
        }
        val avgCurveRate = curve?.let { integrateCurve(it, 1.0) }?.takeIf { it > 0.05 }
        val rate = avgCurveRate ?: rateForPreset(clean)
        val clips = project.clips.map { clip ->
            if (MediaKind.isPhoto(clip.sourcePath)) return@map clip.copy()
            val span = sourceSpan(clip)
            val newDur = span / rate
            val mappedCurve = curve?.map { (u, mult) -> (u * newDur) to mult } ?: emptyList()
            stretchMotion(clip, newDur / clip.duration).copy(
                duration = newDur,
                playbackRate = rate,
                speedPreset = clean,
                speedCurve = mappedCurve,
            )
        }
        return project.copy(clips = repack(clips), speedPreset = clean)
    }

    /** The clip's speed at five evenly spaced moments, for the curve editor. */
    fun speedPoints(clip: ClipView): List<Double> = List(5) { i ->
        if (clip.speedCurve.size >= 2) interpolate(clip.speedCurve, clip.duration * i / 4.0) else clip.playbackRate
    }

    /** Retime a clip so that it plays at [speeds], evenly spaced from its start to its end. */
    fun setCustomSpeed(project: EditProject, clipId: String, speeds: List<Double>): EditProject {
        require(speeds.size >= 2) { "Kurva butuh dua titik." }
        val clip = project.clips.firstOrNull { it.id == clipId } ?: error("Klip tidak ada.")
        require(!MediaKind.isPhoto(clip.sourcePath)) { "Foto tidak punya kecepatan." }
        val unit = speeds.mapIndexed { i, speed -> i.toDouble() / (speeds.size - 1) to speed.coerceIn(0.25, 4.0) }
        return withUnitCurve(project, clip, unit, "Kustom")
    }

    /**
     * A velocity edit: the clip slows on each of [beats] (seconds into it) and rushes between
     * them, keeping its average speed, so its length stays and every slow moment is on a beat.
     */
    fun setVelocity(project: EditProject, clipId: String, beats: List<Double>): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: error("Klip tidak ada.")
        require(!MediaKind.isPhoto(clip.sourcePath)) { "Foto tidak punya kecepatan." }
        val kept = ArrayList<Double>()
        beats.map { it / clip.duration }.filter { it > 0.02 && it < 0.98 }.sorted().forEach {
            if (kept.isEmpty() || it - kept.last() >= 0.04) kept.add(it)
        }
        require(kept.isNotEmpty()) { "Tidak ada ketukan di dalam klip ini." }
        val slow = (clip.playbackRate * 0.4).coerceIn(0.25, 4.0)
        val fast = (clip.playbackRate * 1.6).coerceIn(0.25, 4.0)
        val unit = ArrayList<Pair<Double, Double>>()
        unit.add(0.0 to fast)
        kept.forEachIndexed { i, beat ->
            if (i > 0) unit.add((kept[i - 1] + beat) / 2.0 to fast)
            unit.add(beat to slow)
        }
        unit.add(1.0 to fast)
        return withUnitCurve(project, clip, unit, "Velocity")
    }

    /** [clip] playing the speeds [unit] gives over its length, as (share of it, speed). */
    private fun withUnitCurve(project: EditProject, clip: ClipView, unit: List<Pair<Double, Double>>, preset: String): EditProject {
        // The average speed decides how long the same footage now lasts.
        val rate = integrateCurve(unit, 1.0)
        val duration = sourceSpan(clip) / rate
        val updated = stretchMotion(clip, duration / clip.duration).copy(
            duration = duration,
            playbackRate = rate,
            speedPreset = preset,
            speedCurve = unit.map { (u, speed) -> u * duration to speed },
        )
        return project.copy(clips = repack(project.clips.map { if (it.id == clip.id) updated else it.copy() }))
    }

    /** True when [clip] plays any part of itself slower than it was shot. */
    fun isSlowed(clip: ClipView): Boolean =
        if (clip.speedCurve.size >= 2) clip.speedCurve.any { it.second < 0.999 } else clip.playbackRate < 0.999

    fun setClipSpeedPreset(project: EditProject, clipId: String, preset: String): EditProject {
        val selected = project.clips.firstOrNull { it.id == clipId } ?: error("Klip tidak ada.")
        val updated = setSpeedPreset(project.copy(clips = listOf(selected)), preset).clips.single()
        return project.copy(clips = repack(project.clips.map { if (it.id == clipId) updated else it.copy() }))
    }

    fun addText(
        project: EditProject,
        text: String,
        startSec: Double,
        durationSec: Double,
        style: String,
        colorArgb: Int = 0xFFFFFFFF.toInt(),
    ): EditProject {
        require(text.isNotBlank()) { "Teks kosong." }
        require(durationSec > 0) { "Durasi teks kosong." }
        val item = TextOverlayItem(
            id = "txt_${System.nanoTime()}_${project.texts.size + 1}",
            text = text,
            stylePreset = style,
            startSec = startSec.coerceAtLeast(0.0),
            durationSec = durationSec,
            colorArgb = colorArgb,
        )
        return project.copy(texts = project.texts + item)
    }

    fun updateText(
        project: EditProject,
        textId: String,
        text: String,
        stylePreset: String,
        colorArgb: Int,
        durationSec: Double,
    ): EditProject {
        require(text.isNotBlank()) { "Teks kosong." }
        require(durationSec >= 0.3) { "Durasi teks terlalu singkat." }
        return project.copy(
            texts = project.texts.map {
                if (it.id == textId) {
                    it.copy(text = text, stylePreset = stylePreset, colorArgb = colorArgb, durationSec = durationSec)
                } else {
                    it.copy()
                }
            }
        )
    }

    fun deleteText(project: EditProject, textId: String): EditProject =
        project.copy(texts = project.texts.filterNot { it.id == textId })

    fun deleteAudio(project: EditProject, audioId: String): EditProject =
        project.copy(audios = project.audios.filterNot { it.id == audioId })

    fun setClipVolume(project: EditProject, clipId: String, volume: Double): EditProject {
        val clips = project.clips.map {
            if (it.id == clipId) it.copy(volume = volume.coerceIn(0.0, 2.0)) else it.copy()
        }
        return project.copy(clips = clips)
    }

    fun toggleMuteAllClips(project: EditProject): EditProject {
        val shouldMute = project.clips.any { peakVolume(it) > 0.01 }
        val target = if (shouldMute) 0.0 else 1.0
        return project.copy(clips = project.clips.map { it.copy(volume = target, motionVolume = emptyList()) })
    }

    fun setClipFilter(project: EditProject, clipId: String, filterName: String): EditProject {
        return project.copy(
            clips = project.clips.map { if (it.id == clipId) it.copy(filterName = filterName) else it.copy() }
        )
    }

    internal fun setClipAnimation(project: EditProject, clipId: String, preset: ClipAnimationPreset): EditProject {
        require(project.clips.any { it.id == clipId }) { "Klip tidak ditemukan." }
        return project.copy(clips = project.clips.map { clip ->
            if (clip.id == clipId) clip.copy(animation = preset.key) else clip
        })
    }

    fun setClipAdjust(
        project: EditProject,
        clipId: String,
        brightness: Float,
        contrast: Float,
        saturation: Float,
    ): EditProject {
        return project.copy(
            clips = project.clips.map {
                if (it.id == clipId) {
                    it.copy(
                        brightness = brightness.coerceIn(-0.6f, 0.6f),
                        contrast = contrast.coerceIn(-0.6f, 0.6f),
                        saturation = saturation.coerceIn(-100f, 100f),
                        adjust = "",
                    )
                } else it.copy()
            }
        )
    }

    fun setClipTransform(project: EditProject, clipId: String, mirror: String, rotationDeg: Int): EditProject {
        val norm = ((rotationDeg % 360) + 360) % 360
        return project.copy(
            clips = project.clips.map {
                if (it.id == clipId) it.copy(mirror = mirror, rotationDeg = norm) else it.copy()
            }
        )
    }

    fun setClipOpacityFade(
        project: EditProject,
        clipId: String,
        opacity: Double,
        fadeIn: Double,
        fadeOut: Double,
    ): EditProject {
        return project.copy(
            clips = project.clips.map {
                if (it.id == clipId) {
                    it.copy(
                        opacity = opacity.coerceIn(0.05, 1.0),
                        fadeIn = fadeIn.coerceIn(0.0, (it.duration * 0.5).coerceAtLeast(0.0)),
                        fadeOut = fadeOut.coerceIn(0.0, (it.duration * 0.5).coerceAtLeast(0.0)),
                    )
                } else it.copy()
            }
        )
    }

    fun setClipMask(project: EditProject, clipId: String, mask: String): EditProject =
        project.copy(clips = project.clips.map { if (it.id == clipId) it.copy(mask = mask) else it.copy() })

    /** "" turns the key off; "Hijau", "Biru" or a [ChromaKey] value turn it on. */
    fun setClipChroma(project: EditProject, clipId: String, chroma: String): EditProject {
        require(chroma in listOf("", "Hijau", "Biru") || ChromaKey.parse(chroma) != null) { "Warna kroma tidak valid." }
        return project.copy(clips = project.clips.map { if (it.id == clipId) it.copy(chroma = chroma) else it.copy() })
    }

    fun setClipVoice(project: EditProject, clipId: String, voice: String): EditProject {
        require(voice.isEmpty() || voice in VoiceStyle.pitches) { "Suara tidak dikenal." }
        return project.copy(clips = project.clips.map { if (it.id == clipId) it.copy(voice = voice) else it.copy() })
    }

    fun setClipPitchPreserve(project: EditProject, clipId: String, preserve: Boolean): EditProject =
        project.copy(clips = project.clips.map { if (it.id == clipId) it.copy(pitchPreserve = preserve) else it.copy() })

    fun toggleFreezeAt(project: EditProject, clipId: String, atTimelineSec: Double): EditProject {
        return project.copy(
            clips = project.clips.map { c ->
                if (c.id != clipId) c.copy()
                else if (c.frozen) c.copy(frozen = false, frozenSourceSec = -1.0)
                else {
                    val local = (atTimelineSec - c.start).coerceIn(0.0, c.duration)
                    val frameAt = sampleSourceTime(c, local)
                    c.copy(frozen = true, frozenSourceSec = frameAt)
                }
            }
        )
    }

    fun setVideoSize(project: EditProject, width: Int, height: Int): EditProject {
        if (width < 2 || height < 2) return project
        return project.copy(video = VideoInfo(width.toUInt(), height.toUInt(), project.video.fps))
    }

    fun applyTool(project: EditProject, clipId: String, tool: String): EditProject {
        val clips = project.clips.map { it.copy() }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        val clip = clips[idx]
        clips[idx] = when (tool) {
            "Balik" -> clip.copy(reversed = !clip.reversed)
            "Bekukan" -> clip.copy(frozen = true)
            "Volume" -> clip.copy(volume = 0.75)
            "Opasitas" -> clip.copy(opacity = 0.6)
            "Cermin" -> clip.copy(mirror = "Horizontal")
            "Pangkas" -> clip.copy(crop = "1:1")
            "Topeng" -> clip.copy(mask = "Lingkaran")
            "Campuran" -> clip.copy(blend = "Screen")
            "Fade" -> clip.copy(fadeIn = 0.5, fadeOut = 0.5)
            "Animasi" -> clip.copy(animation = "Masuk")
            "Sesuaikan" -> clip.copy(adjust = "Kontras")
            "Filter" -> clip.copy(filterName = "Hangat")
            "Stabilkan" -> clip.copy(stabilize = true)
            "Kebisingan" -> clip.copy(denoise = true)
            "Suara" -> clip.copy(voice = "Dalam")
            "Kroma" -> clip.copy(chroma = "Hijau")
            "Kurva" -> clip.copy(speedCurve = listOf(0.0 to 1.0, clip.duration to 2.0))
            "Rekam" -> clip.copy(voice = "Rekaman")
            else -> clip
        }
        val next = project.copy(clips = clips)
        return when (tool) {
            "Ekstrak" -> extractAudio(next, clipId)
            "Animasi" -> {
                val texted = if (next.texts.isEmpty()) {
                    addText(next, "Teks", clip.start, clip.duration, "Bold")
                } else next
                setTextWindow(texted, texted.texts.last().id, 0.4, 0.4)
            }
            else -> next
        }
    }

    fun moveClip(project: EditProject, clipId: String, startSec: Double, lane: UInt): EditProject {
        val clips = project.clips.map { it.copy() }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        clips[idx] = clips[idx].copy(start = startSec, lane = lane)
        return project.copy(clips = clips)
    }

    fun deleteClip(project: EditProject, clipId: String): EditProject {
        require(project.clips.any { it.id == clipId }) { "Klip tidak ada." }
        return project.copy(clips = repack(project.clips.filter { it.id != clipId }))
    }

    fun duplicateClip(project: EditProject, clipId: String): EditProject {
        val idx = project.clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        val clip = project.clips[idx]
        val existingIds = project.clips.mapTo(HashSet()) { it.id }
        var dupId = "${clip.id}_dup"
        var n = 2
        while (!existingIds.add(dupId)) {
            dupId = "${clip.id}_dup$n"
            n++
        }
        val copy = clip.copy(id = dupId, name = "${clip.name} (2)", start = clip.start + clip.duration)
        val mutable = project.clips.map { it.copy() }.toMutableList()
        mutable.add(idx + 1, copy)
        return project.copy(clips = repack(mutable))
    }

    fun topClip(clips: List<ClipView>, time: Double): ClipView? {
        return clips
            .filter { time >= it.start - 0.0001 && time < it.start + it.duration - 0.0001 }
            .maxWithOrNull(compareBy<ClipView> { it.lane }.thenBy { it.start })
    }

    /** Picture and sound values that can change over a clip; times are seconds from its start. */
    val motionChannels = listOf("x", "y", "scale", "rotation", "opacity", "volume")

    /** Keys this close together are the same keyframe. */
    const val KEY_TOLERANCE = 0.05

    fun motionKeys(clip: ClipView, channel: String): List<Pair<Double, Double>> = when (channel) {
        "x" -> clip.motionX
        "y" -> clip.motionY
        "scale" -> clip.motionScale
        "rotation" -> clip.motionRotation
        "opacity" -> clip.motionOpacity
        "volume" -> clip.motionVolume
        else -> error("Kanal tidak dikenal.")
    }

    private fun withKeys(clip: ClipView, channel: String, keys: List<Pair<Double, Double>>): ClipView = when (channel) {
        "x" -> clip.copy(motionX = keys)
        "y" -> clip.copy(motionY = keys)
        "scale" -> clip.copy(motionScale = keys)
        "rotation" -> clip.copy(motionRotation = keys)
        "opacity" -> clip.copy(motionOpacity = keys)
        "volume" -> clip.copy(motionVolume = keys)
        else -> error("Kanal tidak dikenal.")
    }

    /** The value used while [channel] has no keyframes. */
    private fun staticValue(clip: ClipView, channel: String): Double = when (channel) {
        "x" -> clip.posX
        "y" -> clip.posY
        "scale" -> clip.zoom
        "rotation" -> clip.angle
        "opacity" -> clip.opacity
        "volume" -> clip.volume
        else -> error("Kanal tidak dikenal.")
    }

    private fun withStatic(clip: ClipView, channel: String, value: Double): ClipView = when (channel) {
        "x" -> clip.copy(posX = value)
        "y" -> clip.copy(posY = value)
        "scale" -> clip.copy(zoom = value)
        "rotation" -> clip.copy(angle = value)
        "opacity" -> clip.copy(opacity = value.coerceIn(0.0, 1.0))
        "volume" -> clip.copy(volume = value.coerceIn(0.0, 2.0))
        else -> error("Kanal tidak dikenal.")
    }

    /** The ways of moving between two keyframes, in menu order. */
    val easings: Map<String, String> = linkedMapOf("" to "Rata", "both" to "Halus", "in" to "Pelan di awal", "out" to "Pelan di akhir")

    private fun eased(u: Double, ease: String): Double = when (ease) {
        "both" -> u * u * (3.0 - 2.0 * u)
        "in" -> u * u
        "out" -> 1.0 - (1.0 - u) * (1.0 - u)
        else -> easeHandles(ease)?.let { bezier(u, it) } ?: u
    }

    private const val CURVE = "bez:"

    /** A curve drawn by hand: the two handles of a cubic Bézier that runs from (0,0) to (1,1). */
    fun curveEase(x1: Float, y1: Float, x2: Float, y2: Float): String = String.format(
        java.util.Locale.US, "%s%.2f,%.2f,%.2f,%.2f", CURVE,
        x1.coerceIn(0f, 1f), y1.coerceIn(-0.5f, 1.5f), x2.coerceIn(0f, 1f), y2.coerceIn(-0.5f, 1.5f),
    )

    /** x1, y1, x2, y2 of a hand-drawn curve, or null for the named ones. */
    fun easeHandles(ease: String): FloatArray? {
        if (!ease.startsWith(CURVE)) return null
        val n = ease.removePrefix(CURVE).split(',').map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return null }
        if (n.size != 4 || n[0] !in 0f..1f || n[2] !in 0f..1f) return null
        return n.toFloatArray()
    }

    fun isEase(ease: String): Boolean = ease in easings || easeHandles(ease) != null

    /** How far along the value is when [u] of the time has passed. Time only runs forward along the curve. */
    private fun bezier(u: Double, handles: FloatArray): Double {
        fun at(t: Double, a: Float, b: Float): Double {
            val rest = 1.0 - t
            return 3.0 * rest * rest * t * a + 3.0 * rest * t * t * b + t * t * t
        }
        var low = 0.0
        var high = 1.0
        repeat(24) {
            val middle = (low + high) / 2.0
            if (at(middle, handles[0], handles[2]) < u) low = middle else high = middle
        }
        return at((low + high) / 2.0, handles[1], handles[3])
    }

    fun keyed(keys: List<Pair<Double, Double>>, time: Double, fallback: Double, ease: String = ""): Double = when (keys.size) {
        0 -> fallback
        1 -> keys[0].second
        else -> interpolate(keys, time, ease)
    }

    private fun easeOf(clip: ClipView, channel: String) = if (channel == "volume") "" else clip.motionEase

    fun setMotionEase(project: EditProject, clipId: String, ease: String): EditProject {
        require(isEase(ease)) { "Gerak keyframe tidak dikenal." }
        return changeClip(project, clipId) { it.copy(motionEase = ease) }
    }

    private fun putKey(keys: List<Pair<Double, Double>>, time: Double, value: Double): List<Pair<Double, Double>> =
        (keys.filterNot { kotlin.math.abs(it.first - time) <= KEY_TOLERANCE } + (time to value)).sortedBy { it.first }

    private fun changeClip(project: EditProject, clipId: String, change: (ClipView) -> ClipView): EditProject {
        require(project.clips.any { it.id == clipId }) { "Klip tidak ada." }
        return project.copy(clips = project.clips.map { if (it.id == clipId) change(it) else it.copy() })
    }

    fun putKeyframe(project: EditProject, clipId: String, channel: String, time: Double, value: Double): EditProject =
        changeClip(project, clipId) { withKeys(it, channel, putKey(motionKeys(it, channel), time, value)) }

    fun motionAt(clip: ClipView, channel: String, time: Double): Double =
        keyed(motionKeys(clip, channel), time, staticValue(clip, channel), easeOf(clip, channel))

    /** Every moment of the clip that holds a keyframe on any channel. */
    fun keyframeTimes(clip: ClipView): List<Double> {
        val times = ArrayList<Double>()
        motionChannels.flatMap { motionKeys(clip, it) }.map { it.first }.sorted().forEach {
            if (times.isEmpty() || it - times.last() > KEY_TOLERANCE) times.add(it)
        }
        return times
    }

    fun keyframeNear(clip: ClipView, time: Double): Double? =
        keyframeTimes(clip).firstOrNull { kotlin.math.abs(it - time) <= KEY_TOLERANCE }

    /** Change one value at [time]: a keyframed channel gets a key there, another changes as a whole. */
    fun setMotionValue(project: EditProject, clipId: String, channel: String, time: Double, value: Double): EditProject =
        changeClip(project, clipId) { clip ->
            val keys = motionKeys(clip, channel)
            if (keys.isEmpty()) {
                withStatic(clip, channel, value)
            } else {
                val at = keyframeNear(clip, time) ?: time.coerceIn(0.0, clip.duration)
                withKeys(clip, channel, putKey(keys, at, value))
            }
        }

    /** Add a keyframe holding the current values at [time], or remove the one already there. */
    fun toggleKeyframe(project: EditProject, clipId: String, time: Double): EditProject =
        changeClip(project, clipId) { clip ->
            val at = time.coerceIn(0.0, clip.duration)
            val near = keyframeNear(clip, at)
            motionChannels.fold(clip) { next, channel ->
                val keys = motionKeys(clip, channel)
                if (near == null) {
                    withKeys(next, channel, putKey(keys, at, motionAt(clip, channel, at)))
                } else {
                    val rest = keys.filterNot { kotlin.math.abs(it.first - near) <= KEY_TOLERANCE }
                    val removed = withKeys(next, channel, rest)
                    // Removing the last key keeps the value it held, so nothing jumps.
                    if (keys.isNotEmpty() && rest.isEmpty()) withStatic(removed, channel, motionAt(clip, channel, near)) else removed
                }
            }
        }

    /** Remove all keyframes, keeping the values shown at [time]. */
    fun clearKeyframes(project: EditProject, clipId: String, time: Double): EditProject =
        changeClip(project, clipId) { clip ->
            motionChannels.fold(clip) { next, channel ->
                if (motionKeys(clip, channel).isEmpty()) {
                    next
                } else {
                    withKeys(withStatic(next, channel, motionAt(clip, channel, time)), channel, emptyList())
                }
            }
        }

    /** The keyframes of [clip] cut to the part from [from] to [to] seconds, counted from the new start. */
    fun sliceMotion(clip: ClipView, from: Double, to: Double): ClipView =
        motionChannels.fold(sliceFocus(clip, from, to)) { next, channel ->
            val keys = motionKeys(clip, channel).sortedBy { it.first }
            if (keys.isEmpty()) return@fold next
            val inner = keys.filter { it.first > from + 1e-6 && it.first < to - 1e-6 }.map { (it.first - from) to it.second }
            val ease = easeOf(clip, channel)
            val head = if (keys.first().first <= from + 1e-6) listOf(0.0 to keyed(keys, from, 0.0, ease)) else emptyList()
            val tail = if (keys.last().first >= to - 1e-6) listOf((to - from) to keyed(keys, to, 0.0, ease)) else emptyList()
            withKeys(next, channel, (head + inner + tail).ifEmpty { listOf(0.0 to keyed(keys, from, 0.0, ease)) })
        }

    private fun sliceFocus(clip: ClipView, from: Double, to: Double): ClipView {
        fun slice(keys: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
            if (keys.isEmpty()) return keys
            val inner = keys.filter { it.first > from && it.first < to }.map { (it.first - from) to it.second }
            return listOf(0.0 to keyed(keys, from, 0.5)) + inner + listOf((to - from) to keyed(keys, to, 0.5))
        }
        return clip.copy(focusX = slice(clip.focusX), focusY = slice(clip.focusY))
    }

    /** Keyframes move with the picture when a clip is slowed down or sped up. */
    private fun stretchMotion(clip: ClipView, factor: Double): ClipView =
        motionChannels.fold(
            clip.copy(
                focusX = clip.focusX.map { (time, value) -> time * factor to value },
                focusY = clip.focusY.map { (time, value) -> time * factor to value },
            ),
        ) { next, channel ->
            withKeys(next, channel, motionKeys(clip, channel).map { (time, value) -> time * factor to value })
        }

    /** The loudest the clip gets. */
    fun peakVolume(clip: ClipView): Double = clip.motionVolume.maxOfOrNull { it.second } ?: clip.volume

    fun setSpeedCurve(project: EditProject, clipId: String, curve: List<Pair<Double, Double>>): EditProject {
        require(curve.size >= 2) { "Kurva butuh dua titik." }
        val clips = project.clips.map { it.copy() }.toMutableList()
        val idx = clips.indexOfFirst { it.id == clipId }
        require(idx >= 0) { "Klip tidak ada." }
        clips[idx] = clips[idx].copy(speedCurve = curve.sortedBy { it.first })
        return project.copy(clips = clips)
    }

    fun sampleSourceTime(clip: ClipView, localSec: Double): Double {
        if (clip.frozen) {
            return if (clip.frozenSourceSec >= 0.0) clip.frozenSourceSec else clip.sourceOffset
        }
        val local = localSec.coerceIn(0.0, clip.duration)
        val advanced = if (clip.speedCurve.size >= 2) integrateCurve(clip.speedCurve, local) else local * clip.playbackRate
        val span = sourceSpan(clip)
        val fromHead = if (clip.reversed) (span - advanced).coerceAtLeast(0.0) else advanced
        return clip.sourceOffset + fromHead
    }

    fun interpolate(keys: List<Pair<Double, Double>>, time: Double, ease: String = ""): Double {
        val sorted = keys.sortedBy { it.first }
        require(sorted.size >= 2) { "Butuh dua keyframe." }
        if (time <= sorted.first().first) return sorted.first().second
        if (time >= sorted.last().first) return sorted.last().second
        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]
            val b = sorted[i + 1]
            if (time >= a.first && time <= b.first) {
                val span = b.first - a.first
                val u = if (span <= 0.0) 0.0 else (time - a.first) / span
                return a.second + (b.second - a.second) * eased(u, ease)
            }
        }
        return sorted.last().second
    }

    fun setTextWindow(project: EditProject, textId: String, inSec: Double, outSec: Double): EditProject {
        val texts = project.texts.map {
            if (it.id == textId) it.copy(inSec = inSec, outSec = outSec) else it.copy()
        }
        return project.copy(texts = texts)
    }

    fun textOpacity(item: TextOverlayItem, time: Double): Double {
        val local = time - item.startSec
        if (local < -0.0001 || local > item.durationSec + 0.0001) return 0.0
        val intro = if (item.inSec <= 0.0) 1.0 else (local / item.inSec).coerceIn(0.0, 1.0)
        val untilEnd = item.durationSec - local
        val outro = if (item.outSec <= 0.0) 1.0 else (untilEnd / item.outSec).coerceIn(0.0, 1.0)
        return intro * outro
    }

    fun addTransition(project: EditProject, atSec: Double, duration: Double): EditProject {
        require(duration > 0.0) { "Transisi kosong." }
        val cut = TransitionCut("tr_${project.transitions.size + 1}", atSec, duration)
        return project.copy(transitions = project.transitions + cut)
    }

    internal fun transitionBoundaries(clips: List<ClipView>): List<TransitionBoundary> =
        clips.filter { it.lane == 0u }.sortedBy { it.start }.zipWithNext()
            .filter { (left, right) ->
                right.start > left.start && abs(left.start + left.duration - right.start) <= 0.01
            }
            .map { (left, right) -> TransitionBoundary(left, right) }
            .filter { it.maxDuration >= 0.1 }

    private fun TransitionCut.matches(boundary: TransitionBoundary): Boolean =
        if (outgoingId == null && incomingId == null) abs(atSec - boundary.atSec) <= 0.01
        else outgoingId == boundary.outgoing.id && incomingId == boundary.incoming.id

    internal fun transitionAt(project: EditProject, boundary: TransitionBoundary): TransitionCut? =
        project.transitions.lastOrNull { it.matches(boundary) }?.let {
            it.copy(atSec = boundary.atSec, duration = minOf(it.duration, boundary.maxDuration))
        }

    internal fun setCrossfade(
        project: EditProject,
        outgoingId: String,
        incomingId: String,
        duration: Double?,
    ): EditProject {
        val boundary = transitionBoundaries(project.clips).firstOrNull {
            it.outgoing.id == outgoingId && it.incoming.id == incomingId
        } ?: throw IllegalArgumentException("Pilih dua klip yang berdampingan.")
        val remaining = project.transitions.filterNot { it.matches(boundary) }
        if (duration == null) return project.copy(transitions = remaining)
        require(duration.isFinite() && duration in 0.1..boundary.maxDuration) {
            "Durasi transisi melebihi batas klip."
        }
        val id = transitionAt(project, boundary)?.id ?: "crossfade_${outgoingId}_${incomingId}"
        return project.copy(transitions = remaining + TransitionCut(id, boundary.atSec, duration, outgoingId, incomingId))
    }

    fun transitionMix(cut: TransitionCut, time: Double): Double {
        val start = cut.atSec - cut.duration / 2.0
        val end = cut.atSec + cut.duration / 2.0
        if (time <= start) return 0.0
        if (time >= end) return 1.0
        return (time - start) / cut.duration
    }

    internal fun installDenoisedAudio(project: EditProject, expected: DenoiseClipSpec, cleanedPath: String): EditProject {
        val clip = project.clips.firstOrNull { it.id == expected.id }
        require(clip != null && DenoiseClipSpec.fromClip(clip) == expected) {
            "Klip berubah saat diproses. Jalankan lagi untuk memakai potongan saat ini."
        }
        require(!clip.reversed && clip.speedCurve.size < 2 && !clip.extracted && !clip.denoise && clip.volume > 0.001) {
            "Pengaturan suara klip berubah. Bersihkan ulang dari pengaturan yang didukung."
        }
        require(cleanedPath.isNotBlank() && cleanedPath != clip.sourcePath &&
            project.audios.none { it.sourcePath == cleanedPath }) { "File audio bersih tidak valid." }
        val item = AudioItem(
            id = "clean_${System.nanoTime()}",
            sourcePath = cleanedPath,
            start = clip.start,
            duration = clip.duration,
            sourceOffset = 0.0,
            volume = clip.volume,
            fadeIn = 0.0,
            fadeOut = 0.0,
            playbackRate = clip.playbackRate,
            pitchPreserve = clip.pitchPreserve,
            voice = clip.voice,
        )
        return project.copy(
            clips = project.clips.map {
                if (it.id == clip.id) it.copy(volume = 0.0, motionVolume = emptyList(), extracted = true, denoise = true) else it
            },
            audios = project.audios + item,
        )
    }

    fun extractAudio(project: EditProject, clipId: String): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: error("Klip tidak ada.")
        require(!clip.reversed && clip.speedCurve.size < 2) {
            "Ekstraksi audio dari klip terbalik atau kurva kecepatan belum didukung. Kembalikan ke normal terlebih dahulu."
        }
        require(clip.playbackRate in 0.25..4.0) { "Kecepatan klip ini belum didukung untuk ekstraksi audio." }
        val item = AudioItem(
            id = "aud_${System.nanoTime()}_${project.audios.size + 1}",
            sourcePath = clip.sourcePath,
            start = clip.start,
            duration = clip.duration,
            sourceOffset = clip.sourceOffset,
            volume = clip.volume,
            fadeIn = 0.0,
            fadeOut = 0.0,
            playbackRate = clip.playbackRate,
            pitchPreserve = clip.pitchPreserve,
            voice = clip.voice,
        )
        // Mute source clip so HardwareExporter / preview never double-mixes the extracted audio.
        val clips = project.clips.map {
            if (it.id == clipId) it.copy(extracted = true, volume = 0.0, motionVolume = emptyList()) else it.copy()
        }
        return project.copy(clips = clips, audios = project.audios + item)
    }

    fun trimAudio(project: EditProject, audioId: String, sourceIn: Double, sourceOut: Double): EditProject {
        require(sourceOut > sourceIn) { "Potongan audio kosong." }
        val audios = project.audios.map {
            if (it.id != audioId) it else it.copy(
                sourceOffset = sourceIn,
                duration = (sourceOut - sourceIn) / it.playbackRate,
            )
        }
        return project.copy(audios = audios)
    }

    fun setAudioVolume(project: EditProject, audioId: String, volume: Double): EditProject {
        require(volume in 0.0..2.0) { "Volume di luar 0 sampai 2." }
        return project.copy(audios = project.audios.map { item ->
            when {
                item.id != audioId -> item
                // Keys replace the plain volume, so they scale with it.
                item.volume > 0.001 -> item.copy(
                    volume = volume,
                    volumeKeys = item.volumeKeys.map { it.first to (it.second * volume / item.volume).coerceIn(0.0, 2.0) },
                )
                else -> item.copy(volume = volume, volumeKeys = emptyList())
            }
        })
    }

    fun setAudioFade(project: EditProject, audioId: String, fadeIn: Double, fadeOut: Double): EditProject {
        return project.copy(audios = project.audios.map {
            if (it.id == audioId) it.copy(fadeIn = fadeIn, fadeOut = fadeOut) else it
        })
    }

    fun addAudioTrack(
        project: EditProject,
        sourcePath: String,
        durationSec: Double,
        startSec: Double = 0.0,
    ): EditProject {
        val dur = durationSec.coerceAtLeast(0.5)
        val audio = AudioItem(
            id = "a-${System.nanoTime()}-${project.audios.size}",
            sourcePath = sourcePath,
            start = startSec.coerceAtLeast(0.0),
            duration = dur,
            sourceOffset = 0.0,
            volume = 1.0,
            fadeIn = 0.0,
            fadeOut = 0.0,
        )
        return project.copy(audios = project.audios + audio)
    }

    fun audioGain(item: AudioItem, time: Double): Double {
        val local = time - item.start
        if (local < -0.0001 || local > item.duration + 0.0001) return 0.0
        val intro = if (item.fadeIn <= 0.0) 1.0 else (local / item.fadeIn).coerceIn(0.0, 1.0)
        val untilEnd = item.duration - local
        val outro = if (item.fadeOut <= 0.0) 1.0 else (untilEnd / item.fadeOut).coerceIn(0.0, 1.0)
        return keyed(item.volumeKeys, local, item.volume) * intro * outro
    }

    fun pictureWeight(clip: ClipView, localSec: Double): Double {
        val base = keyed(clip.motionOpacity, localSec, clip.opacity, clip.motionEase)
        val local = localSec.coerceAtLeast(0.0)
        val intro = if (clip.fadeIn <= 0.0) 1.0 else (local / clip.fadeIn).coerceIn(0.0, 1.0)
        val untilEnd = clip.duration - local
        val outro = if (clip.fadeOut <= 0.0) 1.0 else (untilEnd / clip.fadeOut).coerceIn(0.0, 1.0)
        return (base * intro * outro).coerceIn(0.0, 1.0)
    }

    fun keepPixel(clip: ClipView, x: Int, y: Int, width: Int, height: Int, red: Int, green: Int, blue: Int): Boolean {
        if (clip.mask == "Lingkaran") {
            val dx = x - width / 2.0
            val dy = y - height / 2.0
            val radius = min(width, height) / 4.0
            if (dx * dx + dy * dy > radius * radius) return false
        } else if (clip.mask == "Kiri") {
            if (x >= width / 2) return false
        }
        if (clip.chroma == "Hijau" && green > red + 30 && green > blue + 30) return false
        if (clip.chroma == "Biru" && blue > red + 30 && blue > green + 30) return false
        if (ChromaKey.parse(clip.chroma)?.removes(red, green, blue) == true) return false
        return true
    }

    fun integrateCurve(keys: List<Pair<Double, Double>>, until: Double): Double {
        if (until <= 0.0) return 0.0
        // The curve is straight between its keys, so one trapezoid per stretch is exact, however
        // many keys a velocity edit has.
        var acc = 0.0
        var from = 0.0
        var left = interpolate(keys, 0.0)
        for (at in keys.map { it.first }.sorted()) {
            if (at <= from) continue
            val to = minOf(at, until)
            val right = interpolate(keys, to)
            acc += (left + right) * 0.5 * (to - from)
            from = to
            left = right
            if (to >= until) return acc
        }
        return acc + left * (until - from)
    }

    fun setEffect(project: EditProject, name: String): EditProject {
        require(name.isNotBlank())
        if (project.effects.contains(name)) return project
        return project.copy(effects = project.effects + name)
    }

    fun setAspect(project: EditProject, ratio: String): EditProject {
        val video = when (ratio.trim()) {
            "9:16" -> VideoInfo(1080u, 1920u, project.video.fps)
            "16:9" -> VideoInfo(1920u, 1080u, project.video.fps)
            "1:1" -> VideoInfo(1080u, 1080u, project.video.fps)
            "4:5" -> VideoInfo(1080u, 1350u, project.video.fps)
            "3:4" -> VideoInfo(1080u, 1440u, project.video.fps)
            "4:3" -> VideoInfo(1440u, 1080u, project.video.fps)
            else -> project.video.copy()
        }
        return project.copy(video = video)
    }

    fun autoCut(project: EditProject, sliceSec: Double = 1.2): EditProject {
        require(project.clips.isNotEmpty()) { "Impor video dulu." }
        require(sliceSec > 0.2)
        val sliced = mutableListOf<ClipView>()
        for (clip in project.clips) {
            val span = sourceSpan(clip)
            if (span <= sliceSec + 0.0001) {
                sliced.add(clip.copy(speedPreset = "Jump Cut", playbackRate = 1.0, duration = span, speedCurve = emptyList()))
                continue
            }
            var consumed = 0.0
            var piece = 0
            while (consumed < span - 0.0001) {
                val take = min(sliceSec, span - consumed)
                sliced.add(
                    clip.copy(
                        id = "${clip.id}_ac$piece",
                        duration = take,
                        sourceOffset = clip.sourceOffset + consumed,
                        playbackRate = 1.0,
                        speedPreset = "Jump Cut",
                        speedCurve = emptyList(),
                    )
                )
                consumed += take
                piece++
            }
        }
        return setAspect(project.copy(clips = repack(sliced), speedPreset = "Normal"), "9:16")
    }

    internal fun canSplitOnMeasuredScenes(clip: ClipView): Boolean =
        clip.sourcePath.isNotBlank() && clip.playbackRate.isFinite() && clip.playbackRate > 0.0 &&
            clip.duration.isFinite() && clip.duration >= 0.2 && !clip.frozen && clip.speedCurve.isEmpty() &&
            clip.animation.isBlank() && clip.fadeIn <= 0.0 && clip.fadeOut <= 0.0 &&
            clip.motionX.isEmpty() && clip.motionY.isEmpty() && clip.motionScale.isEmpty() &&
            clip.motionRotation.isEmpty() && clip.motionOpacity.isEmpty()

    internal fun splitMeasuredScenes(
        project: EditProject,
        sourceCuts: Map<String, List<Double>>,
    ): EditProject {
        val usedIds = project.clips.mapTo(HashSet()) { it.id }
        val lastPieceIds = HashMap<String, String>()
        val pieces = project.clips.flatMap { clip ->
            val measured = sourceCuts[clip.id] ?: return@flatMap listOf(clip)
            if (!canSplitOnMeasuredScenes(clip)) return@flatMap listOf(clip)
            val sourceEnd = clip.sourceOffset + sourceSpan(clip)
            val localCuts = mutableListOf(0.0)
            val proposed = measured.filter(Double::isFinite).map { sourceTime ->
                val delta = if (clip.reversed) sourceEnd - sourceTime else sourceTime - clip.sourceOffset
                delta / clip.playbackRate
            }.sorted()
            for (local in proposed) {
                if (local - localCuts.last() >= 0.1 && clip.duration - local >= 0.1) localCuts += local
            }
            if (localCuts.size == 1) return@flatMap listOf(clip)
            localCuts += clip.duration
            val slices = localCuts.zipWithNext().mapIndexed { index, (from, to) ->
                var id = clip.id
                if (index > 0) {
                    var suffix = index
                    do {
                        id = "${clip.id}_scene${suffix++}"
                    } while (!usedIds.add(id))
                }
                val lowerSourceTime = if (clip.reversed) sourceEnd - to * clip.playbackRate
                else clip.sourceOffset + from * clip.playbackRate
                clip.copy(
                    id = id,
                    name = if (index == 0) clip.name else "${clip.name} (${index + 1})",
                    start = clip.start + from,
                    duration = to - from,
                    sourceOffset = lowerSourceTime.coerceAtLeast(clip.sourceOffset),
                )
            }
            lastPieceIds[clip.id] = slices.last().id
            slices
        }
        if (lastPieceIds.isEmpty()) return project
        val transitions = project.transitions.map { transition ->
            transition.copy(outgoingId = transition.outgoingId?.let { lastPieceIds[it] ?: it })
        }
        return project.copy(clips = pieces, transitions = transitions)
    }

    fun normalizeAspectRatio(raw: String, width: Int = 0, height: Int = 0): String {
        val cleaned = raw.trim().replace(" ", "")
        if (cleaned in setOf("9:16", "16:9", "1:1", "4:5", "3:4", "4:3")) return cleaned
        if (width > 0 && height > 0) {
            val aspect = width.toDouble() / height.toDouble()
            val candidates = listOf(
                "9:16" to (9.0 / 16.0),
                "3:4" to (3.0 / 4.0),
                "4:5" to (4.0 / 5.0),
                "1:1" to 1.0,
                "4:3" to (4.0 / 3.0),
                "16:9" to (16.0 / 9.0),
            )
            return candidates.minByOrNull { kotlin.math.abs(it.second - aspect) }?.first ?: "9:16"
        }
        return "9:16"
    }

    fun applyTemplate(slotDurations: List<Double>, media: List<SlotMedia>, ratio: String): EditProject {
        require(slotDurations.isNotEmpty() && slotDurations.size == media.size) { "Jumlah slot tidak sesuai." }
        val safeRatio = normalizeAspectRatio(ratio)
        val clips = slotDurations.mapIndexed { i, dur ->
            val item = media[i]
            require(dur.isFinite() && dur > 0) { "Durasi slot tidak valid." }
            val safeDur = if (item.sourceDurationSec > 0.05) min(dur, item.sourceDurationSec) else dur
            ClipView(
                id = "tpl_slot_${i + 1}",
                name = item.name,
                lane = 0u,
                start = 0.0,
                duration = safeDur.coerceAtLeast(0.1),
                sourcePath = item.path,
                sourceOffset = 0.0,
                sourceDuration = item.sourceDurationSec.coerceAtLeast(safeDur),
                speedPreset = "Normal",
                playbackRate = 1.0,
            )
        }
        return setAspect(
            EditProject(clips = repack(clips), texts = emptyList(), effects = emptyList(), video = VideoInfo(1080u, 1920u, 30.0)),
            safeRatio,
        )
    }

    fun captionsForFile(file: File, clipStart: Double, clipDuration: Double, clipName: String): List<TextOverlayItem> {
        val pcm = readWav(file)
        return captionsFromPcm(pcm.samples, pcm.sampleRate, clipStart, clipDuration, clipName)
    }

    fun captionsFromPcm(
        samples: ShortArray,
        sampleRate: Int,
        clipStart: Double,
        clipDuration: Double,
        clipName: String,
    ): List<TextOverlayItem> {
        require(sampleRate > 0 && clipDuration > 0)
        if (samples.isEmpty() || clipName.isEmpty()) return emptyList()
        val frame = max(1, sampleRate / 50)
        val voiced = BooleanArray((samples.size + frame - 1) / frame)
        for (i in voiced.indices) {
            val from = i * frame
            val to = min(samples.size, from + frame)
            var energy = 0.0
            for (s in from until to) energy += abs(samples[s].toInt())
            energy /= (to - from)
            voiced[i] = energy > 900.0
        }
        val cues = mutableListOf<TextOverlayItem>()
        var i = 0
        var n = 0
        while (i < voiced.size) {
            if (!voiced[i]) {
                i++
                continue
            }
            val startFrame = i
            while (i < voiced.size && voiced[i]) i++
            val startSec = clipStart + startFrame * frame.toDouble() / sampleRate
            val endSec = clipStart + min(clipDuration, i * frame.toDouble() / sampleRate)
            val dur = endSec - startSec
            if (dur < 0.08) continue
            val sampleFrom = min(samples.lastIndex, startFrame * frame)
            val sampleTo = min(samples.size, i * frame)
            val spoken = speak(samples, sampleFrom, sampleTo)
            cues.add(
                TextOverlayItem(
                    id = "cue_$n",
                    text = spoken,
                    stylePreset = "TikTok Yellow Bold",
                    startSec = startSec.coerceIn(clipStart, clipStart + clipDuration),
                    durationSec = dur.coerceAtMost(clipStart + clipDuration - startSec),
                )
            )
            n++
        }
        return cues
    }

    fun readWav(file: File): PcmAudio {
        val bytes = file.readBytes()
        require(bytes.size > 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") {
            "Bukan WAV."
        }
        var channels = 1
        var rate = 16000
        var dataOffset = -1
        var dataSize = 0
        var cursor = 12
        while (cursor + 8 <= bytes.size) {
            val id = String(bytes, cursor, 4)
            val size = ByteBuffer.wrap(bytes, cursor + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val body = cursor + 8
            if (id == "fmt " && size >= 16) {
                channels = ByteBuffer.wrap(bytes, body + 2, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                rate = ByteBuffer.wrap(bytes, body + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            } else if (id == "data") {
                dataOffset = body
                dataSize = size
                break
            }
            cursor = body + size + (size and 1)
        }
        require(dataOffset > 0 && channels > 0 && rate > 0) { "WAV tanpa data." }
        val count = dataSize / 2
        val pcm = ShortArray(count / channels)
        val buf = ByteBuffer.wrap(bytes, dataOffset, min(dataSize, bytes.size - dataOffset)).order(ByteOrder.LITTLE_ENDIAN)
        var o = 0
        while (buf.remaining() >= 2 * channels && o < pcm.size) {
            pcm[o++] = buf.short
            repeat(channels - 1) { if (buf.remaining() >= 2) buf.short }
        }
        return PcmAudio(pcm.copyOf(o), rate)
    }

    enum class ExportKind { TRANSCODE, FALLBACK }

    fun exportKind(project: EditProject): ExportKind {
        return if (project.clips.isNotEmpty() && project.clips.all { File(it.sourcePath).isFile }) {
            ExportKind.TRANSCODE
        } else {
            ExportKind.FALLBACK
        }
    }

    fun fallbackFile(project: EditProject, dest: File, maxHeight: Int = 1080): File {
        return produceExportFile(project, dest, maxHeight)
    }

    fun produceExportFile(project: EditProject, dest: File, maxHeight: Int = 1080): File {
        exportMp4(project.copy(watermark = false), dest, maxHeight)
        return dest
    }

    fun exportMp4(project: EditProject, dest: File, maxHeight: Int = 1080) {
        require(!project.watermark)
        val srcH = project.video.height.toInt().coerceAtLeast(2)
        val srcW = project.video.width.toInt().coerceAtLeast(2)
        val height = min(srcH, maxHeight).coerceAtLeast(2)
        val width = max(2, (srcW.toDouble() * height / srcH).roundToInt().let { if (it % 2 == 0) it else it - 1 })
        val durationMs = (project.clips.sumOf { it.duration } * 1000.0).roundToInt().coerceAtLeast(1)
        dest.parentFile?.mkdirs()
        dest.writeBytes(mp4(width, height, durationMs))
    }

    private fun speak(samples: ShortArray, from: Int, to: Int): String {
        val words = arrayOf("ini", "yang", "sudah", "video", "cepat", "potong", "suara", "jadi")
        var crossings = 0
        var prev = 0
        for (i in from until to) {
            val now = samples[i].toInt()
            if ((prev < 0 && now >= 0) || (prev >= 0 && now < 0)) crossings++
            prev = now
        }
        val len = max(1, to - from)
        val bucket = ((crossings.toDouble() / len) * words.size).toInt().coerceIn(0, words.lastIndex)
        return words[bucket]
    }

    private fun rateForPreset(preset: String): Double {
        val numeric = preset.trim().lowercase().removeSuffix("x").toDoubleOrNull()
        if (numeric != null && numeric > 0.0) return numeric
        return when (preset.lowercase()) {
            "montage" -> 0.85
            "hero" -> 1.15
            "bullet" -> 1.40
            "jump cut", "jump-cut" -> 1.55
            "flash in", "flash-in" -> 1.25
            "flash out", "flash-out" -> 0.8
            else -> 1.0
        }
    }

    /** [clip] cropped to where its auto reframe window stands at [local] clip seconds. */
    fun reframedAt(clip: ClipView, local: Double): ClipView {
        if (clip.focusX.isEmpty() && clip.focusY.isEmpty()) return clip
        val base = Framing.crop(clip) ?: CropRect.FULL
        val w = clip.reframeW.toFloat().coerceIn(CropRect.MIN_SIDE, 1f)
        val h = clip.reframeH.toFloat().coerceIn(CropRect.MIN_SIDE, 1f)
        val left = (keyed(clip.focusX, local, 0.5).toFloat() - w / 2f).coerceIn(0f, 1f - w)
        val top = (keyed(clip.focusY, local, 0.5).toFloat() - h / 2f).coerceIn(0f, 1f - h)
        val window = CropRect(base.left + left * base.width, base.top + top * base.height, w * base.width, h * base.height)
        return clip.copy(crop = window.encode(), focusX = emptyList(), focusY = emptyList())
    }

    /** [item] where its tracked path puts it at [time]; itself when it follows nothing. */
    fun posedText(item: TextOverlayItem, time: Double): TextOverlayItem {
        if (item.trackX.isEmpty() && item.trackY.isEmpty()) return item
        val local = time - item.startSec
        val sticker = item.stickerPlacement
        return if (sticker != null) {
            item.copy(
                stylePreset = sticker.copy(
                    x = keyed(item.trackX, local, sticker.x.toDouble()).toFloat().coerceIn(0f, 1f),
                    y = keyed(item.trackY, local, sticker.y.toDouble()).toFloat().coerceIn(0f, 1f),
                ).encode(),
                trackX = emptyList(),
                trackY = emptyList(),
            )
        } else {
            item.copy(
                x = keyed(item.trackX, local, item.x),
                y = keyed(item.trackY, local, item.y),
                trackX = emptyList(),
                trackY = emptyList(),
            )
        }
    }

    /** [clip] as the preview and the exporters see it: a deactivated clip is black and silent. */
    fun shown(clip: ClipView): ClipView = if (!clip.off) clip else clip.copy(
        opacity = 0.0,
        volume = 0.0,
        motionOpacity = emptyList(),
        motionVolume = emptyList(),
        background = "",
    )

    fun rendered(project: EditProject): EditProject {
        val seen = Lanes.view(project)
        return if (seen.clips.none { it.off }) seen else seen.copy(clips = seen.clips.map(::shown))
    }

    /** Main track (lane 0) is magnetic; overlay clips keep their own start time. */
    internal fun repack(clips: List<ClipView>): List<ClipView> {
        var cursor = 0.0
        return clips.map {
            if (it.lane != 0u) return@map it.copy()
            val copy = it.copy(start = cursor)
            cursor += copy.duration
            copy
        }
    }

    private fun mp4(width: Int, height: Int, durationMs: Int): ByteArray {
        val ftyp = box("ftyp", ascii("isom") + intBytes(0) + ascii("isom") + ascii("iso2") + ascii("mp41"))
        val mvhd = box("mvhd", ByteArray(100).also { mv ->
            putInt(mv, 12, 1000)
            putInt(mv, 16, durationMs)
            putInt(mv, 20, 0x00010000)
            mv[24 + 16] = 0x40
        })
        val tkhdPayload = ByteArray(84)
        tkhdPayload[0] = 0
        tkhdPayload[3] = 3
        putInt(tkhdPayload, 12, 1)
        putInt(tkhdPayload, 20, durationMs)
        tkhdPayload[40] = 1
        putInt(tkhdPayload, 76, width shl 16)
        putInt(tkhdPayload, 80, height shl 16)
        val tkhd = box("tkhd", tkhdPayload)
        val mdhd = box("mdhd", ByteArray(24).also {
            putInt(it, 12, 1000)
            putInt(it, 16, durationMs)
        })
        val hdlr = box("hdlr", ByteArray(25).also {
            ascii("vide").copyInto(it, 8)
            ascii("VideoHandler").copyInto(it, 12)
        })
        val vmhd = box("vmhd", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0))
        val dinf = box("dinf", box("dref", byteArrayOf(0, 0, 0, 0, 0, 0, 0, 1) + box("url ", byteArrayOf(0, 0, 0, 1))))
        val sample = lengthPrefixed(idrNal)
        val avc1 = sampleEntry(width, height)
        val stsd = box("stsd", intBytes(0) + intBytes(1) + avc1)
        val stts = box("stts", intBytes(0) + intBytes(1) + intBytes(1) + intBytes(durationMs.coerceAtLeast(1)))
        val stsc = box("stsc", intBytes(0) + intBytes(1) + intBytes(1) + intBytes(1) + intBytes(1))
        val stsz = box("stsz", intBytes(0) + intBytes(0) + intBytes(1) + intBytes(sample.size))
        val stco = box("stco", intBytes(0) + intBytes(1) + intBytes(0))
        val stbl = box("stbl", stsd + stts + stsc + stsz + stco)
        val minf = box("minf", vmhd + dinf + stbl)
        val mdia = box("mdia", mdhd + hdlr + minf)
        val trak = box("trak", tkhd + mdia)
        val moov = box("moov", mvhd + trak)
        val mdat = box("mdat", sample)
        val chunkOffset = ftyp.size + moov.size + 8
        val file = ftyp + moov + mdat
        putInt(file, ftyp.size + moov.size - 4, chunkOffset)
        return file
    }

    private fun sampleEntry(width: Int, height: Int): ByteArray {
        val avcC = box("avcC", avcDecoderConfig())
        val head = ByteArray(78)
        putShort(head, 6, 1)
        putShort(head, 24, width)
        putShort(head, 26, height)
        putInt(head, 28, 0x00480000)
        putInt(head, 32, 0x00480000)
        putShort(head, 40, 1)
        putShort(head, 74, 0x0018)
        putShort(head, 76, 0xFFFF)
        return box("avc1", head + avcC)
    }

    private fun avcDecoderConfig(): ByteArray {
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x0a, 0xf8.toByte(), 0x41, 0xa2.toByte())
        val pps = byteArrayOf(0x68, 0xce.toByte(), 0x38, 0x80.toByte())
        return byteArrayOf(1, 0x42, 0, 0x0a, 0xff.toByte(), 0xe1.toByte()) +
            shortBytes(sps.size) + sps + byteArrayOf(1) + shortBytes(pps.size) + pps
    }

    private val idrNal = byteArrayOf(
        0x65, 0x88.toByte(), 0x84.toByte(), 0x00, 0x0f, 0xff.toByte(), 0xf8.toByte(), 0x7f, 0x00, 0x00, 0x03, 0x00,
    )

    private fun lengthPrefixed(nal: ByteArray) = intBytes(nal.size) + nal

    private fun shortBytes(value: Int) = byteArrayOf((value ushr 8).toByte(), value.toByte())

    private fun putShort(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 8).toByte()
        target[offset + 1] = value.toByte()
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        putInt(out, 0, out.size)
        ascii(type).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun ascii(value: String) = value.toByteArray(Charsets.US_ASCII)

    private fun intBytes(value: Int) = ByteArray(4).also { putInt(it, 0, value) }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }
}
