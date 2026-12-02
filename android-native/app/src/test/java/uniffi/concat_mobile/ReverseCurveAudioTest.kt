package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReverseCurveAudioTest {
    @Test
    fun reversedAudioSegmentPositionsMatchReversedVideoSamples() {
        val clip = ClipView(
            id = "reverse", name = "clip.mp4", lane = 0u, start = 0.0, duration = 4.0,
            sourcePath = "clip.mp4", sourceOffset = 2.0, playbackRate = 1.0, reversed = true,
            speedCurve = listOf(0.0 to 0.5, 4.0 to 1.5),
        )
        val segments = EditOps.audioSpeedSegments(clip)
        assertTrue(segments.isNotEmpty())
        for ((index, segment) in segments.withIndex()) {
            val outputTime = index * 0.25
            val reversedAudioSource = clip.sourceOffset + EditOps.sourceSpan(clip) - segment.sourceStartUs / 1_000_000.0
            assertEquals(EditOps.sampleSourceTime(clip, outputTime), reversedAudioSource, 0.00001)
        }
    }
}
