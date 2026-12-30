package org.standalones.concat.spike

import kotlin.math.max
import kotlin.math.sqrt

/** Where the sound jumps in loudness: the hits a cut can land on. */
internal object BeatDetector {
    private const val HOP = 256
    private const val MIN_GAP_SEC = 0.25

    /** Seconds from the start of [samples], which are mono at [rate]. */
    fun detect(samples: FloatArray, rate: Int): List<Double> {
        require(rate > 0) { "Laju sampel tidak valid." }
        val frames = samples.size / HOP
        if (frames < 8) return emptyList()
        val energy = FloatArray(frames) { frame ->
            var sum = 0f
            for (i in frame * HOP until (frame + 1) * HOP) sum += samples[i] * samples[i]
            sqrt(sum / HOP)
        }
        val rise = FloatArray(frames) { if (it == 0) 0f else max(0f, energy[it] - energy[it - 1]) }
        val window = (rate / HOP / 2).coerceAtLeast(1)
        val loudest = rise.max()
        if (loudest <= 0.005f) return emptyList()
        val beats = ArrayList<Double>()
        for (i in 1 until frames - 1) {
            if (rise[i] < rise[i - 1] || rise[i] < rise[i + 1]) continue
            var sum = 0f
            val from = max(0, i - window)
            val to = minOf(frames - 1, i + window)
            for (j in from..to) sum += rise[j]
            // A hit stands well above its surroundings and is not just noise.
            if (rise[i] < sum / (to - from + 1) * 2f + loudest * 0.12f) continue
            val at = i.toDouble() * HOP / rate
            if (beats.isEmpty() || at - beats.last() >= MIN_GAP_SEC) beats.add(at)
        }
        return beats
    }
}
