package uniffi.concat_mobile

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CurveAudioProcessorTest {
    private val rate = 48_000
    /** One second as recorded, then one second at double speed. */
    private val segments = listOf(
        AudioSpeedSegment(0L, 1_000_000L, 1f),
        AudioSpeedSegment(1_000_000L, 2_000_000L, 2f),
    )

    private fun retimed(keepPitch: Boolean): ShortArray {
        val processor = CurveAudioProcessor(segments, keepPitch)
        processor.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        processor.flush()
        val out = ByteArrayOutputStream()
        fun drain() {
            val chunk = processor.getOutput()
            val bytes = ByteArray(chunk.remaining())
            chunk.get(bytes)
            out.write(bytes)
        }
        // Fed in uneven pieces, as a decoder hands them over.
        var frame = 0
        while (frame < 2 * rate) {
            val frames = minOf(1_111, 2 * rate - frame)
            val piece = ByteBuffer.allocateDirect(frames * 2).order(ByteOrder.nativeOrder())
            for (i in frame until frame + frames) piece.putShort((sin(2 * PI * 440 * i / rate) * 12_000).toInt().toShort())
            piece.flip()
            processor.queueInput(piece)
            drain()
            frame += frames
        }
        processor.queueEndOfStream()
        drain()
        val samples = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder()).asShortBuffer()
        return ShortArray(samples.remaining()).also { samples.get(it) }
    }

    private fun pitch(samples: ShortArray, from: Int, to: Int): Double {
        val rising = (from + 1 until to).count { samples[it - 1] < 0 && samples[it] >= 0 }
        return rising * rate.toDouble() / (to - from)
    }

    @Test
    fun eachStretchIsRetimedAndThePitchStays() {
        val samples = retimed(keepPitch = true)
        assertEquals(72_000.0, samples.size.toDouble(), 1_500.0)
        assertEquals(440.0, pitch(samples, 4_000, 44_000), 6.0)
        assertEquals(440.0, pitch(samples, 52_000, 68_000), 30.0)
    }

    @Test
    fun withoutKeepingItThePitchRisesWithTheSpeed() {
        val samples = retimed(keepPitch = false)
        assertEquals(72_000.0, samples.size.toDouble(), 1_500.0)
        assertEquals(880.0, pitch(samples, 52_000, 68_000), 30.0)
    }

    @Test
    fun theLengthAfterwardsIsWhatTheSpeedsAddUpTo() {
        val processor = CurveAudioProcessor(segments, true)
        assertEquals(1_500_000L, processor.getDurationAfterProcessorApplied(2_000_000L))
        assertEquals(500_000L, processor.getDurationAfterProcessorApplied(500_000L))
    }
}
