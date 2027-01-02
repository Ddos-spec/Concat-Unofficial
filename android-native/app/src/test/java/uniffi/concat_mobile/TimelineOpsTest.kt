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

    @Test fun audioSplitsInTwoAndKeepsItsFadesOutside() {
        val song = AudioItem("s", "s.m4a", 1.0, 6.0, 0.5, 1.0, 0.4, 0.6, playbackRate = 2.0)
        val before = project(clip("a", 0.0, 8.0)).copy(audios = listOf(song))
        val (head, tail) = TimelineOps.splitAudio(before, "s", 3.0).audios
        assertEquals(2.0, head.duration, 1e-9)
        assertEquals(0.0, head.fadeOut, 1e-9)
        assertEquals(3.0, tail.start, 1e-9)
        assertEquals(4.0, tail.duration, 1e-9)
        assertEquals(4.5, tail.sourceOffset, 1e-9)
        assertEquals(0.0, tail.fadeIn, 1e-9)
        assertTrue(head.id != tail.id)
    }

    @Test fun deletingOneSideOfThePlayheadKeepsTheOther() {
        val before = project(clip("a", 0.0, 4.0), clip("b", 4.0, 2.0))
        val keptRight = TimelineOps.mainClips(TimelineOps.deleteSide(before, "a", 1.0, left = true).clips)
        assertEquals(listOf(3.0, 2.0), keptRight.map { it.duration })
        assertEquals(1.0, keptRight[0].sourceOffset, 1e-9)
        val keptLeft = TimelineOps.mainClips(TimelineOps.deleteSide(before, "a", 1.0, left = false).clips)
        assertEquals(listOf(1.0, 2.0), keptLeft.map { it.duration })
        assertEquals(0.0, keptLeft[0].sourceOffset, 1e-9)
    }

    @Test fun oneClipsColourReachesEveryClip() {
        val graded = clip("a", 0.0, 2.0).copy(filterName = "Mono", exposure = 0.3f, filterIntensity = 0.5f)
        val after = TimelineOps.applyGradeToAll(project(graded, clip("b", 2.0, 2.0)), "a")
        assertEquals("Mono", after.clips[1].filterName)
        assertEquals(0.3f, after.clips[1].exposure, 1e-6f)
        assertEquals(0.5f, after.clips[1].filterIntensity, 1e-6f)
    }

    @Test fun oneTransitionReachesEveryCut() {
        val before = project(clip("a", 0.0, 2.0), clip("b", 2.0, 2.0), clip("c", 4.0, 2.0))
        val after = TimelineOps.setTransitionEverywhere(before, TransitionStyle.WIPE, 0.5)
        assertEquals(listOf("wipe", "wipe"), after.transitions.map { it.type })
    }

    @Test fun oneTitlesLookReachesEveryTitleButNotItsWords() {
        val first = TextOverlayItem("t1", "satu", "Bold", 0.0, 1.0, font = "serif", animation = "POP", y = 0.2)
        val second = TextOverlayItem("t2", "dua", "Bold", 1.0, 1.0)
        val before = project(clip("a", 0.0, 4.0)).copy(texts = listOf(first, second))
        val after = TimelineOps.applyTextStyleToAll(before, "t1").texts[1]
        assertEquals("dua", after.text)
        assertEquals(1.0, after.startSec, 1e-9)
        assertEquals("serif", after.font)
        assertEquals("POP", after.animation)
        assertEquals(0.2, after.y, 1e-9)
    }

    @Test fun photosStretchPastAnySource() {
        val before = project(ClipView("p", "p", 0u, 0.0, 3.0, "p.jpg"))
        assertEquals(20.0, TimelineOps.trimEdge(before, "p", false, 17.0).clips[0].duration, 1e-9)
    }

    @Test fun theLastClipMadeAnOverlayEndsWithTheMainTrack() {
        val before = project(clip("a", 0.0, 5.0), clip("b", 5.0, 2.0))
        val lifted = TimelineOps.setOverlay(before, "b", overlay = true, atSec = 5.0)
        val overlay = lifted.clips.first { it.id == "b" }
        assertEquals(3.0, overlay.start, 1e-9)
        assertEquals(2.0, overlay.duration, 1e-9)
    }

    @Test fun anOverlayLongerThanTheMainTrackIsTrimmedToIt() {
        val before = project(clip("a", 0.0, 2.0), clip("b", 2.0, 6.0))
        val lifted = TimelineOps.setOverlay(before, "b", overlay = true, atSec = 2.0)
        val overlay = lifted.clips.first { it.id == "b" }
        assertEquals(0.0, overlay.start, 1e-9)
        assertEquals(2.0, overlay.duration, 1e-9)
        assertEquals(2, lifted.clips.size)
    }

    @Test fun overlayRoundTripKeepsTheMainTrackContiguous() {
        val before = project(clip("a", 0.0, 3.0), clip("b", 3.0, 2.0))
        val lifted = TimelineOps.setOverlay(before, "b", overlay = true, atSec = 0.5)
        assertEquals(3.0, TimelineOps.duration(lifted.clips), 1e-9)
        assertEquals(0.5, lifted.clips.first { it.id == "b" }.start, 1e-9)
        val back = TimelineOps.setOverlay(lifted, "b", overlay = false, atSec = 0.0)
        assertEquals(5.0, TimelineOps.duration(back.clips), 1e-9)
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
