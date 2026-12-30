package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerMotionTest {
    @Test
    fun onlyTheLoopingAnimationsChangeSizeOrAngle() {
        for (still in listOf("", "POP", "FADE")) {
            assertEquals(1f, StickerMotion.scale(still, 0.3), 0f)
            assertEquals(0f, StickerMotion.turn(still, 0.3), 0f)
        }
        assertTrue(StickerMotion.scale("PULSE", 0.2) > 1.05f)
        assertEquals(90f, StickerMotion.turn("SPIN", 0.5), 0.01f)
        assertEquals(15f, StickerMotion.turn("SWING", 0.25), 0.01f)
    }

    @Test
    fun entrancesOnTheMenuAreOnesTheRendererKnows() {
        val looping = setOf("PULSE", "SPIN", "SWING")
        for (key in StickerMotion.options.keys) {
            if (key.isEmpty() || key in looping) continue
            assertTrue(key, KineticPreset.entries.any { it.name == key })
        }
    }
}
