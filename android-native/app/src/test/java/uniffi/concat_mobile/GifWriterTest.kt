package uniffi.concat_mobile

import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GifWriterTest {
    /** Noise in palette colours fills the code table several times over, so every width is used. */
    @Test fun aDecoderReadsBackTheColoursWritten() {
        val random = Random(7)
        val width = 160
        val height = 120
        val pixels = IntArray(width * height) {
            var index = random.nextInt(216)
            if (index % 43 == 0) index = 1 // Leave the cube's greys out.
            GifWriter.paletteColor(index) or (0xFF shl 24)
        }
        val bytes = ByteArrayOutputStream()
        GifWriter(bytes, width, height, 10).use {
            it.frame(pixels)
            it.frame(pixels)
        }
        val data = bytes.toByteArray()
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size)
        assertNotNull(decoded)
        assertEquals(width, decoded.width)
        for (y in 0 until height) for (x in 0 until width) {
            assertEquals("$x,$y", pixels[y * width + x], decoded.getPixel(x, y))
        }
    }

    @Test fun greysUseTheirOwnRamp() {
        assertEquals(216, GifWriter.indexOf(0x000000, 0, 0))
        assertEquals(255, GifWriter.indexOf(0xFFFFFF, 1, 1))
        // Red at full, green and blue off: the first colour of the last red slice.
        assertEquals(180, GifWriter.indexOf(0xFF0000, 0, 0))
    }
}
