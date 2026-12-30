package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClipEditingTest {
    private val a = ClipView("a", "a.mp4", 0u, 0.0, 6.0, "a.mp4")
    private val b = ClipView("b", "b.mp4", 0u, 6.0, 2.0, "b.mp4")
    private val project = EditProject(listOf(a, b), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

    @Test
    fun aFreezeFrameIsInsertedWhereThePlayheadIs() {
        val frozen = TimelineOps.insertFreeze(project, "a", 2.0)
        assertEquals(listOf(2.0, 3.0, 4.0, 2.0), frozen.clips.map { it.duration })
        assertEquals(listOf(0.0, 2.0, 5.0, 9.0), frozen.clips.map { it.start })
        val still = frozen.clips[1]
        assertTrue(still.frozen)
        assertEquals(2.0, EditOps.sampleSourceTime(still, 1.5), 1e-9)
        assertEquals(0.0, still.volume, 0.0)
        // At the very start nothing has to be cut.
        val first = TimelineOps.insertFreeze(project, "a", 0.0)
        assertEquals(listOf("a_beku", "a", "b"), first.clips.map { it.id })
    }

    @Test(expected = IllegalArgumentException::class)
    fun aPhotoCannotBeFrozen() {
        TimelineOps.insertFreeze(project.copy(clips = listOf(a.copy(sourcePath = "a.jpg"))), "a", 1.0)
    }

    @Test
    fun aCopiedClipLandsAfterTheOneUnderThePlayhead() {
        val once = TimelineOps.pasteClip(project, b, 1.0)
        assertEquals(listOf("a", "b_tempel", "b"), once.clips.map { it.id })
        assertEquals(listOf(0.0, 6.0, 8.0), once.clips.map { it.start })
        val twice = TimelineOps.pasteClip(once, b, 99.0)
        assertEquals(4, twice.clips.map { it.id }.toSet().size)
    }

    @Test
    fun pastedAttributesKeepTheFootageAndLength() {
        val styled = a.copy(mirror = "Horizontal", brightness = 0.2f, zoom = 1.5, fadeIn = 5.0)
        val result = TimelineOps.pasteAttributes(project, styled, "b").clips.first { it.id == "b" }
        assertEquals("Horizontal", result.mirror)
        assertEquals(0.2f, result.brightness, 0.001f)
        assertEquals(1.5, result.zoom, 0.0)
        assertEquals(2.0, result.fadeIn, 0.0)
        assertEquals("b.mp4", result.sourcePath)
        assertEquals(2.0, result.duration, 0.0)
    }
}
