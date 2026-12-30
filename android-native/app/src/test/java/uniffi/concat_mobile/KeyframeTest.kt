package uniffi.concat_mobile

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeyframeTest {
    private val clip = ClipView("k", "k.mp4", 0u, 0.0, 4.0, "k.mp4")
    private val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

    private fun EditProject.first() = clips.first()

    @Test
    fun aKeyframeHoldsEveryValueAndAChangeElsewhereAnimatesIt() {
        var keyed = EditOps.toggleKeyframe(project, "k", 0.0)
        assertEquals(listOf(0.0), EditOps.keyframeTimes(keyed.first()))
        keyed = EditOps.setMotionValue(keyed, "k", "x", 2.0, 0.5)
        keyed = EditOps.setMotionValue(keyed, "k", "rotation", 2.0, 90.0)
        assertEquals(listOf(0.0, 2.0), EditOps.keyframeTimes(keyed.first()))
        val half = ClipMotion.sample(keyed.first(), 1.0)
        assertEquals(0.25f, half.tx, 0.001f)
        assertEquals(45f, half.angle, 0.001f)
        assertEquals(0.25, ClipMotion.posed(keyed.first(), 1.0).posX, 0.001)
        assertTrue(ClipMotion.animates(keyed.first(), keyed))
    }

    @Test
    fun aValueWithoutKeyframesChangesForTheWholeClip() {
        val moved = EditOps.setMotionValue(project, "k", "scale", 3.0, 2.0).first()
        assertEquals(2.0, moved.zoom, 0.0)
        assertTrue(moved.motionScale.isEmpty())
    }

    @Test
    fun removingTheLastKeyframeKeepsWhatWasShown() {
        var keyed = EditOps.toggleKeyframe(project, "k", 1.0)
        keyed = EditOps.setMotionValue(keyed, "k", "y", 1.0, 0.3)
        val cleared = EditOps.toggleKeyframe(keyed, "k", 1.02).first()
        assertNull(EditOps.keyframeNear(cleared, 1.0))
        assertEquals(0.3, cleared.posY, 0.001)
    }

    @Test
    fun splittingKeepsTheMovementOnBothSides() {
        var keyed = EditOps.toggleKeyframe(project, "k", 0.0)
        keyed = EditOps.setMotionValue(keyed, "k", "x", 0.0, 0.0)
        keyed = EditOps.putKeyframe(keyed, "k", "x", 4.0, 0.8)
        val parts = EditOps.split(keyed, "k", 1.0).clips
        assertEquals(0.2, EditOps.motionAt(parts[0], "x", 1.0), 0.001)
        assertEquals(0.2, EditOps.motionAt(parts[1], "x", 0.0), 0.001)
        assertEquals(0.8, EditOps.motionAt(parts[1], "x", 3.0), 0.001)
    }

    @Test
    fun opacityKeyframesStayOnTheHardwarePath() {
        var keyed = EditOps.putKeyframe(project, "k", "opacity", 0.0, 1.0)
        keyed = EditOps.putKeyframe(keyed, "k", "opacity", 4.0, 0.0)
        assertEquals(0.5f, ClipMotion.opacity(keyed.first(), 2.0), 0.001f)
        assertEquals(0.5, EditOps.pictureWeight(keyed.first(), 2.0), 0.001)
        assertTrue(HardwareExporter.canvasEffects(keyed, keyed.first(), 1080, 1920).any { it is MotionEffect })
    }

    @Test
    fun snapTargetsLeaveOutTheDraggedItem() {
        val two = project.copy(clips = listOf(clip, clip.copy(id = "o", lane = 1u, start = 6.0, duration = 1.0)))
        assertEquals(listOf(0.0, 4.0, 6.0, 7.0), TimelineMath.snapEdges(two))
        assertEquals(listOf(0.0, 4.0), TimelineMath.snapEdges(two, "o"))
    }

    @Test
    fun volumeKeyframesShapeTheSound() {
        val processor = HardwareExporter.volumeProcessors(1.0, listOf(0.0 to 0.0, 1.0 to 1.0)).single()
        processor.configure(AudioProcessor.AudioFormat(1000, 1, C.ENCODING_PCM_16BIT))
        processor.flush()
        val input = ByteBuffer.allocateDirect(2000).order(ByteOrder.nativeOrder())
        repeat(1000) { input.putShort(1000) }
        input.flip()
        processor.queueInput(input)
        val out = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, out.getShort(0).toInt())
        assertEquals(512, out.getShort(600 * 2).toInt())
    }
}
