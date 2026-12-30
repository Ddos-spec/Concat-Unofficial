package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTimingTest {
    @Test fun lyricsFollowWhereAndHowFastTheMusicPlays() {
        val audio = AudioItem("m", "song.m4a", start = 5.0, duration = 10.0, sourceOffset = 30.0, volume = 1.0, fadeIn = 0.0, fadeOut = 0.0, playbackRate = 2.0)
        val lines = listOf(
            CaptionLine(4.0, 8.0, "satu dua", listOf(0.0, 2.0)),
            // Sung after the music on the timeline has ended.
            CaptionLine(21.0, 23.0, "tiga"),
        )
        val placed = EditOps.onTimeline(lines, audio).single()
        assertEquals(7.0, placed.start, 1e-9)
        assertEquals(9.0, placed.end, 1e-9)
        assertEquals(listOf(0.0, 1.0), placed.wordStarts)
    }
}
