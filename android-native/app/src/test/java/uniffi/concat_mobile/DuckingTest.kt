package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuckingTest {
    private val rate = 16_000

    /** Silence, then a second of tone from 2 s to 3 s, then silence until 5 s. */
    private val samples = FloatArray(rate * 5) { i -> if (i in rate * 2 until rate * 3) (if (i % 40 < 20) 0.3f else -0.3f) else 0f }

    @Test fun findsTheSpokenStretch() {
        val spans = Ducking.speech(samples, rate)
        assertEquals(1, spans.size)
        assertEquals(2.0, spans[0].first, 0.06)
        assertEquals(3.0, spans[0].second, 0.06)
        assertTrue(Ducking.speech(FloatArray(rate), rate).isEmpty())
    }

    @Test fun volumeDropsDuringSpeechAndReturns() {
        val keys = Ducking.keys(listOf(2.0 to 3.0), 5.0, 1.0, 0.2)
        fun at(time: Double) = EditOps.keyed(keys, time, 1.0)
        assertEquals(1.0, at(0.5), 1e-9)
        assertEquals(0.2, at(2.5), 1e-9)
        assertEquals(1.0, at(4.0), 1e-9)
        assertTrue(at(1.9) > 0.2 && at(1.9) < 1.0)
        assertTrue(Ducking.keys(listOf(9.0 to 10.0), 5.0, 1.0, 0.2).isEmpty())
    }

    @Test fun previewGainFollowsTheKeysAndASplitKeepsThem() {
        val item = AudioItem(
            id = "m", sourcePath = "m.mp3", start = 1.0, duration = 5.0, sourceOffset = 0.0,
            volume = 1.0, fadeIn = 0.0, fadeOut = 0.0, volumeKeys = Ducking.keys(listOf(2.0 to 3.0), 5.0, 1.0, 0.2),
        )
        assertEquals(0.2, EditOps.audioGain(item, 3.5), 1e-9)
        val project = EditProject(emptyList(), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0), audios = listOf(item))
        val parts = TimelineOps.splitAudio(project, "m", 3.5).audios
        assertEquals(0.2, EditOps.audioGain(parts[0], 3.4), 1e-9)
        assertEquals(0.2, EditOps.audioGain(parts[1], 3.6), 1e-9)
        assertEquals(1.0, EditOps.audioGain(parts[1], 5.5), 1e-9)
    }
}
