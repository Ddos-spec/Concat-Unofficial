package uniffi.concat_mobile

import java.io.File
import org.jcodec.api.FrameGrab
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipAnimationTest {
    @Test
    fun shortClipFadeReachesFullOpacityBeforeFadingOut() {
        val key = ClipAnimationPreset.FADE_BOTH.key
        assertEquals(0f, ClipAnimation.sample(key, 0.24, 0.0).opacity, 0.001f)
        assertEquals(1f, ClipAnimation.sample(key, 0.24, 0.12).opacity, 0.001f)
        assertEquals(0f, ClipAnimation.sample(key, 0.24, 0.24).opacity, 0.001f)
    }

    @Test
    fun slideInMovesAndRevealsRgbContentWithoutCroppingCanvas() {
        val key = ClipAnimationPreset.SLIDE_IN.key
        val frame = Picture.create(8, 4, ColorSpace.RGB)
        frame.getPlaneData(0).fill(127)
        val start = ClipAnimation.render(frame, key, 2.0, 0.0)
        assertTrue(start.getPlaneData(0).all { it == (-128).toByte() })
        val halfway = ClipAnimation.render(frame, key, 2.0, 0.275)
        assertEquals(8, halfway.width)
        assertEquals(4, halfway.height)
        val topRow = halfway.getPlaneData(0).take(8 * 3)
        assertTrue(topRow.take(4 * 3).all { it > 40 })
        assertTrue(topRow.drop(4 * 3).all { it == (-128).toByte() })
        assertSame(frame, ClipAnimation.render(frame, key, 2.0, 1.0))
    }

    @Test
    fun fadeInIsBakedIntoTheEncodedFrames() {
        val source = File.createTempFile("concat-animation-source", ".mp4")
        val destination = File.createTempFile("concat-animation-output", ".mp4")
        try {
            val encoder = SequenceEncoder.createSequenceEncoder(source, 10)
            repeat(8) {
                val frame = Picture.create(32, 32, ColorSpace.RGB)
                frame.getPlaneData(0).fill(100)
                encoder.encodeNativeFrame(frame)
            }
            encoder.finish()
            val clip = ClipView("clip", "source", 0u, 0.0, 0.8, source.absolutePath)
            val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(32u, 32u, 10.0))
            val animated = EditOps.setClipAnimation(project, clip.id, ClipAnimationPreset.FADE_IN)
            assertTrue(!HardwareExporter.supports(animated))
            TimelineExporter.exportToFile(animated, destination, 32, 10)
            val channel = NIOUtils.readableChannel(destination)
            try {
                val grab = FrameGrab.createFrameGrab(channel)
                val first = grab.nativeFrame.getPlaneData(0).average()
                grab.seekToSecondPrecise(0.6)
                val visible = grab.nativeFrame.getPlaneData(0).average()
                assertTrue("Fade starts black (Y=$first) and reveals the clip (Y=$visible)", visible - first > 100.0)
            } finally {
                channel.close()
            }
        } finally {
            source.delete()
            destination.delete()
        }
    }
}
