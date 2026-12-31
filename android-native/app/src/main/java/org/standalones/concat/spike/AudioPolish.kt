package org.standalones.concat.spike

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** What the audio cleanup makes of a clip's sound. */
internal enum class CleanMode(val label: String, val needsDenoiser: Boolean) {
    DENOISE("Noise", true),
    CLARIFY("Perjelas suara", false),
    LEVEL("Normalkan volume", false),
    VOCALS("Vokal saja", true),
    CENTRE("Vokal lagu", false),
    BACKING("Iringan saja", false),
}

/** Plain signal processing on mono 16-bit samples. */
internal object AudioPolish {
    private const val FULL = 32768.0
    private const val TARGET_DB = -16.0
    private const val CEILING = 0.89

    private fun decibels(value: Double) = 20.0 * log10(max(value, 1e-9))

    private fun gain(db: Double) = 10.0.pow(db / 20.0)

    private fun sample(value: Double): Short =
        value.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

    /**
     * The voice of a song: what both stereo channels share ([mid]) between 240 and 4200 Hz, turned
     * down where the channels differ ([side]). The desktop's method (concat-speech's stems.rs).
     */
    fun centreVoice(mid: ShortArray, side: ShortArray, rate: Int): ShortArray {
        val high = 1.0 / (1.0 + 2.0 * PI * 240.0 / rate)
        val x = 2.0 * PI * 4200.0 / rate
        val low = x / (1.0 + x)
        var before = 0.0
        var passedHigh = 0.0
        var passedLow = 0.0
        return ShortArray(mid.size) { i ->
            val centre = mid[i].toDouble()
            val apart = side.getOrElse(i) { 0 }.toDouble()
            passedHigh = high * (passedHigh + centre - before)
            before = centre
            passedLow += low * (passedHigh - passedLow)
            val total = abs(centre) + abs(apart)
            sample(passedLow * if (total > 0.0) abs(centre) / total else 0.5)
        }
    }

    /** Removes rumble below [cutoff] Hz. */
    fun highPass(input: ShortArray, rate: Int, cutoff: Double = 90.0): ShortArray {
        val w = 2.0 * PI * cutoff / rate
        val alpha = sin(w) / (2.0 * 0.7071)
        val c = cos(w)
        val a0 = 1.0 + alpha
        val b0 = (1.0 + c) / 2.0 / a0
        val b1 = -(1.0 + c) / a0
        val a1 = -2.0 * c / a0
        val a2 = (1.0 - alpha) / a0
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0
        return ShortArray(input.size) { i ->
            val x = input[i].toDouble()
            val y = b0 * x + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            sample(y)
        }
    }

    /** Evens out loud and soft words: levels above [thresholdDb] rise [ratio] times more slowly. */
    fun compress(input: ShortArray, rate: Int, thresholdDb: Double = -24.0, ratio: Double = 3.0): ShortArray {
        val attack = exp(-1.0 / (0.005 * rate))
        val release = exp(-1.0 / (0.12 * rate))
        var envelope = 0.0
        return ShortArray(input.size) { i ->
            val level = abs(input[i] / FULL)
            val hold = if (level > envelope) attack else release
            envelope = hold * envelope + (1.0 - hold) * level
            val over = decibels(envelope) - thresholdDb
            val cut = if (over > 0.0) over * (1.0 - 1.0 / ratio) else 0.0
            sample(input[i] * gain(-cut))
        }
    }

    /** Loudness of the parts that carry sound, in dB below full scale; null for silence. */
    fun loudness(input: ShortArray, rate: Int): Double? {
        val block = max(1, rate * 2 / 5)
        var sum = 0.0
        var count = 0
        var at = 0
        while (at < input.size) {
            val end = min(input.size, at + block)
            var square = 0.0
            for (i in at until end) square += (input[i] / FULL) * (input[i] / FULL)
            val mean = square / (end - at)
            if (decibels(sqrt(mean)) > -50.0) {
                sum += mean
                count++
            }
            at = end
        }
        return if (count == 0) null else decibels(sqrt(sum / count))
    }

    /** Brings the sound to a common speaking loudness without letting peaks clip. */
    fun level(input: ShortArray, rate: Int): ShortArray {
        val now = loudness(input, rate) ?: return input.copyOf()
        val factor = gain((TARGET_DB - now).coerceAtMost(24.0))
        val knee = CEILING * 0.8
        return ShortArray(input.size) { i ->
            var value = input[i] / FULL * factor
            val size = abs(value)
            // Above the knee, peaks bend towards the ceiling instead of being cut off flat.
            if (size > knee) value = (if (value < 0) -1.0 else 1.0) * (knee + (CEILING - knee) * tanh((size - knee) / (CEILING - knee)))
            sample(value * FULL)
        }
    }

    fun clarify(input: ShortArray, rate: Int): ShortArray = level(compress(highPass(input, rate), rate), rate)
}
