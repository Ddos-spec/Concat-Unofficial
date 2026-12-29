package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayAndEffectOpsTest {
    private fun clip(id: String, start: Double, duration: Double, lane: UInt = 0u) = ClipView(
        id = id, name = id, lane = lane, start = start, duration = duration, sourcePath = "/$id.mp4",
        sourceOffset = 0.0, sourceDuration = duration, speedPreset = "Normal",
    )

    private val main = EditProject(listOf(clip("a", 0.0, 4.0), clip("b", 4.0, 4.0)), emptyList(), emptyList(),
        VideoInfo(1080u, 1920u, 30.0))

    @Test
    fun overlayGoesOnItsOwnLaneAndStaysInsideTheMainTrack() {
        val added = TimelineOps.addOverlay(main, clip("o", 0.0, 10.0, 1u), 6.0)
        val layer = added.clips.first { it.id == "o" }
        assertEquals(1u, layer.lane)
        assertEquals(6.0, layer.start, 1e-9)
        assertEquals(2.0, layer.duration, 1e-9)
        assertEquals(0.5, layer.zoom, 1e-9)
        assertEquals(listOf(0.0, 4.0), TimelineOps.mainClips(added.clips).map { it.start })
    }

    @Test
    fun splittingAnOverlayKeepsBothPiecesAtTheirTime() {
        val added = TimelineOps.addOverlay(main, clip("o", 0.0, 4.0, 1u), 2.0)
        val split = EditOps.split(added, "o", 3.0)
        val pieces = TimelineOps.overlayClips(split.clips).sortedBy { it.start }
        assertEquals(listOf(2.0, 3.0), pieces.map { it.start })
    }

    @Test
    fun effectIntensityReplacesTheTagAndToggleRemovesIt() {
        var project = TimelineOps.toggleEffect(main, "Neon Glow")
        project = TimelineOps.setEffectIntensity(project, "Neon Glow", 40)
        assertEquals(listOf("Neon Glow:40"), project.effects)
        assertEquals(40, TimelineOps.effectPercent(project.effects, "Neon Glow"))
        assertTrue(TimelineOps.toggleEffect(project, "Neon Glow").effects.isEmpty())
    }

    @Test
    fun skinSmoothFromTheRetouchSliderIsTheSameEffect() {
        val project = main.copy(effects = listOf("SkinSmooth:60"))
        assertEquals(60, TimelineOps.effectPercent(project.effects, "Skin Smooth"))
        assertNull(TimelineOps.effectPercent(TimelineOps.toggleEffect(project, "Skin Smooth").effects, "Skin Smooth"))
    }
}
