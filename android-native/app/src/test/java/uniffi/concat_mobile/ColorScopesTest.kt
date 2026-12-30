package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorScopesTest {
    private val red = 0xFFFF0000.toInt()
    private val black = 0xFF000000.toInt()

    @Test fun levelsCountEveryPixelOfEachChannel() {
        val counts = ColorScopes.levels(intArrayOf(red, red, black, black))
        assertEquals(2, counts[255])
        assertEquals(2, counts[0])
        assertEquals(4, counts[256])
        assertEquals(4, counts[512])
    }

    @Test fun neutralSitsInTheMiddleOfTheVectorscopeAndRedLeansUp() {
        val middle = ColorScopes.vectorPoint(128, 128, 128)
        assertEquals(ColorScopes.VECTOR_SIZE / 2, middle.first)
        assertEquals(ColorScopes.VECTOR_SIZE / 2, middle.second)
        val (x, y) = ColorScopes.vectorPoint(255, 0, 0)
        assertTrue(y < middle.second && x < middle.first)
    }

    @Test fun theWaveformFollowsTheColumnsOfThePicture() {
        // Black on the left, white on the right.
        val white = 0xFFFFFFFF.toInt()
        val reading = ColorScopes.read(IntArray(64) { if (it % 8 < 4) black else white }, 8)
        fun lit(x: Int, y: Int) = reading.waveform[y * ColorScopes.WAVE_WIDTH + x] != black
        assertTrue(lit(0, ColorScopes.HEIGHT - 1))
        assertTrue(lit(ColorScopes.WAVE_WIDTH * 4 / 8, 0))
        assertTrue(!lit(0, 0))
        assertEquals(ColorScopes.HISTOGRAM_WIDTH * ColorScopes.HEIGHT, reading.histogram.size)
        assertEquals(ColorScopes.VECTOR_SIZE * ColorScopes.VECTOR_SIZE, reading.vector.size)
    }
}
