package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorToolsTest {
    private fun graded(curves: String, hsl: String, r: Float, g: Float, b: Float): FloatArray {
        val rgb = floatArrayOf(r, g, b)
        PackArt.apply(checkNotNull(ColorTools.table(curves, hsl)), 1f, rgb)
        return rgb
    }

    @Test fun untouchedSettingsMakeNoTable() {
        assertNull(ColorTools.table("", ""))
        assertEquals("", ColorTools.withCurve("", "m", ColorTools.straight()))
        assertEquals("", ColorTools.withBand("", 0, 0f, 0f, 0f))
        assertEquals("", ColorTools.withWheel("", "ws", 0f, 0f))
    }

    @Test fun aRaisedCurveLiftsItsChannelOnly() {
        val curves = ColorTools.withCurve("", "r", floatArrayOf(0f, 0.4f, 0.7f, 0.9f, 1f))
        val out = graded(curves, "", 0.5f, 0.5f, 0.5f)
        assertEquals(0.7f, out[0], 0.01f)
        assertEquals(0.5f, out[1], 0.01f)
        assertEquals(0.5f, out[2], 0.01f)
    }

    @Test fun aHueBandLeavesOtherHuesAndGreysAlone() {
        val drainRed = ColorTools.withBand("", 0, 0f, -1f, 0f)
        val red = graded("", drainRed, 1f, 0f, 0f)
        assertEquals(red[0], red[1], 0.02f)
        val blue = graded("", drainRed, 0f, 0f, 1f)
        assertEquals(1f, blue[2], 0.02f)
        assertEquals(0f, blue[0], 0.02f)
        val grey = graded("", drainRed, 0.5f, 0.5f, 0.5f)
        assertEquals(0.5f, grey[0], 0.01f)
    }

    @Test fun theShadowWheelTintsDarkPicturesMoreThanBrightOnes() {
        val towardRed = ColorTools.withWheel("", "ws", 1f, 0f)
        val dark = graded(towardRed, "", 0.125f, 0.125f, 0.125f)
        val bright = graded(towardRed, "", 0.875f, 0.875f, 0.875f)
        assertTrue(dark[0] - dark[2] > (bright[0] - bright[2]) * 4)
    }

    @Test fun matchingMovesTonesTowardTheReference() {
        fun flat(level: Int) = IntArray(100) { val v = level - 20 + it % 40; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val curves = ColorTools.matchCurves(flat(64), flat(192))
        val out = graded(curves, "", 0.25f, 0.25f, 0.25f)
        assertEquals(0.75f, out[0], 0.05f)
        assertEquals("", ColorTools.matchCurves(flat(128), flat(128)))
    }
}
