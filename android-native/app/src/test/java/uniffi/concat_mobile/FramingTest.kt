package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.media3.effect.Crop
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FramingTest {
    private fun clip(crop: String = "", mirror: String = "", rotation: Int = 0) = ClipView(
        id = "c", name = "c.mp4", lane = 0u, start = 0.0, duration = 2.0, crop = crop, mirror = mirror, rotationDeg = rotation,
    )

    @Test
    fun cropTextRoundTripsAndOldPresetNamesAreIgnored() {
        val rect = CropRect.of(0.1f, 0.2f, 0.5f, 0.6f)
        assertEquals(rect, CropRect.parse(rect.encode()))
        assertEquals("", CropRect.FULL.encode())
        assertNull(CropRect.parse(""))
        assertNull(CropRect.parse("1:1"))
        val pushed = CropRect.of(0.9f, -1f, 0.5f, 0.01f)
        assertEquals(0.5f, pushed.left, 1e-6f)
        assertEquals(0f, pushed.top, 1e-6f)
        assertEquals(CropRect.MIN_SIDE, pushed.height, 1e-6f)
    }

    @Test
    fun aCenteredShapeKeepsAsMuchAsItCan() {
        val square = CropRect.centered(1f, 16f / 9f)
        assertEquals(9f / 16f, square.width, 1e-5f)
        assertEquals(1f, square.height, 1e-5f)
        assertEquals((1f - 9f / 16f) / 2f, square.left, 1e-5f)
        val wide = CropRect.centered(16f / 9f, 9f / 16f)
        assertEquals(1f, wide.width, 1e-5f)
        assertEquals(81f / 256f, wide.height, 1e-5f)
    }

    @Test
    fun sourceRectangleLandsOnTheShownOneForEveryTurnAndMirror() {
        val shown = CropRect(0.1f, 0.2f, 0.3f, 0.5f)
        for (degrees in listOf(0, 90, 180, 270)) {
            for (mirrorX in listOf(false, true)) {
                for (mirrorY in listOf(false, true)) {
                    val source = Framing.toSource(shown, degrees, mirrorX, mirrorY)
                    // Mirror then turn clockwise, as the renderers do, and look at the corners.
                    val corners = listOf(source.left to source.top, source.left + source.width to source.top + source.height)
                        .map { (x, y) ->
                            val mx = if (mirrorX) 1f - x else x
                            val my = if (mirrorY) 1f - y else y
                            when (degrees) {
                                90 -> 1f - my to mx
                                180 -> 1f - mx to 1f - my
                                270 -> my to 1f - mx
                                else -> mx to my
                            }
                        }
                    val label = "$degrees $mirrorX $mirrorY"
                    assertEquals(label, shown.left, corners.minOf { it.first }, 1e-5f)
                    assertEquals(label, shown.top, corners.minOf { it.second }, 1e-5f)
                    assertEquals(label, shown.left + shown.width, corners.maxOf { it.first }, 1e-5f)
                    assertEquals(label, shown.top + shown.height, corners.maxOf { it.second }, 1e-5f)
                }
            }
        }
    }

    @Test
    fun previewRunsTheSameGeometryAsExport() {
        assertTrue(Framing.geometryEffects(clip()).isEmpty())
        val effects = HardwareExporter.previewEffects(clip("0,0,0.5,1", "Horizontal", 90), emptyList(), 9f / 16f)
        assertTrue(effects[0] is Crop)
        assertTrue(effects[1] is ScaleAndRotateTransformation)
        assertTrue(effects[2] is Presentation)
        assertEquals(3, effects.size)
    }

    @Test
    fun softwareExportCutsTheSamePixels() {
        val picture = Picture.create(4, 2, ColorSpace.RGB)
        val data = picture.getPlaneData(0)
        for (i in 0 until 8) data[i * 3] = i.toByte()
        val cut = TimelineExporter.cropRgb(picture, CropRect(0.5f, 0f, 0.5f, 1f))
        assertEquals(2, cut.width)
        assertEquals(2, cut.height)
        assertEquals(listOf(2, 3, 6, 7), (0 until 4).map { cut.getPlaneData(0)[it * 3].toInt() })
    }

    @Test
    fun overlayBoxTakesTheShapeOfTheCrop() {
        val box = LayerPainter.overlayBox(clip("0,0,0.5,1"), 2f, 100, 100)
        assertEquals(50f, box.halfW, 1e-4f)
        assertEquals(50f, box.halfH, 1e-4f)
    }

    @Test
    fun backgroundTextRoundTripsAndFitsTheWholePicture() {
        assertEquals("#FF8800", CanvasBackground.parse("#FF8800")!!.encode())
        assertEquals(2, CanvasBackground.parse("blur:2")!!.blur)
        assertNull(CanvasBackground.parse(""))
        assertNull(CanvasBackground.parse("#12"))
        assertEquals(1080 to 608, CanvasBackground.fitted(16f / 9f, 1080, 1920))
        assertEquals(1080 to 1920, CanvasBackground.fitted(9f / 16f, 1080, 1920))
    }

    @Test
    fun exportPlacesTheWholePictureOverItsBackground() {
        val project = EditProject(listOf(clip()), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))
        val filled = HardwareExporter.canvasEffects(project, clip(), 1080, 1920)
        assertTrue(filled.single() is Presentation)
        val coloured = HardwareExporter.canvasEffects(project, clip().copy(background = "#FFFFFF"), 1080, 1920)
        assertTrue(coloured.single() is CanvasFillEffect)
    }

    @Test
    fun softwareExportDrawsTheColourAroundTheFittedPicture() {
        val picture = Picture.create(4, 2, ColorSpace.RGB)
        picture.getPlaneData(0).fill(127)
        val out = TimelineExporter.composeOnCanvas(picture, 4, 4, CanvasBackground(0x000000, 0), Pose.IDENTITY, 1f)
        val red = (0 until 16).map { out.getPlaneData(0)[it * 3].toInt() }
        assertEquals(List(4) { -128 } + List(8) { 127 } + List(4) { -128 }, red)
        val half = TimelineExporter.composeOnCanvas(picture, 4, 4, CanvasBackground(0x000000, 0), Pose.IDENTITY, 0.5f)
        assertEquals(0, half.getPlaneData(0)[4 * 3].toInt())
        val blurred = TimelineExporter.composeOnCanvas(picture, 4, 4, CanvasBackground(0, 2), Pose(scale = 0.5f), 1f)
        assertEquals(127, blurred.getPlaneData(0)[0].toInt())
    }

    @Test
    fun previewBackdropPaintsTheChosenColour() {
        val target = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val painter = LayerPainter(object : FrameSource {
            override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap? = null
        })
        painter.drawBackdrop(Canvas(target), 8, 8, clip().copy(background = "#FF0000"), null)
        assertEquals(0xFFFF0000.toInt(), target.getPixel(1, 1))
    }
}
