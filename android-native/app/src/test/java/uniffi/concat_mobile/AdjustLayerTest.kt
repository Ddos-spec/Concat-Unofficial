package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjustLayerTest {
    private val layer = AdjustLayer(brightness = 20f, saturation = -100f, temperature = 0.5f, filter = "Retro")
    private val item = TextOverlayItem("adj", AdjustLayer.LABEL, layer.encode(), 1.0, 2.0)
    private val clip = ClipView("a", "a", 0u, 0.0, 5.0, "a.mp4", brightness = 90f)
    private val project = EditProject(listOf(clip), listOf(item), emptyList(), VideoInfo(100u, 100u, 30.0))

    @Test fun theValuesSurviveTheTextItem() {
        assertEquals(layer, AdjustLayer.decode(item.stylePreset))
        assertTrue(item.isAdjust)
    }

    @Test fun onlyTheStretchUnderTheLayerIsGraded() {
        assertEquals(90f, AdjustLayer.applied(project, clip, 0.5).brightness, 0f)
        val under = AdjustLayer.applied(project, clip, 2.0)
        assertEquals(100f, under.brightness, 0f)
        assertEquals(-100f, under.saturation, 0f)
        assertEquals("Retro", under.filterName)
        assertEquals(90f, AdjustLayer.applied(project, clip, 3.0).brightness, 0f)
    }

    @Test fun exportingGoesThePixelRoad() {
        val file = java.io.File.createTempFile("adjust", ".mp4").apply { deleteOnExit() }
        val whole = project.copy(clips = listOf(clip.copy(sourcePath = file.absolutePath)))
        assertTrue(HardwareExporter.supports(whole.copy(texts = emptyList())))
        assertFalse(HardwareExporter.supports(whole))
    }
}
