package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEnhanceTest {
    private val clip = ClipView("a", "a", 0u, 0.0, 4.0)
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun aDarkFlatBluePictureIsBrightenedSpreadAndWarmed() {
        val pixels = IntArray(100) { if (it % 2 == 0) rgb(30, 40, 70) else rgb(50, 60, 90) }
        val better = AutoEnhance.apply(clip, pixels)
        assertTrue(better.exposure > 0.3f)
        assertTrue(better.contrast > 0.2f)
        assertTrue(better.temperature > 0.2f)
        assertTrue(better.sharpen > 0f)
    }

    @Test fun aWellExposedNeutralPictureIsLeftNearlyAlone() {
        val pixels = IntArray(256) { rgb(it, it, it) }
        val better = AutoEnhance.apply(clip, pixels)
        assertEquals(0f, better.exposure, 0.1f)
        assertEquals(0f, better.contrast, 0f)
        assertEquals(0f, better.temperature, 1e-4f)
        assertEquals(0f, better.tint, 1e-4f)
    }
}
