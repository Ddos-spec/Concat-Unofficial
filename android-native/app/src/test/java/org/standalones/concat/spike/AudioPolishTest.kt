package org.standalones.concat.spike

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPolishTest {
    private val rate = 48_000

    private fun tone(hz: Double, amplitude: Double) =
        ShortArray(rate) { (amplitude * 32767 * sin(2 * PI * hz * it / rate)).toInt().toShort() }

    private fun peak(samples: ShortArray) = samples.drop(rate / 10).maxOf { abs(it.toInt()) } / 32768.0

    @Test fun quietAndLoudSoundEndUpAtTheSameLoudness() {
        val quiet = AudioPolish.level(tone(440.0, 0.03), rate)
        val loud = AudioPolish.level(tone(440.0, 0.9), rate)
        assertEquals(-16.0, AudioPolish.loudness(quiet, rate)!!, 0.5)
        assertEquals(-16.0, AudioPolish.loudness(loud, rate)!!, 0.5)
        assertTrue(peak(AudioPolish.level(tone(440.0, 0.9), rate)) <= 0.9)
        assertNull(AudioPolish.loudness(ShortArray(rate), rate))
    }

    @Test fun rumbleGoesAndSpeechBandStays() {
        assertTrue(peak(AudioPolish.highPass(tone(20.0, 0.5), rate)) < 0.05)
        assertEquals(0.5, peak(AudioPolish.highPass(tone(1000.0, 0.5), rate)), 0.02)
    }

    @Test fun compressionNarrowsTheGapBetweenLoudAndSoft() {
        val soft = peak(AudioPolish.compress(tone(300.0, 0.05), rate))
        val loud = peak(AudioPolish.compress(tone(300.0, 0.8), rate))
        assertTrue(loud / soft < 8.0)
    }

    @Test fun aCentredVoiceStaysAndASoundOnlyInTheSidesGoes() {
        val voice = tone(1000.0, 0.5)
        val silent = ShortArray(rate)
        assertTrue(peak(AudioPolish.centreVoice(voice, silent, rate)) > 0.3)
        // Left and right in opposite phase: nothing in the middle.
        assertEquals(0.0, peak(AudioPolish.centreVoice(silent, voice, rate)), 0.001)
        assertTrue(peak(AudioPolish.centreVoice(tone(40.0, 0.5), silent, rate)) < 0.15)
    }

    @Test fun theSideMixRemovesWhatBothChannelsShare() {
        // Two stereo frames: a centred sound, then one only on the left.
        val input = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        input.putShort(1000).putShort(1000).putShort(1000).putShort(0).flip()
        val out = ShortArray(2)
        DenoiseAudioFile.downmix(input, 2, 2, 0L, out, side = true)
        assertArrayEquals(shortArrayOf(0, 500), out)
    }
}
