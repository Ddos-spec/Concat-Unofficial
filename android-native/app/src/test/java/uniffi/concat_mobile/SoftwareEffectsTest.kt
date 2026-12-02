package uniffi.concat_mobile

import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareEffectsTest {
    private fun image(): Picture = Picture.create(8, 8, ColorSpace.RGB).also { image ->
        val pixels = image.getPlaneData(0)
        for (i in 0 until 64) for (c in 0..2) pixels[i * 3 + c] = if (i == 27) 127 else (-128).toByte()
    }

    @Test fun blurSpreadsLightToAdjacentPixels() {
        val frame = image()
        SoftwareEffects.apply(frame, listOf("Halo Blur"), 0.0)
        assertTrue(frame.getPlaneData(0)[(27 - 1) * 3].toInt() > -128)
        assertTrue(frame.getPlaneData(0)[27 * 3].toInt() < 127)
    }

    @Test fun unrelatedEffectsLeaveFrameUnchanged() {
        val frame = image()
        val before = frame.getPlaneData(0).copyOf()
        SoftwareEffects.apply(frame, listOf("Hitam Putih"), 0.0)
        assertTrue(before.contentEquals(frame.getPlaneData(0)))
    }

    @Test fun bloomChangesBrightPixels() {
        val frame = image()
        frame.getPlaneData(0).fill(72.toByte()) // RGB 200
        val before = frame.getPlaneData(0)[27 * 3]
        SoftwareEffects.apply(frame, listOf("Bloom Pulse"), 0.0)
        assertTrue(frame.getPlaneData(0)[27 * 3] > before)
    }
}
