package uniffi.concat_mobile

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A stretch of speech heard in a clip, in seconds from the clip's start. */
internal data class Spoken(val from: Double, val to: Double, val text: String)

/** A part of a long clip worth posting on its own. */
internal data class Highlight(val from: Double, val to: Double, val score: Double, val title: String)

/**
 * Finds the short clips inside a long one from what the phone can measure: what is said, how
 * densely, and how loud. It follows rules, not a model's judgement of what is interesting.
 */
internal object Shorts {
    /** Loudness is measured over steps of this length. */
    const val STEP_SEC = 0.5

    private val hooks = listOf(
        "kenapa", "mengapa", "bagaimana", "gimana", "ternyata", "jangan", "rahasia", "pernah", "cara", "tips",
        "why", "how", "secret", "never", "stop",
    )

    /** Root-mean-square loudness of each [STEP_SEC] of [samples]. */
    fun loudness(samples: FloatArray, rate: Int): FloatArray {
        val size = (rate * STEP_SEC).toInt().coerceAtLeast(1)
        return FloatArray((samples.size + size - 1) / size) { step ->
            var sum = 0.0
            val end = min(samples.size, (step + 1) * size)
            for (i in step * size until end) sum += samples[i].toDouble() * samples[i]
            sqrt(sum / max(1, end - step * size)).toFloat()
        }
    }

    private fun loudShare(loud: FloatArray, from: Double, to: Double): Double {
        if (loud.isEmpty()) return 0.0
        val whole = loud.average()
        if (whole <= 0.0) return 0.0
        val first = (from / STEP_SEC).toInt().coerceIn(0, loud.size - 1)
        val last = (to / STEP_SEC).toInt().coerceIn(first, loud.size - 1)
        var sum = 0.0
        for (i in first..last) sum += loud[i]
        return min(2.0, sum / (last - first + 1) / whole)
    }

    /** Speech joined into sentences: broken at end punctuation or a pause. */
    fun sentences(cues: List<Spoken>): List<Spoken> {
        val out = ArrayList<Spoken>()
        var open: Spoken? = null
        for (cue in cues.filter { it.text.isNotBlank() && it.to > it.from }.sortedBy { it.from }) {
            val held = open
            open = when {
                held == null -> cue.copy(text = cue.text.trim())
                cue.from - held.to > 0.6 -> {
                    out.add(held)
                    cue.copy(text = cue.text.trim())
                }
                else -> Spoken(held.from, max(held.to, cue.to), "${held.text} ${cue.text.trim()}")
            }
            if (open.text.last() in ".?!") {
                out.add(open)
                open = null
            }
        }
        open?.let(out::add)
        return out
    }

    private fun title(text: String): String = text.split(' ').take(6).joinToString(" ").trimEnd('.', ',')

    private fun spoken(all: List<Spoken>, first: Int, last: Int, loud: FloatArray): Highlight {
        val from = all[first].from
        val to = all[last].to
        val words = (first..last).sumOf { all[it].text.split(' ').count(String::isNotBlank) }
        val opening = all[first].text.lowercase()
        var score = min(1.0, words / (to - from) / 3.0) + 0.5 * loudShare(loud, from, to)
        if (opening.last() in "?!" || hooks.any { hook -> opening.split(' ').take(4).contains(hook) }) score += 0.3
        if (all[last].text.last() in ".?!") score += 0.2
        return Highlight(from, to, score, title(all[first].text))
    }

    /**
     * Up to [count] parts of about [target] seconds, best first chosen, returned in time order.
     * With [cues] a part begins and ends on whole sentences; without, the loudest stretches win.
     */
    fun pick(duration: Double, cues: List<Spoken>, loud: FloatArray, target: Double, count: Int): List<Highlight> {
        require(duration >= target * 0.7) { "Klip terlalu pendek untuk dipotong jadi klip ${target.toInt()} detik." }
        val all = sentences(cues)
        val candidates = ArrayList<Highlight>()
        for (first in all.indices) {
            var last = first
            while (last + 1 < all.size && abs(all[last + 1].to - all[first].from - target) <= abs(all[last].to - all[first].from - target)) last++
            val length = all[last].to - all[first].from
            if (length in target * 0.7..target * 1.3) candidates.add(spoken(all, first, last, loud))
        }
        if (candidates.isEmpty()) {
            var from = 0.0
            val length = min(target, duration)
            while (from + length <= duration + 1e-6) {
                candidates.add(Highlight(from, from + length, loudShare(loud, from, from + length), ""))
                from += max(STEP_SEC, target / 4)
            }
        }
        val chosen = ArrayList<Highlight>()
        for (candidate in candidates.sortedByDescending { it.score }) {
            if (chosen.size >= count) break
            if (chosen.none { candidate.from < it.to && it.from < candidate.to }) chosen.add(candidate)
        }
        return chosen.sortedBy { it.from }
    }

    /**
     * A project of its own holding [from]..[to] of [clip] (seconds from the clip's start), with
     * what was said there as titles when [captions] is set.
     */
    fun cut(
        project: EditProject,
        clip: ClipView,
        from: Double,
        to: Double,
        cues: List<Spoken>,
        captions: Boolean,
        upright: Boolean,
    ): EditProject {
        var cut = EditProject(
            clips = listOf(clip.copy(start = 0.0)),
            texts = emptyList(),
            effects = emptyList(),
            video = if (upright) VideoInfo(1080u, 1920u, project.video.fps) else project.video.copy(),
        )
        val end = min(to, clip.duration)
        if (end < clip.duration - 0.06) {
            cut = EditOps.split(cut, clip.id, end)
            cut = cut.copy(clips = cut.clips.take(1))
        }
        if (from > 0.06) {
            cut = EditOps.split(cut, cut.clips.single().id, from)
            cut = cut.copy(clips = EditOps.repack(cut.clips.drop(1)))
        }
        if (captions) {
            val length = cut.clips.single().duration
            for (cue in cues) {
                val start = max(0.0, cue.from - from)
                val stop = min(length, cue.to - from)
                if (stop - start >= 0.3 && cue.text.isNotBlank()) {
                    cut = EditOps.addText(cut, cue.text.trim(), start, stop - start, "Bold")
                }
            }
        }
        return cut
    }
}
