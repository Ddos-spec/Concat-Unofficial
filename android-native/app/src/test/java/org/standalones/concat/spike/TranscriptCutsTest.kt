package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptCutsTest {
    private fun word(from: Double, to: Double) = LocalWhisper.Cue(from, to, "kata")

    @Test fun aMarkedWordGoesUpToTheNextOneThatFollowsClosely() {
        val words = listOf(word(0.0, 0.4), word(0.5, 0.9), word(2.0, 2.4))
        assertEquals(listOf(0.0 to 0.5), SpeechCuts.wordRanges(words, setOf(0)))
        // Before a pause, and at the end, only the word itself goes.
        assertEquals(listOf(0.5 to 0.9, 2.0 to 2.4), SpeechCuts.wordRanges(words, setOf(2, 1, 9)))
    }

    @Test fun longSoundIsCutWhereItIsQuiet() {
        val rate = 1_000
        val samples = FloatArray(70 * rate) { 0.5f }
        for (i in 27 * rate until 28 * rate) samples[i] = 0f
        val pieces = SpeechCuts.pieces(samples, rate)
        assertEquals(0, pieces.first().first)
        assertEquals(samples.size - 1, pieces.last().last)
        for ((one, next) in pieces.zipWithNext()) assertEquals(one.last + 1, next.first)
        assertTrue(pieces.all { it.last - it.first < 30 * rate })
        assertTrue(pieces.first().last in 27 * rate until 28 * rate)
    }

    @Test fun shortSoundStaysWhole() {
        assertEquals(listOf(0 until 500), SpeechCuts.pieces(FloatArray(500), 1_000))
    }
}
