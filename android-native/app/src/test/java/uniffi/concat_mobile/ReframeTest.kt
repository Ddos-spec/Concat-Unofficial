package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReframeTest {
    private val clip = ClipView(
        "a", "a", 0u, 0.0, 4.0, "a.mp4",
        focusX = listOf(0.0 to 0.1, 4.0 to 0.9), focusY = listOf(0.0 to 0.5), reframeW = 0.4, reframeH = 1.0,
    )

    @Test fun theWindowFollowsItsKeysAndStaysInside() {
        val start = CropRect.parse(EditOps.reframedAt(clip, 0.0).crop)!!
        assertEquals(0f, start.left, 1e-3f)
        assertEquals(0.4f, start.width, 1e-3f)
        val middle = CropRect.parse(EditOps.reframedAt(clip, 2.0).crop)!!
        assertEquals(0.3f, middle.left, 1e-3f)
        val end = CropRect.parse(EditOps.reframedAt(clip, 4.0).crop)!!
        assertEquals(0.6f, end.left, 1e-3f)
    }

    @Test fun aSplitKeepsTheWindowMoving() {
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1920u, 1080u, 30.0))
        val second = EditOps.split(project, "a", 2.0).clips[1]
        assertEquals(0.5, second.focusX.first().second, 1e-6)
        assertEquals(0.9, second.focusX.last().second, 1e-6)
    }

    @Test fun theSubjectIsThePeopleAndGapsHoldTheLastPlace() {
        val person = Subject.ofPeople(PersonMask(4, 1, floatArrayOf(0f, 0f, 0f, 1f)))!!
        assertEquals(0.875f, person.first, 1e-3f)
        assertNull(Subject.ofPeople(PersonMask(4, 1, FloatArray(4))))
        val path = Subject.path(listOf(null, person, null), 0)
        assertEquals(0.875f, path[0].first, 1e-3f)
        assertEquals(0.875f, path[2].first, 1e-3f)
    }
}
