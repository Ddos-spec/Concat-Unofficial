package uniffi.concat_mobile

import java.io.File
import org.jcodec.api.FrameGrab
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareEffectExportTest {
    @Test fun blurChangesTheEncodedVideoFrame() {
        val source = File.createTempFile("concat-effect-source", ".mp4").apply { deleteOnExit() }
        val plain = File.createTempFile("concat-effect-plain", ".mp4").apply { deleteOnExit() }
        val filtered = File.createTempFile("concat-effect-blur", ".mp4").apply { deleteOnExit() }
        val encoder = SequenceEncoder.createSequenceEncoder(source, 10)
        repeat(5) {
            val frame = Picture.create(64, 48, ColorSpace.RGB)
            val rgb = frame.getPlaneData(0)
            for (y in 0 until 48) for (x in 0 until 64) for (c in 0..2) {
                rgb[(y * 64 + x) * 3 + c] = if ((x / 4 + y / 4) % 2 == 0) 100 else (-100).toByte()
            }
            encoder.encodeNativeFrame(frame)
        }
        encoder.finish()
        val clip = ClipView("effect", "source", 0u, 0.0, 0.5, source.absolutePath)
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(64u, 48u, 10.0))
        TimelineExporter.exportToFile(project, plain, 48, 10)
        TimelineExporter.exportToFile(project.copy(effects = listOf("Halo Blur")), filtered, 48, 10)
        fun read(file: File): ByteArray {
            val channel = NIOUtils.readableChannel(file)
            return try { FrameGrab.createFrameGrab(channel).nativeFrame.getPlaneData(0).copyOf() } finally { channel.close() }
        }
        val a = read(plain); val b = read(filtered)
        val difference = a.indices.sumOf { kotlin.math.abs(a[it].toInt() - b[it].toInt()).toLong() }
        assertTrue("Blur must alter encoded output", difference > 1000)
    }
}
