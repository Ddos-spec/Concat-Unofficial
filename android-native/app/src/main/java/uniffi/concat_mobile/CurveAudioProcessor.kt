package uniffi.concat_mobile

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * The sound of a speed curve. Each stretch is retimed by its own speed, and the pitch either stays
 * (as the preview plays it) or rises and falls with the speed. Media3's own processor for a speed
 * provider always lets the pitch follow the speed.
 */
internal class CurveAudioProcessor(
    private val segments: List<AudioSpeedSegment>,
    private val keepPitch: Boolean,
    private val voicePitch: Float = 1f,
) : AudioProcessor {
    private val sonic = SonicAudioProcessor()
    private var format = AudioProcessor.AudioFormat.NOT_SET
    private val done = ByteArrayOutputStream()
    private var framesIn = 0L
    private var current = -1
    /** True while the current stretch plays as recorded, which needs no retiming. */
    private var untouched = true
    private var ended = false

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        format = inputAudioFormat
        sonic.configure(inputAudioFormat)
        return inputAudioFormat
    }

    override fun isActive(): Boolean = format != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        while (inputBuffer.remaining() >= format.bytesPerFrame) {
            val index = segments.indexOfLast { it.sourceStartUs <= framesIn * 1_000_000L / format.sampleRate }
                .coerceAtLeast(0)
            if (index != current) {
                finishStretch()
                startStretch(index)
            }
            // The first frame that belongs to the next stretch.
            val next = segments.getOrNull(index + 1)
                ?.let { (it.sourceStartUs * format.sampleRate + 999_999L) / 1_000_000L } ?: Long.MAX_VALUE
            val frames = min(next - framesIn, (inputBuffer.remaining() / format.bytesPerFrame).toLong()).toInt()
            val bytes = frames * format.bytesPerFrame
            val slice = inputBuffer.duplicate().order(inputBuffer.order())
            slice.limit(slice.position() + bytes)
            if (untouched) {
                keep(slice)
            } else {
                sonic.queueInput(slice)
                collect()
            }
            inputBuffer.position(inputBuffer.position() + bytes)
            framesIn += frames
        }
    }

    override fun queueEndOfStream() {
        finishStretch()
        current = -1
        untouched = true
        ended = true
    }

    override fun getOutput(): ByteBuffer {
        if (done.size() == 0) return AudioProcessor.EMPTY_BUFFER
        val bytes = done.toByteArray()
        done.reset()
        val out = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        out.put(bytes)
        out.flip()
        return out
    }

    override fun isEnded(): Boolean = ended && done.size() == 0

    override fun flush() {
        done.reset()
        framesIn = 0L
        current = -1
        untouched = true
        ended = false
    }

    override fun reset() {
        flush()
        sonic.reset()
        format = AudioProcessor.AudioFormat.NOT_SET
    }

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long {
        if (durationUs == C.TIME_UNSET) return durationUs
        var out = 0.0
        segments.forEachIndexed { index, segment ->
            val from = if (index == 0) 0L else segment.sourceStartUs
            val to = segments.getOrNull(index + 1)?.sourceStartUs ?: Long.MAX_VALUE
            out += (min(to, durationUs) - from).coerceAtLeast(0L) / segment.speed.toDouble()
        }
        return out.roundToLong()
    }

    private fun startStretch(index: Int) {
        current = index
        val speed = segments[index].speed
        val pitch = (if (keepPitch) 1f else speed) * voicePitch
        untouched = abs(speed - 1f) < 0.001f && abs(pitch - 1f) < 0.001f
        if (untouched) return
        sonic.setSpeed(speed)
        sonic.setPitch(pitch)
        sonic.flush()
    }

    /** Takes what the retimer still holds of the stretch that just ended. */
    private fun finishStretch() {
        if (current < 0 || untouched) return
        sonic.queueEndOfStream()
        collect()
    }

    private fun collect() {
        while (true) {
            val out = sonic.output
            if (!out.hasRemaining()) return
            keep(out)
        }
    }

    private fun keep(from: ByteBuffer) {
        val bytes = ByteArray(from.remaining())
        from.get(bytes)
        done.write(bytes)
    }
}
