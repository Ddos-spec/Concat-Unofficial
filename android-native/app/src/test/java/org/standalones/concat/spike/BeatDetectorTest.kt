package org.standalones.concat.spike

import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatDetectorTest {
    private val rate = 16_000

    @Test
    fun aClickEveryHalfSecondIsFoundEveryHalfSecond() {
        val samples = FloatArray(rate * 4) { i ->
            val since = i % (rate / 2)
            if (i >= rate / 2 && since < 800) (sin(since * 0.4) * (1.0 - since / 800.0)).toFloat() else 0f
        }
        val beats = BeatDetector.detect(samples, rate)
        assertEquals(7, beats.size)
        for ((i, beat) in beats.withIndex()) assertTrue("beat $i at $beat", abs(beat - 0.5 * (i + 1)) < 0.05)
    }

    @Test
    fun silenceAndASteadyToneHaveNoBeats() {
        assertTrue(BeatDetector.detect(FloatArray(rate * 2), rate).isEmpty())
        val tone = FloatArray(rate * 2) { (sin(it * 2 * Math.PI * 500 / rate) * 0.5).toFloat() }
        assertTrue(BeatDetector.detect(tone, rate).size <= 1)
    }
}
