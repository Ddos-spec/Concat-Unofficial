package uniffi.concat_mobile

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionAnalysisTest {
    /** A textured ground seen through a window whose corner is at ([ox], [oy]). */
    private fun frame(ox: Int, oy: Int) = GreyFrame(
        96,
        64,
        IntArray(96 * 64) { i ->
            val x = i % 96 + ox
            val y = i / 96 + oy
            val mixed = (x * 73856093) xor (y * 19349663) xor ((x / 3 + y / 5) * 83492791)
            (mixed ushr 7) and 255
        },
    )

    @Test fun findsTheShiftBetweenTwoFrames() {
        val moved = MotionAnalysis.shift(frame(20, 20), frame(17, 22), 16, 16, 80, 48, 6)
        assertEquals(3f, moved.dx, 0.6f)
        assertEquals(-2f, moved.dy, 0.6f)
    }

    @Test fun aShakyPathIsPulledTowardsASmoothOne() {
        val shaky = List(21) { i -> frame(20 + if (i % 2 == 0) 2 else -2, 20) }
        val path = MotionAnalysis.path(shaky)
        val fix = MotionAnalysis.correction(path, 96, 64, 4)
        assertTrue(fix.zoom > 1.02f && fix.zoom < 1.3f)
        // With the correction applied the middle frames no longer jump.
        val settled = path.indices.map { path[it].first / 96f + fix.x[it] / fix.zoom }
        val jumps = (6..14).map { abs(settled[it + 1] - settled[it]) }
        assertTrue(jumps.maxOf { it } < 0.015f)
    }

    @Test fun aPointIsFollowedAcrossFrames() {
        val frames = List(6) { i -> frame(40 - 3 * i, 20) }
        val track = MotionAnalysis.follow(frames, 40f, 32f, 10)
        assertEquals(55f, track.last().first, 1.5f)
        assertEquals(32f, track.last().second, 1.5f)
    }

    @Test fun aTrackedTextStandsWhereItsPathPutsIt() {
        val text = TextOverlayItem(
            "t", "hai", "Bold", 2.0, 2.0, x = 0.5, y = 0.5,
            trackX = listOf(0.0 to 0.2, 1.0 to 0.6), trackY = listOf(0.0 to 0.3, 1.0 to 0.3),
        )
        val placed = EditOps.posedText(text, 2.5)
        assertEquals(0.4, placed.x, 1e-6)
        assertEquals(0.3, placed.y, 1e-6)
        assertTrue(placed.trackX.isEmpty())
    }
}
