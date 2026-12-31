package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransitionShapeTest {
    private val shaped = TransitionStyle.entries.filter { it.shaped }
    private val width = 64
    // Five rows to a bar: at 36 the pixel centres sat on the bar edges, where either answer is right.
    private val height = 40
    private val aspect = width.toFloat() / height

    private fun revealed(style: TransitionStyle, mix: Float): Int =
        (0 until width * height).count {
            style.reveals((it % width + 0.5f) / width, (it / width + 0.5f) / height, mix, aspect)
        }

    @Test
    fun everyShapeStartsEmptyOnlyGrowsAndEndsFull() {
        for (style in shaped) {
            var last = 0
            for (step in 0..10) {
                val now = revealed(style, step / 10f)
                assertTrue("${style.key} shrank at $step", now >= last)
                last = now
            }
            assertEquals(style.key, 0, revealed(style, 0f))
            assertEquals(style.key, width * height, revealed(style, 1f))
        }
    }

    @Test
    fun theDrawnShapeMatchesTheSoftwareExporter() {
        for (style in shaped) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.clipPath(transitionShape(style, 0.4f, width.toFloat(), height.toFloat()))
            canvas.drawColor(Color.WHITE)
            var different = 0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    // The clip is smoothed at its edge, so half covered counts as inside.
                    val painted = Color.alpha(bitmap.getPixel(x, y)) >= 128
                    val expected = style.reveals((x + 0.5f) / width, (y + 0.5f) / height, 0.4f, aspect)
                    if (painted != expected) different++
                }
            }
            // Pixels on an edge may round either way.
            assertTrue("${style.key} differs in $different pixels", different < width * height / 12)
        }
    }

    @Test
    fun everyShapeTakesInAnUprightPictureToo() {
        for (style in shaped) {
            val hidden = (0 until height * width).count {
                !style.reveals((it % height + 0.5f) / height, (it / height + 0.5f) / width, 1f, 1f / aspect)
            }
            assertEquals(style.key, 0, hidden)
        }
    }

    @Test
    fun everyTransitionKeyIsItsOwn() {
        val keys = TransitionStyle.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        for (style in TransitionStyle.entries) assertEquals(style, TransitionStyle.fromKey(style.key))
    }
}
