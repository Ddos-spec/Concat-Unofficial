package org.standalones.concat.spike

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.SoftwareText
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeechCutsTest {
    private fun word(start: Double, end: Double, text: String) = LocalWhisper.Cue(start, end, text)

    @Test
    fun wordsBecomeLinesThatBreakAtPausesAndSentenceEnds() {
        val lines = SpeechCuts.lines(
            listOf(
                word(0.0, 0.3, " Halo"), word(0.4, 0.7, " semua."), word(0.8, 1.0, " Hari"),
                word(1.1, 1.3, " ini"), word(2.5, 2.9, " kita"), word(3.0, 3.1, "[BLANK_AUDIO]"),
            ),
        )
        assertEquals(listOf("Halo semua.", "Hari ini", "kita"), lines.map { it.text })
        assertEquals(0.8, lines[1].start, 1e-9)
        assertEquals(1.3, lines[1].end, 1e-9)
        assertEquals(2, lines[1].wordStarts.size)
        assertEquals(0.3, lines[1].wordStarts[1], 1e-9)
    }

    @Test
    fun onlyFillerWordsAreCalledFillers() {
        for (filler in listOf("um", "Umm,", "uh", "eh", "ehm", "emm", "hmm", "anu", "eee")) {
            assertTrue(filler, SpeechCuts.isFiller(filler))
        }
        for (real in listOf("u", "ini", "aku", "mama", "he", "the", "...")) {
            assertFalse(real, SpeechCuts.isFiller(real))
        }
        assertEquals(listOf(0.5 to 0.8), SpeechCuts.fillers(listOf(word(0.0, 0.4, "Jadi"), word(0.5, 0.8, "ehm,"))))
    }

    @Test
    fun aLongSilenceBetweenSpeechIsFound() {
        val rate = 16_000
        val samples = FloatArray(rate * 3) { i ->
            if (i in rate until rate * 2) 0f else (0.4 * sin(2 * PI * 220 * i / rate)).toFloat()
        }
        val found = SpeechCuts.pauses(samples, rate)
        assertEquals(1, found.size)
        assertEquals(1.15, found[0].first, 0.03)
        assertEquals(1.85, found[0].second, 0.03)
        assertTrue(SpeechCuts.pauses(FloatArray(rate * 3), rate).isEmpty())
    }

    @Test
    fun cuttingRangesKeepsTheRestOfTheClipInOrder() {
        val clips = listOf(
            ClipView("a", "a.mp4", 0u, 0.0, 10.0, "a.mp4"),
            ClipView("b", "b.mp4", 0u, 10.0, 2.0, "b.mp4"),
        )
        val project = EditProject(clips, emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))
        val cut = TimelineOps.removeRanges(project, "a", listOf(8.0 to 10.0, 0.0 to 1.0, 4.0 to 5.0))
        val pieces = cut.clips.filter { it.sourcePath == "a.mp4" }
        assertEquals(listOf(1.0, 5.0), pieces.map { it.sourceOffset })
        assertEquals(listOf(3.0, 3.0), pieces.map { it.duration })
        assertEquals(6.0, cut.clips.first { it.id == "b" }.start, 1e-9)
        // Cutting everything would leave no clip, so nothing is done.
        assertEquals(project, TimelineOps.removeRanges(project, "a", listOf(0.0 to 10.0)))
    }

    @Test
    fun karaokeLightsWordsAsTheyAreSpoken() {
        val starts = listOf(0.0, 0.5, 1.2)
        assertEquals(4, SoftwareText.karaokeChars("Halo semua orang", starts, 0.1))
        assertEquals(10, SoftwareText.karaokeChars("Halo semua orang", starts, 0.6))
        assertEquals(16, SoftwareText.karaokeChars("Halo semua orang", starts, 5.0))
        // Edited words no longer match their times.
        assertNull(SoftwareText.karaokeChars("Halo semua", starts, 0.1))
        assertNull(SoftwareText.karaokeChars("Halo", emptyList(), 0.1))
    }
}
