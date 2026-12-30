package org.standalones.concat.spike

import kotlin.math.max
import kotlin.math.sqrt
import uniffi.concat_mobile.CaptionLine

/** What can be worked out from a transcript and the sound itself: caption lines, pauses and filler words. */
internal object SpeechCuts {
    private val filler = Regex("^(u+m+|u+h+m*|e+h+m*|e+m+|e{3,}|e+r+m*|h+m+|m{2,}|anu)$")

    fun isFiller(word: String): Boolean = filler.matches(word.lowercase().filter { it.isLetter() })

    /** The (from, to) seconds of the filler words among one-word cues. */
    fun fillers(words: List<LocalWhisper.Cue>): List<Pair<Double, Double>> =
        words.filter { isFiller(it.text) }.map { it.startSeconds to it.endSeconds }

    /** Group one-word cues into caption lines that break at pauses and at the end of sentences. */
    fun lines(
        words: List<LocalWhisper.Cue>,
        maxChars: Int = 32,
        maxWords: Int = 6,
        pauseSec: Double = 0.6,
    ): List<CaptionLine> {
        val lines = ArrayList<CaptionLine>()
        val held = ArrayList<LocalWhisper.Cue>()
        fun flush() {
            if (held.isEmpty()) return
            val start = held.first().startSeconds
            lines.add(
                CaptionLine(
                    start,
                    held.last().endSeconds,
                    held.joinToString(" ") { it.text },
                    held.map { it.startSeconds - start },
                ),
            )
            held.clear()
        }
        for (cue in words) {
            // A word holds no spaces, so that word times and words stay one to one.
            val word = cue.copy(text = cue.text.trim().replace(Regex("\\s+"), ""))
            if (word.text.isEmpty() || (word.text.startsWith("[") && word.text.endsWith("]"))) continue
            val last = held.lastOrNull()
            if (last != null && (
                    word.startSeconds - last.endSeconds > pauseSec ||
                        held.sumOf { it.text.length + 1 } + word.text.length > maxChars ||
                        held.size >= maxWords ||
                        last.text.last() in ".?!"
                    )
            ) {
                flush()
            }
            held.add(word)
        }
        flush()
        return lines
    }

    /**
     * Stretches of at least [minSec] without speech, as (from, to) seconds. [padSec] of quiet is
     * left next to speech so that words are not clipped.
     */
    fun pauses(samples: FloatArray, rate: Int, minSec: Double = 0.6, padSec: Double = 0.15): List<Pair<Double, Double>> {
        val window = rate / 50
        if (window <= 0 || samples.size < window) return emptyList()
        val loudness = DoubleArray(samples.size / window) { i ->
            var sum = 0.0
            for (j in i * window until (i + 1) * window) sum += samples[j].toDouble() * samples[j]
            sqrt(sum / window)
        }
        val speech = loudness.sorted()[((loudness.size - 1) * 0.95).toInt()]
        // Sound that is quiet throughout has nothing to tell speech from.
        if (speech < QUIET) return emptyList()
        val limit = max(QUIET, speech * 0.12)
        val step = window.toDouble() / rate
        val found = ArrayList<Pair<Double, Double>>()
        var i = 0
        while (i < loudness.size) {
            if (loudness[i] >= limit) {
                i++
                continue
            }
            var end = i
            while (end < loudness.size && loudness[end] < limit) end++
            if ((end - i) * step >= minSec) {
                val from = if (i == 0) 0.0 else i * step + padSec
                val to = if (end == loudness.size) end * step else end * step - padSec
                if (to - from > 0.1) found.add(from to to)
            }
            i = end
        }
        return found
    }

    /**
     * Cuts a long recording into pieces of at most [longest] seconds, each boundary at the quietest
     * moment of its last [search] seconds so that no word is split between two pieces.
     */
    fun pieces(samples: FloatArray, rate: Int, longest: Double = 30.0, search: Double = 5.0): List<IntRange> {
        val most = (longest * rate).toInt()
        val back = (search * rate).toInt().coerceIn(0, most / 2)
        val window = (rate / 50).coerceAtLeast(1)
        require(most > 0) { "Panjang potongan tidak sah." }
        val pieces = ArrayList<IntRange>()
        var from = 0
        while (samples.size - from > most) {
            var cut = from + most
            var quietest = Double.MAX_VALUE
            var at = from + most - window
            while (at >= from + most - back) {
                var sum = 0.0
                for (i in at until at + window) sum += samples[i].toDouble() * samples[i]
                if (sum < quietest) {
                    quietest = sum
                    cut = at + window / 2
                }
                at -= window
            }
            pieces.add(from until cut)
            from = cut
        }
        if (samples.size > from) pieces.add(from until samples.size)
        return pieces
    }

    /**
     * The stretches to take out for the words at [chosen] in [words]: each word up to the next one
     * when that follows closely, so that no breath is left behind between two removed words.
     */
    fun wordRanges(words: List<LocalWhisper.Cue>, chosen: Set<Int>): List<Pair<Double, Double>> =
        chosen.filter { it in words.indices }.sorted().map { index ->
            val word = words[index]
            val next = words.getOrNull(index + 1)
            val end = if (next != null && next.startSeconds - word.endSeconds < 0.3) next.startSeconds else word.endSeconds
            word.startSeconds to end
        }

    private const val QUIET = 0.008
}
