package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PersonCutoutTest {
    private val real = PersonCutout.segment

    /** A model that sees a person in the left half of anything. */
    @Before fun fakeModel() {
        PersonCutout.segment = { PersonMask(4, 1, floatArrayOf(1f, 1f, 0f, 0f)) }
    }

    @After fun realModel() {
        PersonCutout.segment = real
    }

    private val red = object : FrameSource {
        override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap =
            Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.RED) }
    }

    @Test fun anOverlayShowsOnlyItsPerson() {
        val main = ClipView("main", "main", 0u, 0.0, 2.0, "main.png")
        val layer = ClipView("layer", "layer", 1u, 0.0, 2.0, "layer.png", cutout = PersonCutout.KEY)
        val project = EditProject(listOf(main, layer), emptyList(), emptyList(), VideoInfo(100u, 100u, 30.0))
        val out = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        LayerPainter(red).draw(Canvas(out), 100, 100, project, 1.0)
        assertEquals(Color.RED, out.getPixel(10, 50))
        assertEquals(Color.TRANSPARENT, out.getPixel(90, 50))
    }

    @Test fun aCutMainClipTakesTheSoftwarePath() {
        val main = ClipView("main", "main", 0u, 0.0, 2.0, "main.png", cutout = PersonCutout.KEY)
        assertFalse(HardwareExporter.supports(EditProject(listOf(main), emptyList(), emptyList(), VideoInfo(100u, 100u, 30.0))))
    }
}
