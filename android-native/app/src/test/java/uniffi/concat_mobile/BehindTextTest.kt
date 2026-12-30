package uniffi.concat_mobile

import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BehindTextTest {
    private val real = PersonCutout.segment

    @Before fun fakeModel() {
        PersonCutout.segment = { PersonMask(4, 1, floatArrayOf(1f, 1f, 0f, 0f)) }
    }

    @After fun realModel() {
        PersonCutout.segment = real
    }

    private val title = TextOverlayItem("t", "MMMMMMMM", "Bold", 0.0, 2.0, y = 0.5, scale = 3.0, behind = true)
    private val project = EditProject(emptyList(), listOf(title), emptyList(), VideoInfo(400u, 400u, 30.0))

    @Test fun theExportedTitleIsHiddenWhereThePersonStands() {
        val frame = Picture.create(400, 400, ColorSpace.RGB)
        val data = frame.getPlaneData(0)
        data.fill(-128)
        val frames = object : FrameSource {
            override fun frame(path: String, sourceSec: Double, maxSide: Int): android.graphics.Bitmap? = null
        }
        LayerCompositor(LayerPainter(frames)).apply(frame, project, 1.0)
        fun litColumns(range: IntRange) = range.count { x -> (0 until 400).any { data[(it * 400 + x) * 3] > 0 } }
        assertEquals(0, litColumns(0 until 150))
        assertTrue(litColumns(250 until 400) > 0)
        assertFalse(HardwareExporter.supports(project))
    }
}
