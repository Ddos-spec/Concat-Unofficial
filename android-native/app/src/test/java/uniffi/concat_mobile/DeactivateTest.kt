package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DeactivateTest {
    private val on = ClipView("a", "a", 0u, 0.0, 2.0, "a.mp4")
    private val off = ClipView("b", "b", 0u, 2.0, 2.0, "b.mp4", off = true, motionOpacity = listOf(0.0 to 1.0))

    private fun project(vararg clips: ClipView) =
        EditProject(clips.toList(), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0))

    @Test fun deactivatedClipIsBlackAndSilentButKeepsItsPlace() {
        val rendered = EditOps.rendered(project(on, off))
        assertEquals(2, rendered.clips.size)
        val hidden = rendered.clips[1]
        assertEquals(2.0, hidden.start, 1e-9)
        assertEquals(2.0, hidden.duration, 1e-9)
        assertEquals(0.0, EditOps.pictureWeight(hidden, 0.5), 1e-9)
        assertEquals(0.0, EditOps.peakVolume(hidden), 1e-9)
        assertSame(on, EditOps.shown(on))
    }

    @Test fun projectWithoutDeactivatedClipsIsLeftAlone() {
        val project = project(on)
        assertSame(project, EditOps.rendered(project))
    }
}
