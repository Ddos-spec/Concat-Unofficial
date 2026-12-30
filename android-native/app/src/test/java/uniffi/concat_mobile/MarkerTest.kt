package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkerTest {
    private val music = AudioItem("m", "m.wav", 2.0, 4.0, 0.0, 1.0, 0.0, 0.0, playbackRate = 2.0)
    private val project = EditProject(emptyList(), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0), audios = listOf(music))

    @Test
    fun aSecondTapTakesTheMarkerAway() {
        val marked = TimelineOps.toggleMarker(TimelineOps.toggleMarker(project, 3.0), 1.0)
        assertEquals(listOf(1.0, 3.0), marked.markers)
        assertEquals(listOf(3.0), TimelineOps.toggleMarker(marked, 1.1).markers)
        assertTrue(1.0 in TimelineMath.snapEdges(marked))
    }

    @Test
    fun beatsBecomeTimelineMarkersUnderTheSoundOnly() {
        val before = project.copy(markers = listOf(0.5, 3.3))
        val marked = TimelineOps.markBeats(before, "m", listOf(1.0, 4.0, 20.0))
        assertEquals(listOf(0.5, 2.5, 4.0), marked.markers)
    }
}
