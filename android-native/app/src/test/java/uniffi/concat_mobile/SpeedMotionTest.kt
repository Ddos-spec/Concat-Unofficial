package uniffi.concat_mobile

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedMotionTest {
    /** A textured ground seen through a window [ox] pixels along. */
    private fun frame(ox: Int) = IntArray(256 * 128) { i ->
        val x = i % 256 + ox
        val y = i / 256
        val v = (((x / 8) * 73856093) xor ((y / 8) * 19349663)) ushr 9 and 255
        (255 shl 24) or (v shl 16) or (v shl 8) or v
    }

    @Test fun theMiddleFrameSitsHalfWayAlongTheMotion() {
        val middle = FrameInterpolation.between(frame(16), frame(0), 256, 128, 0.5f)
        val wanted = frame(8)
        var error = 0L
        var count = 0
        for (y in 16 until 112) for (x in 32 until 224) {
            error += abs((middle[y * 256 + x] and 255) - (wanted[y * 256 + x] and 255))
            count++
        }
        assertTrue("mean error ${error / count}", error / count < 20)
    }

    @Test fun velocitySlowsOnTheBeatAndKeepsTheLength() {
        val clip = ClipView("a", "a", 0u, 0.0, 4.0, "a.mp4")
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(100u, 100u, 30.0))
        val ramped = EditOps.setVelocity(project, "a", listOf(1.0, 3.0)).clips[0]
        assertEquals(4.0, ramped.duration, 1e-6)
        assertEquals(0.4, EditOps.interpolate(ramped.speedCurve, 1.0), 1e-6)
        assertEquals(0.4, EditOps.interpolate(ramped.speedCurve, 3.0), 1e-6)
        assertEquals(1.6, EditOps.interpolate(ramped.speedCurve, 2.0), 1e-6)
    }
}
