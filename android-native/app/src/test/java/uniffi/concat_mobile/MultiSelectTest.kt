package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class MultiSelectTest {
    private fun clip(id: String, start: Double, lane: UInt = 0u) = ClipView(id, id, lane, start, 2.0, "$id.mp4")

    private fun project(vararg clips: ClipView) =
        EditProject(clips.toList(), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0))

    private val three = project(clip("a", 0.0), clip("b", 2.0), clip("c", 4.0))

    @Test fun removingSeveralClipsClosesTheGaps() {
        val after = TimelineOps.removeClips(three, setOf("a", "b"))
        assertEquals(listOf("c"), after.clips.map { it.id })
        assertEquals(0.0, after.clips[0].start, 1e-9)
    }

    @Test(expected = IllegalArgumentException::class)
    fun theMainTrackKeepsOneClip() {
        TimelineOps.removeClips(three, setOf("a", "b", "c"))
    }

    @Test fun duplicatesAndColourReachOnlyThePickedClips() {
        val doubled = TimelineOps.duplicateClips(three, setOf("a", "c"))
        assertEquals(5, doubled.clips.size)
        assertEquals(10.0, TimelineOps.duration(doubled.clips), 1e-9)
        val warm = TimelineOps.updateClip(three, "a") { it.copy(temperature = 0.5f) }
        val copied = TimelineOps.copyGrade(warm, "a", setOf("c"))
        assertEquals(listOf(0.5f, 0f, 0.5f), copied.clips.map { it.temperature })
    }
}
