package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneCutDetectorTest {
    private fun frames(scene: (Int) -> Pair<Int, Int>): List<SceneFrame> = (0 until 40).map { index ->
        val (luma, chroma) = scene(index)
        SceneFrame(index * 50_000L, ByteArray(16) { luma.toByte() }, ByteArray(8) { chroma.toByte() })
    }

    @Test
    fun reportsTheFirstMeasuredFrameOfAHardCut() {
        val measured = frames { index -> (if (index < 17) 24 else 210) to 128 }
        assertEquals(listOf(850_000L), SceneCutDetector.findCuts(measured, 0, 2_000_000L))
    }

    @Test
    fun catchesAColorOnlyCutAndIgnoresShortFlashes() {
        val colorOnly = frames { index -> 100 to if (index < 18) 60 else 210 }
        assertEquals(listOf(900_000L), SceneCutDetector.findCuts(colorOnly, 0, 2_000_000L))
        val flash = frames { index -> (if (index in 15..16) 240 else 55) to 128 }
        assertTrue(SceneCutDetector.findCuts(flash, 0, 2_000_000L).isEmpty())
    }

    @Test
    fun canReturnNoCutsWithoutInventingFixedIntervals() {
        val gradual = frames { index -> (30 + 4 * index) to 128 }
        assertTrue(SceneCutDetector.findCuts(gradual, 0, 2_000_000L).isEmpty())
    }
}
