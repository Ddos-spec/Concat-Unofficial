package uniffi.concat_mobile

import android.graphics.Color
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
@UnstableApi
class StickerRenderTest {
    private val placement = StickerPlacement(StickerAsset.STAR, 0.75f, 0.25f, 0.4f)
    private val item = TextOverlayItem("sticker", "Bintang", placement.encode(), 1.0, 2.0)

    @Test
    fun placementRoundTripsAndSoftwarePaintsOnlyDuringActiveInterval() {
        assertEquals(placement, item.stickerPlacement)
        val frame = Picture.create(120, 80, ColorSpace.RGB)
        val pixels = frame.getPlaneData(0)
        val compositor = LayerCompositor(LayerPainter(FrameCache()))
        val project = EditProject(emptyList(), listOf(item), emptyList(), VideoInfo(120u, 80u, 30.0))
        compositor.apply(frame, project, 0.5)
        assertTrue(pixels.all { it == 0.toByte() })
        compositor.apply(frame, project, 1.5)
        assertNotEquals(0, pixels[(20 * 120 + 90) * 3].toInt())
        assertEquals(0, pixels[(40 * 120 + 60) * 3].toInt())
    }

    @Test
    fun hardwareOverlayRasterMatchesPlacementAndRemovesStickerAfterItsEnd() {
        val project = EditProject(emptyList(), listOf(item), emptyList(), VideoInfo(120u, 80u, 30.0))
        val overlay = LayerBitmapOverlay(project, LayerPainter(FrameCache()))
        overlay.configure(Size(120, 80))
        val visible = overlay.getBitmap(1_500_000)
        assertEquals(StickerAsset.STAR.fill, visible.getPixel(90, 20))
        assertEquals(Color.TRANSPARENT, visible.getPixel(60, 40))
        val after = overlay.getBitmap(3_100_000)
        assertEquals(Color.TRANSPARENT, after.getPixel(90, 20))
        overlay.release()
    }
}
