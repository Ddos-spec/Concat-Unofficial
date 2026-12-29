package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineOpsTest {
    private fun clip(id: String, start: Double, duration: Double, path: String = "$id.mp4", lane: UInt = 0u) =
        ClipView(id, id, lane, start, duration, path, sourceDuration = 10.0)

    private fun project(vararg clips: ClipView) =
        EditProject(clips.toList(), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0))

    @Test fun reorderRepacksTheMainTrackAndLeavesOverlaysAlone() {
        val before = project(clip("a", 0.0, 2.0), clip("b", 2.0, 3.0), clip("o", 1.0, 1.0, lane = 1u))
        val after = TimelineOps.reorder(before, "b", 0)
        assertEquals(listOf("b", "a"), TimelineOps.mainClips(after.clips).map { it.id })
        assertEquals(3.0, after.clips.first { it.id == "a" }.start, 1e-9)
        assertEquals(1.0, after.clips.first { it.id == "o" }.start, 1e-9)
    }

    @Test fun dragReorderLandsAfterEveryClipItsCentrePassed() {
        val before = project(clip("a", 0.0, 2.0), clip("b", 2.0, 2.0), clip("c", 4.0, 2.0))
        val order = { p: EditProject -> TimelineOps.mainClips(p.clips).map { it.id } }
        assertEquals(listOf("b", "c", "a"), order(TimelineOps.dragReorder(before, "a", 4.5)))
        assertEquals(listOf("a", "b", "c"), order(TimelineOps.dragReorder(before, "a", 1.0)))
    }

    @Test fun trimEdgeStaysInsideTheSourceAndRepacks() {
        val before = project(clip("a", 0.0, 4.0), clip("b", 4.0, 2.0))
        val shorter = TimelineOps.trimEdge(before, "a", leftEdge = true, deltaSec = 1.0)
        assertEquals(1.0, shorter.clips[0].sourceOffset, 1e-9)
        assertEquals(3.0, shorter.clips[0].duration, 1e-9)
        assertEquals(3.0, shorter.clips[1].start, 1e-9)
        val longest = TimelineOps.trimEdge(before, "a", leftEdge = false, deltaSec = 100.0)
        assertEquals(10.0, longest.clips[0].duration, 1e-9)
    }

    @Test fun reversedClipLeftEdgeRemovesTheSourceTail() {
        val before = project(clip("a", 0.0, 4.0).copy(reversed = true))
        val after = TimelineOps.trimEdge(before, "a", leftEdge = true, deltaSec = 1.0).clips[0]
        assertEquals(0.0, after.sourceOffset, 1e-9)
        assertEquals(3.0, after.duration, 1e-9)
    }

    @Test fun photosStretchPastAnySource() {
        val before = project(ClipView("p", "p", 0u, 0.0, 3.0, "p.jpg"))
        assertEquals(20.0, TimelineOps.trimEdge(before, "p", false, 17.0).clips[0].duration, 1e-9)
    }

    @Test fun overlayRoundTripKeepsTheMainTrackContiguous() {
        val before = project(clip("a", 0.0, 2.0), clip("b", 2.0, 2.0))
        val lifted = TimelineOps.setOverlay(before, "b", overlay = true, atSec = 0.5)
        assertEquals(2.0, TimelineOps.duration(lifted.clips), 1e-9)
        assertEquals(0.5, lifted.clips.first { it.id == "b" }.start, 1e-9)
        val back = TimelineOps.setOverlay(lifted, "b", overlay = false, atSec = 0.0)
        assertEquals(4.0, TimelineOps.duration(back.clips), 1e-9)
        assertTrue(back.clips.all { it.lane == 0u })
    }

    @Test fun replaceShortensToTheNewSource() {
        val after = TimelineOps.replace(project(clip("a", 0.0, 4.0)), "a", "new.mp4", "new", 2.5).clips[0]
        assertEquals(2.5, after.duration, 1e-9)
        assertEquals("new.mp4", after.sourcePath)
    }

    @Test fun snappingAndZoomAreBounded() {
        assertEquals(2.0, TimelineMath.snapTarget(2.05, listOf(0.0, 2.0, 4.0), 0.1)!!, 1e-9)
        assertNull(TimelineMath.snapTarget(3.0, listOf(0.0, 2.0), 0.1))
        assertEquals(TimelineMath.MAX_ZOOM, TimelineMath.zoom(200f, 10f), 1e-3f)
        assertEquals(TimelineMath.MIN_ZOOM, TimelineMath.zoom(10f, 0.01f), 1e-3f)
        assertEquals(2, TimelineMath.reorderIndex(0, 120f, 60f, 3))
        assertEquals(1, TimelineMath.rulerStep(48f))
    }

    @Test fun inAnimationEndsAtRestAndTransitionIsCentredOnTheCut() {
        val a = clip("a", 0.0, 3.0).copy(animIn = "zoom_in", animInSec = 1.0)
        assertTrue(ClipMotion.sample(a, 0.0).alpha < 0.01f)
        assertTrue(ClipMotion.sample(a, 1.5).isIdentity)
        val cut = TimelineOps.setTransition(
            project(clip("a", 0.0, 3.0), clip("b", 3.0, 3.0)), "a", "b", TransitionStyle.SLIDE_LEFT, 1.0,
        )
        val active = ClipMotion.activeTransition(cut, 3.0)!!
        assertEquals(0.5f, active.mix, 1e-4f)
        assertEquals(-0.5f, ClipMotion.transitionPose(active, "a").tx, 1e-4f)
        assertEquals(0.5f, ClipMotion.transitionPose(active, "b").tx, 1e-4f)
        assertNull(ClipMotion.activeTransition(cut, 1.0))
    }

    @Test fun gradeIsIdentityUntilAskedAndVignetteDarkensCorners() {
        val plain = clip("a", 0.0, 1.0)
        assertTrue(ColorGrade.params(plain).isIdentity)
        assertTrue(ColorGrade.params(plain.copy(filterName = "Hangat", filterIntensity = 0f)).isIdentity)
        val params = ColorGrade.params(plain.copy(vignette = 1f))
        val centre = floatArrayOf(0.5f, 0.5f, 0.5f)
        val corner = floatArrayOf(0.5f, 0.5f, 0.5f)
        ColorGrade.pixel(centre, params, 0.5f, 0.5f)
        ColorGrade.pixel(corner, params, 0.01f, 0.01f)
        assertEquals(0.5f, centre[0], 1e-4f)
        assertTrue(corner[0] < 0.4f)
    }

    @Test fun effectTagsCarryStrength() {
        assertEquals("Halo Blur", EffectStrength.tag("Halo Blur", 100))
        assertEquals(0.4f, EffectStrength.of(EffectStrength.tag("Halo Blur", 40)), 1e-4f)
        assertEquals("Halo Blur", EffectStrength.name("Halo Blur:40"))
    }
}
