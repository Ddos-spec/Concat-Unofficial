package uniffi.concat_mobile

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Lowering music while someone speaks: where the speech is, and the volume keys that follow it. */
internal object Ducking {
    private const val WINDOW_SEC = 0.05
    private const val RAMP_SEC = 0.25

    /** Stretches that carry sound well above the quiet of [samples], as (from, to) seconds. */
    fun speech(samples: FloatArray, rate: Int): List<Pair<Double, Double>> {
        val window = (rate * WINDOW_SEC).toInt()
        if (window <= 0 || samples.size < window) return emptyList()
        val loudness = DoubleArray(samples.size / window) { i ->
            var sum = 0.0
            for (j in i * window until (i + 1) * window) sum += samples[j].toDouble() * samples[j]
            sqrt(sum / window)
        }
        val loud = loudness.sorted()[((loudness.size - 1) * 0.95).toInt()]
        val limit = max(0.012, loud * 0.15)
        val found = loudness.indices.filter { loudness[it] >= limit }
            .map { it * WINDOW_SEC to (it + 1) * WINDOW_SEC }
        // Short gaps are breaths between words; very short bursts are clicks, not speech.
        return merged(found, 0.6).filter { it.second - it.first >= 0.15 }
    }

    /** [spans] in order, with any two closer than [gap] seconds made one. */
    fun merged(spans: List<Pair<Double, Double>>, gap: Double): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        for (span in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && span.first - last.second <= gap) {
                out[out.lastIndex] = last.first to max(last.second, span.second)
            } else {
                out.add(span)
            }
        }
        return out
    }

    /**
     * Volume keys for a sound of [duration] seconds that plays at [volume] and drops to
     * [volume] times [level] during [spans] (seconds from the sound's own start). Empty when
     * nothing overlaps.
     */
    fun keys(
        spans: List<Pair<Double, Double>>,
        duration: Double,
        volume: Double,
        level: Double,
    ): List<Pair<Double, Double>> {
        val inside = merged(spans, RAMP_SEC * 2).filter { it.second > 0.0 && it.first < duration }
        if (inside.isEmpty()) return emptyList()
        val low = volume * level
        val keys = ArrayList<Pair<Double, Double>>()
        fun put(time: Double, value: Double) {
            val at = time.coerceIn(0.0, duration)
            if (keys.isNotEmpty() && at - keys.last().first < 0.001) keys[keys.lastIndex] = at to value
            else keys.add(at to value)
        }
        if (inside.first().first > RAMP_SEC) put(0.0, volume)
        for ((from, to) in inside) {
            if (from > 0.0) put(from - RAMP_SEC, volume)
            put(max(from, 0.0), low)
            put(min(to, duration), low)
            if (to < duration) put(to + RAMP_SEC, volume)
        }
        return keys
    }

    /** The keys of the part [from]..[to] of a sound, timed from the part's own start. */
    fun slice(keys: List<Pair<Double, Double>>, from: Double, to: Double): List<Pair<Double, Double>> {
        if (keys.isEmpty()) return keys
        val first = keys.first().second
        val inner = keys.filter { it.first > from + 0.001 && it.first < to - 0.001 }.map { it.first - from to it.second }
        return listOf(0.0 to EditOps.keyed(keys, from, first)) + inner + (to - from to EditOps.keyed(keys, to, first))
    }
}
