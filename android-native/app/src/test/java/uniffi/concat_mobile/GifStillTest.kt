package uniffi.concat_mobile

import android.graphics.BitmapFactory
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GifStillTest {
    private val context = RuntimeEnvironment.getApplication()

    /** One red pixel. */
    private val gif = intArrayOf(
        0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00, 0x80, 0x00, 0x00, 0xFF, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02, 0x02, 0x44,
        0x01, 0x00, 0x3B,
    ).map { it.toByte() }.toByteArray()

    @Test
    fun aGifReachesTheEncoderAsAPngOfItsFirstFrame() {
        val source = File(context.cacheDir, "one.GIF").apply { writeBytes(gif) }
        val still = HardwareExporter.pictureForEncoder(context, source.absolutePath)!!
        assertEquals("png", still.extension)
        assertEquals(android.graphics.Color.RED, BitmapFactory.decodeFile(still.absolutePath).getPixel(0, 0))
    }

    @Test
    fun otherPicturesAreHandedOverAsTheyAre() {
        assertNull(HardwareExporter.pictureForEncoder(context, "/nowhere/photo.jpg"))
    }
}
