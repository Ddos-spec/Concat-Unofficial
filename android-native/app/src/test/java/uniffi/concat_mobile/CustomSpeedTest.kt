package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomSpeedTest {
    private val clip = ClipView("a", "a.mp4", 0u, 0.0, 8.0, "a.mp4")
    private val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

    @Test
    fun theCurveUsesExactlyTheSameFootage() {
        val curved = EditOps.setCustomSpeed(project, "a", listOf(1.0, 2.0, 4.0, 2.0, 1.0)).clips.single()
        assertEquals(8.0 / 2.25, curved.duration, 1e-9)
        assertEquals(8.0, EditOps.sourceSpan(curved), 1e-9)
        assertEquals(8.0, EditOps.sampleSourceTime(curved, curved.duration), 1e-6)
        assertEquals(listOf(1.0, 2.0, 4.0, 2.0, 1.0), EditOps.speedPoints(curved).map { Math.round(it * 1000) / 1000.0 })
    }

    @Test
    fun aClipWithoutACurveIsFlatAtItsSpeed() {
        assertEquals(List(5) { 1.0 }, EditOps.speedPoints(clip))
    }
}
