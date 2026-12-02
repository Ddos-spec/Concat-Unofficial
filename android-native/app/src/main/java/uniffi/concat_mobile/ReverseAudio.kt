package uniffi.concat_mobile

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/** Decode a source clip and reverse PCM frames (not individual channels) into a temporary WAV. */
internal object ReverseAudio {
    // Bound memory use. Large clips fail clearly rather than exhausting the process.
    private const val MAX_PCM_BYTES = 24 * 1024 * 1024

    fun reverseFrames(pcm: ByteArray, channels: Int): ByteArray {
        require(channels > 0)
        val frameBytes = channels * 2
        require(pcm.size % frameBytes == 0) { "Audio PCM tidak lengkap." }
        val output = ByteArray(pcm.size)
        val count = pcm.size / frameBytes
        for (frame in 0 until count) {
            System.arraycopy(pcm, (count - frame - 1) * frameBytes, output, frame * frameBytes, frameBytes)
        }
        return output
    }

    fun render(source: File, sourceOffset: Double, sourceSpan: Double, output: File): File {
        require(sourceOffset >= 0 && sourceSpan > 0) { "Rentang audio tidak valid." }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Klip tidak punya audio.")
            val inputFormat = extractor.getTrackFormat(track)
            val mime = requireNotNull(inputFormat.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(track)
            val trackStartUs = extractor.sampleTime
            require(extractor.sampleTrackIndex == track) { "Trek audio tidak memiliki sampel." }
            val codecTimeShiftUs = (-trackStartUs).coerceAtLeast(0L)
            val codec = MediaCodec.createDecoderByType(mime)
            var rate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val decoded = ByteArrayOutputStream()
            var firstPcmUs: Long? = null
            try {
                codec.configure(inputFormat, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var idle = 0
                while (!outputDone) {
                    var progressed = false
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val buffer = requireNotNull(codec.getInputBuffer(index))
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(index, 0, size, extractor.sampleTime + codecTimeShiftUs, 0)
                                extractor.advance()
                            }
                            progressed = true
                        }
                    }
                    when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val format = codec.outputFormat
                            val newRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val newChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            require(encoding == AudioFormat.ENCODING_PCM_16BIT) { "Format audio decoder belum didukung." }
                            require(decoded.size() == 0 || (rate == newRate && channels == newChannels)) { "Format audio berubah di tengah klip." }
                            rate = newRate
                            channels = newChannels
                            progressed = true
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (index >= 0) {
                            if (info.size > 0) {
                                if (firstPcmUs == null) firstPcmUs = info.presentationTimeUs - codecTimeShiftUs
                                require(decoded.size().toLong() + info.size <= MAX_PCM_BYTES) { "Audio terlalu panjang untuk dibalik di perangkat ini." }
                                val buffer = requireNotNull(codec.getOutputBuffer(index))
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                buffer.get(bytes)
                                decoded.write(bytes)
                            }
                            val origin = (firstPcmUs ?: trackStartUs) / 1_000_000.0
                            val needed = ((sourceOffset + sourceSpan - origin) * rate).roundToLong() * channels * 2
                            outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || decoded.size().toLong() >= needed
                            codec.releaseOutputBuffer(index, false)
                            progressed = true
                        }
                    }
                    idle = if (progressed) 0 else idle + 1
                    check(idle < 1000) { "Decoder audio tidak merespons." }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            require(rate > 0 && channels in 1..8) { "Format audio tidak valid." }
            val pcm = decoded.toByteArray()
            val frameBytes = channels * 2
            val origin = requireNotNull(firstPcmUs) { "Decoder tidak menghasilkan audio." } / 1_000_000.0
            val firstFrame = ((sourceOffset - origin) * rate).roundToLong()
            val frameCount = (sourceSpan * rate).roundToLong()
            require(frameCount in 1..(MAX_PCM_BYTES / frameBytes).toLong()) { "Audio terlalu panjang untuk dibalik di perangkat ini." }
            val availableFrames = (pcm.size / frameBytes).toLong()
            val from = firstFrame.coerceAtLeast(0L)
            val to = (firstFrame + frameCount).coerceAtMost(availableFrames)
            require(to > from) { "Tidak ada audio pada rentang video yang dipilih." }
            // Preserve the clip's timing if the audio starts late or ends before the video.
            val segment = ByteArray((frameCount * frameBytes).toInt())
            pcm.copyInto(segment, ((from - firstFrame) * frameBytes).toInt(), (from * frameBytes).toInt(), (to * frameBytes).toInt())
            val data = reverseFrames(segment, channels)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + data.size)
            header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1.toShort()).putShort(channels.toShort())
            header.putInt(rate).putInt(rate * frameBytes).putShort(frameBytes.toShort()).putShort(16.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII)).putInt(data.size)
            FileOutputStream(output).use { it.write(header.array()); it.write(data) }
            return output
        } finally {
            extractor.release()
        }
    }
}
