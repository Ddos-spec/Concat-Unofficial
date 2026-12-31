package org.standalones.concat.spike

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.DenoiseClipSpec

internal object DenoiseAudioFile {
    const val maxSeconds = 90
    const val lowEndMaxSeconds = 45
    private const val MICROS = 1_000_000.0
    private const val WAV_HEADER_SIZE = 44
    private const val CHANGE_GRACE_FRAMES = 2L

    /** Writes a new WAV with a zero-based time origin, leaving the media source untouched. */
    suspend fun render(spec: DenoiseClipSpec, output: File, lowEnd: Boolean, mode: CleanMode = CleanMode.DENOISE): Unit =
        withContext(Dispatchers.IO) {
            val source = File(spec.source)
            require(source.isFile && source.canonicalFile != output.canonicalFile && !output.exists()) {
                "File audio sumber atau tujuan tidak valid."
            }
            check(!mode.needsDenoiser || RnnoiseDenoiser.isAvailable) { "Pengurang noise lokal belum tersedia di perangkat ini." }
            val limit = if (lowEnd) lowEndMaxSeconds else maxSeconds
            require(spec.offset.isFinite() && spec.offset >= 0 && spec.span.isFinite() && spec.span in 0.01..limit.toDouble()) {
                "Pangkas klip menjadi paling lama $limit detik audio sumber."
            }
            val folder = checkNotNull(output.parentFile)
            check(folder.isDirectory || folder.mkdirs()) { "Folder audio tidak bisa dibuat." }
            val count = (spec.span * RnnoiseDenoiser.sampleRate).roundToInt()
            check(folder.usableSpace > count * 2L + 1024 * 1024) { "Penyimpanan audio penuh." }
            val context = currentCoroutineContext()
            val checkCancelled = { context.ensureActive() }
            val decoded = decodeMono(source, spec, checkCancelled, side = mode == CleanMode.BACKING)
            val resampled = resample(decoded.first, decoded.second, count, checkCancelled)
            val rate = RnnoiseDenoiser.sampleRate
            val result = when (mode) {
                CleanMode.DENOISE -> RnnoiseDenoiser.process(resampled, checkCancelled)
                CleanMode.CLARIFY -> AudioPolish.clarify(
                    if (RnnoiseDenoiser.isAvailable) RnnoiseDenoiser.process(resampled, checkCancelled) else resampled,
                    rate,
                )
                CleanMode.LEVEL -> AudioPolish.level(resampled, rate)
                CleanMode.VOCALS -> AudioPolish.level(
                    AudioPolish.highPass(RnnoiseDenoiser.process(resampled, checkCancelled), rate, 120.0), rate,
                )
                CleanMode.BACKING -> resampled
                CleanMode.CENTRE -> {
                    val apart = decodeMono(source, spec, checkCancelled, side = true)
                    AudioPolish.centreVoice(resampled, resample(apart.first, apart.second, count, checkCancelled), rate)
                }
            }
            val temporary = File.createTempFile("noise-", ".part", folder)
            try {
                writeWav(temporary, result, checkCancelled)
                checkCancelled()
                check(!output.exists() && temporary.renameTo(output)) { "Audio bersih tidak bisa disimpan." }
            } finally {
                temporary.delete()
            }
        }

    private fun decodeMono(
        file: File, spec: DenoiseClipSpec, checkCancelled: () -> Unit, side: Boolean,
    ): Pair<ShortArray, Int> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Klip ini tidak memiliki trek audio.")
            val input = extractor.getTrackFormat(track)
            val mime = checkNotNull(input.getString(MediaFormat.KEY_MIME))
            extractor.selectTrack(track)
            val startUs = (spec.offset * MICROS).roundToLong()
            val endUs = ((spec.offset + spec.span) * MICROS).roundToLong()
            if (startUs > 0L) extractor.seekTo((startUs - 100_000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            check(extractor.sampleTrackIndex == track) { "Tidak ada data audio untuk diproses." }
            val timestampShift = (-extractor.sampleTime).coerceAtLeast(0L)
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(input, null, null, 0)
                codec.start()
                return readAudio(codec, extractor, startUs, endUs, timestampShift, checkCancelled, side)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun readAudio(
        codec: MediaCodec, extractor: MediaExtractor, startUs: Long, endUs: Long,
        timestampShift: Long, checkCancelled: () -> Unit, side: Boolean,
    ): Pair<ShortArray, Int> {
        var rate = 0
        var channels = 0
        var output = ShortArray(0)
        var previousEnd: Long? = null
        var copied = 0
        var inputDone = false
        var outputDone = false
        var idle = 0
        val info = MediaCodec.BufferInfo()
        while (!outputDone) {
            checkCancelled()
            var progressed = false
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val buffer = checkNotNull(codec.getInputBuffer(index))
                    buffer.clear()
                    val timestamp = extractor.sampleTime
                    val size = if (extractor.sampleTrackIndex < 0 || timestamp >= endUs + 100_000L) -1 else extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, endUs + timestampShift, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, timestamp + timestampShift, 0)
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
                    val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    else AudioFormat.ENCODING_PCM_16BIT
                    require(newRate in 8000..96000 && newChannels in 1..8 && encoding == AudioFormat.ENCODING_PCM_16BIT) {
                        "Format audio ini belum bisa dibersihkan."
                    }
                    require(!side || newChannels >= 2) { "Audio mono tidak bisa dipisah dari vokalnya." }
                    require(output.isEmpty() || (newRate == rate && newChannels == channels)) {
                        "Format berubah di tengah klip."
                    }
                    if (output.isEmpty()) output = ShortArray(ceil((endUs - startUs) * newRate / MICROS).toInt())
                    rate = newRate
                    channels = newChannels
                    progressed = true
                }
                else -> if (index >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            check(rate > 0 && channels > 0 && info.size % (channels * 2) == 0) { "Frame audio rusak." }
                            val rawStart = ((info.presentationTimeUs - timestampShift - startUs) * rate / MICROS).roundToLong()
                            val frameStart = previousEnd?.takeIf { kotlin.math.abs(it - rawStart) <= CHANGE_GRACE_FRAMES } ?: rawStart
                            val frames = info.size / (channels * 2)
                            val buffer = checkNotNull(codec.getOutputBuffer(index)).duplicate().order(ByteOrder.nativeOrder())
                            buffer.limit(info.offset + info.size)
                            buffer.position(info.offset)
                            copied += downmix(buffer, channels, frames, frameStart, output, side)
                            previousEnd = frameStart + frames
                            outputDone = frameStart + frames >= output.size
                        }
                        outputDone = outputDone || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    progressed = true
                }
            }
            idle = if (progressed) 0 else idle + 1
            check(idle < 250) { "Pembaca audio berhenti merespons." }
        }
        require(copied > 0) { "Tidak ada sampel audio pada potongan klip ini." }
        return output to rate
    }

    internal fun downmix(
        input: ByteBuffer, channels: Int, frames: Int, frameStart: Long, output: ShortArray,
        /** Keep left minus right: what is mixed to the centre, usually the voice, cancels out. */
        side: Boolean = false,
    ): Int {
        val first = (-frameStart).coerceIn(0, frames.toLong()).toInt()
        val last = (output.size - frameStart).coerceIn(0, frames.toLong()).toInt()
        if (last <= first) return 0
        input.position(input.position() + first * channels * 2)
        for (frame in first until last) {
            if (side && channels >= 2) {
                val left = input.short.toInt()
                val right = input.short.toInt()
                repeat(channels - 2) { input.short }
                output[(frameStart + frame).toInt()] = ((left - right) / 2).toShort()
            } else {
                var sum = 0
                repeat(channels) { sum += input.short.toInt() }
                output[(frameStart + frame).toInt()] = (sum / channels).toShort()
            }
        }
        return last - first
    }

    internal fun resample(
        input: ShortArray, rate: Int, count: Int, checkCancelled: () -> Unit = {},
    ): ShortArray {
        require(input.isNotEmpty() && rate > 0 && count > 0)
        if (rate == RnnoiseDenoiser.sampleRate) return input.copyOf(count)
        val step = rate.toDouble() / RnnoiseDenoiser.sampleRate
        return ShortArray(count) { index ->
            if ((index and 4095) == 0) checkCancelled()
            val source = index * step
            val from = source.toInt().coerceAtMost(input.lastIndex)
            val value = if (step <= 1.0) {
                val next = (from + 1).coerceAtMost(input.lastIndex)
                input[from] + (input[next] - input[from]) * (source - source.toInt())
            } else {
                // Average the contributing source samples to attenuate frequencies above the new Nyquist limit.
                val end = source + step
                var weighted = 0.0
                for (sample in from until ceil(end).toInt()) {
                    val weight = minOf(end, sample + 1.0) - maxOf(source, sample.toDouble())
                    weighted += input[sample.coerceAtMost(input.lastIndex)] * weight
                }
                weighted / step
            }
            value.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    internal fun writeWav(file: File, samples: ShortArray, checkCancelled: () -> Unit = {}) {
        val numBytes = samples.size * 2
        val rate = RnnoiseDenoiser.sampleRate
        val header = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + numBytes)
        header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1).putShort(1)
        header.putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII)).putInt(numBytes)
        val buffer = ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN)
        file.outputStream().buffered().use { stream ->
            stream.write(header.array())
            for (start in samples.indices step (buffer.capacity() / 2)) {
                checkCancelled()
                buffer.clear()
                val end = minOf(samples.size, start + buffer.capacity() / 2)
                for (index in start until end) buffer.putShort(samples[index])
                stream.write(buffer.array(), 0, buffer.position())
            }
        }
    }
}
