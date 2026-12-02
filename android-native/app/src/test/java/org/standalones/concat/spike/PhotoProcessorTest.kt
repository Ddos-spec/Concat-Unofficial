package org.standalones.concat.spike

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PhotoProcessorTest {
    @Test
    fun longUnbrokenPhotoTextWrapsWithoutLosingCharacters() {
        val paint = Paint().apply { textSize = 32f }
        val text = "ABCDEFGHIJKLMNOPQRSTUVWX"
        val width = paint.measureText("ABCD")
        val lines = PhotoProcessor.wrapLine(text, paint, width)
        assertTrue(lines.size > 1)
        assertEquals(text, lines.joinToString(""))
        assertTrue(lines.all { paint.measureText(it) <= width })
        assertEquals(listOf(""), PhotoProcessor.wrapLine("", paint, width))
    }
    private fun sampleBitmap(w: Int = 200, h: Int = 100): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint()
        p.color = Color.rgb(220, 60, 40)
        canvas.drawRect(0f, 0f, w / 2f, h.toFloat(), p)
        p.color = Color.rgb(120, 120, 120)
        canvas.drawRect(w / 2f, 0f, w.toFloat(), h.toFloat(), p)
        return bmp
    }

    @Test
    fun bwAndWarmFiltersModifyPixelsGenuinely() {
        val src = sampleBitmap()
        val bw = PhotoProcessor.render(src, PhotoEditState(filter = PhotoFilter.BW))
        val bwPx = bw.getPixel(40, 50)
        assertTrue(abs(Color.red(bwPx) - Color.green(bwPx)) <= 2)
        assertTrue(abs(Color.green(bwPx) - Color.blue(bwPx)) <= 2)

        val warm = PhotoProcessor.render(src, PhotoEditState(filter = PhotoFilter.HANGAT))
        val warmGray = warm.getPixel(150, 50)
        assertTrue("Warm red=${Color.red(warmGray)} blue=${Color.blue(warmGray)}", Color.red(warmGray) > Color.blue(warmGray) + 12)
    }

    @Test
    fun brightnessChangesPixelLuminance() {
        val src = sampleBitmap()
        val origGray = Color.red(src.getPixel(150, 50))
        val bright = PhotoProcessor.render(src, PhotoEditState(brightness = 60f))
        val nextGray = Color.red(bright.getPixel(150, 50))
        assertTrue("orig=$origGray next=$nextGray", nextGray > origGray + 40)
    }

    @Test
    fun rotateAndAspectCropTransformDimensions() {
        val src = sampleBitmap(200, 100)
        val rotated = PhotoProcessor.render(src, PhotoEditState(rotationDeg = 90))
        assertEquals(100, rotated.width)
        assertEquals(200, rotated.height)

        val square = PhotoProcessor.render(src, PhotoEditState(aspect = PhotoAspect.SQUARE_1_1))
        assertEquals(100, square.width)
        assertEquals(100, square.height)

        val wide = PhotoProcessor.render(src, PhotoEditState(aspect = PhotoAspect.LANDSCAPE_16_9))
        assertEquals(16f / 9f, wide.width.toFloat() / wide.height.toFloat(), 0.05f)
    }

    @Test
    fun textOverlayDrawsInkAndWriteJpegProducesDecodableFile() {
        val src = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        Canvas(src).drawColor(Color.rgb(20, 30, 40))

        val withText = PhotoProcessor.render(
            src,
            PhotoEditState(
                texts = listOf(PhotoTextOverlay(id = "t1", text = "CONCAT QC", colorArgb = Color.YELLOW, sizeSp = 32f, yFraction = 0.5f)),
            ),
        )
        var foundBrightInk = false
        for (y in 80 until 160) {
            for (x in 40 until 280) {
                val px = withText.getPixel(x, y)
                if (Color.red(px) > 200 && Color.green(px) > 200 && Color.blue(px) < 80) {
                    foundBrightInk = true
                    break
                }
            }
            if (foundBrightInk) break
        }
        assertTrue("Expected yellow text ink pixels on rendered photo", foundBrightInk)

        val dest = File.createTempFile("qc_photo_", ".jpg").apply { deleteOnExit() }
        PhotoProcessor.writeJpeg(withText, dest)
        assertTrue(dest.length() > 500L)
        val decoded = PhotoProcessor.decodeBitmap(dest, maxDim = 640)
        assertEquals(320, decoded.width)
        assertEquals(240, decoded.height)
    }
}
