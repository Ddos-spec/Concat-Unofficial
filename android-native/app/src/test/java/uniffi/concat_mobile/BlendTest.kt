package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BlendTest {
    private val grey = Color.rgb(128, 128, 128)

    /** A frame that is grey on the left half and see-through on the right. */
    private val frames = object : FrameSource {
        override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap =
            Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).also { bitmap ->
                for (y in 0 until 100) for (x in 0 until 50) bitmap.setPixel(x, y, grey)
            }
    }

    private fun drawn(blend: String): Bitmap {
        val main = ClipView("main", "main", 0u, 0.0, 2.0, "main.png")
        val layer = ClipView("layer", "layer", 1u, 0.0, 2.0, "layer.png", blend = blend)
        val project = EditProject(listOf(main, layer), emptyList(), emptyList(), VideoInfo(100u, 100u, 30.0))
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(200, 100, 50))
        LayerPainter(frames).draw(canvas, 100, 100, project, 1.0)
        return out
    }

    @Test fun multiplyDarkensUnderThePictureAndLeavesTheRest() {
        val out = drawn("multiply")
        assertEquals(100.0, Color.red(out.getPixel(25, 50)).toDouble(), 3.0)
        assertEquals(200.0, Color.red(out.getPixel(75, 50)).toDouble(), 3.0)
    }

    @Test fun screenLightens() {
        val out = drawn("screen")
        // 255 - (255 - 200) * (255 - 128) / 255
        assertEquals(228.0, Color.red(out.getPixel(25, 50)).toDouble(), 3.0)
    }

    @Test fun onlyOverlaysMix() {
        assertFalse(Blend.of(ClipView("m", "m", 0u, 0.0, 1.0, "m.mp4", blend = "screen")) != null)
    }
}
