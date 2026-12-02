package uniffi.concat_mobile

import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.jcodec.api.FrameGrab
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.NIOUtils
import org.jcodec.scale.ColorUtil
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SoftwareTextTest {
    private fun render(text: String, time: Double = 0.5): ByteArray {
        val picture = Picture.create(320, 240, ColorSpace.RGB)
        picture.getPlaneData(0).fill((-128).toByte())
        val item = TextOverlayItem("t", text, "Bold", 0.0, 1.0)
        SoftwareText.apply(picture, listOf(item), time)
        return picture.getPlaneData(0)
    }

    @Test
    fun preservesCaseAndShapesUnicode() {
        val lower = render("halo dunia")
        val upper = render("HALO DUNIA")
        val unicode = render("Halo café 世界 😀")
        assertTrue(lower.any { it != (-128).toByte() })
        assertFalse(lower.contentEquals(upper))
        assertFalse(unicode.contentEquals(lower))
        assertTrue(render("Halo", 2.0).all { it == (-128).toByte() })
    }

    @Test
    fun wrapsLongTextInsteadOfDiscardingTheEnd() {
        val prefix = "Concat punya fitur yang bisa dipakai bersama "
        assertFalse(render(prefix + "akhir satu").contentEquals(render(prefix + "akhir dua")))
    }

    @Test
    fun softwareExportRendersTextOnEncodedFrames() {
        val source = File.createTempFile("text_source_", ".mp4").apply { deleteOnExit() }
        val encoder = SequenceEncoder.createSequenceEncoder(source, 8)
        repeat(8) {
            val picture = Picture.create(320, 240, ColorSpace.RGB)
            picture.getPlaneData(0).fill((-128).toByte())
            encoder.encodeNativeFrame(picture)
        }
        encoder.finish()
        val clip = ClipView("c", "source", 0u, 0.0, 1.0, source.absolutePath)
        fun exportedFrame(text: String): ByteArray {
            val item = TextOverlayItem("t", text, "Bold", 0.0, 1.0)
            val project = EditProject(listOf(clip), listOf(item), emptyList(), VideoInfo(320u, 240u, 8.0))
            val output = File.createTempFile("text_export_", ".mp4").apply { deleteOnExit() }
            TimelineExporter.exportToFile(project, output, 240, 8)
            val channel = NIOUtils.readableChannel(output)
            try {
                val frame = FrameGrab.createFrameGrab(channel).nativeFrame
                val rgb = Picture.create(frame.width, frame.height, ColorSpace.RGB)
                ColorUtil.getTransform(frame.color, ColorSpace.RGB).transform(frame, rgb)
                return rgb.getPlaneData(0).copyOf()
            } finally {
                channel.close()
            }
        }
        assertFalse(exportedFrame("Halo café").contentEquals(exportedFrame("HALO CAFE")))
    }
}
