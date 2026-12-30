package org.standalones.concat.spike

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decode only the selected source window and average its PCM channels to 16 kHz mono. */
internal object CaptionAudio {
    /** Speech of a window up to ten minutes long, heard in pieces cut where it is quiet. */
    suspend fun transcribeLong(
        model: File,
        file: File,
        start: Double,
        duration: Double,
        profile: LocalWhisper.DeviceProfile,
        words: Boolean,
        onProgress: (Double) -> Unit = {},
    ): List<LocalWhisper.Cue> {
        require(duration <= 600.0) { "Pilih rekaman maksimal 10 menit." }
        val samples = withContext(Dispatchers.IO) { decodeLong(file, start, duration) }
        return heardIn(model, samples, profile, words, onProgress)
    }

    /** The speech in [samples], already decoded; [transcribeLong] for a window in memory. */
    suspend fun heardIn(
        model: File,
        samples: FloatArray,
        profile: LocalWhisper.DeviceProfile,
        words: Boolean,
        onProgress: (Double) -> Unit = {},
    ): List<LocalWhisper.Cue> {
        val rate = LocalWhisper.SAMPLE_RATE
        val found = ArrayList<LocalWhisper.Cue>()
        for (piece in SpeechCuts.pieces(samples, rate)) {
            val at = piece.first.toDouble() / rate
            onProgress(at)
            if (piece.last - piece.first < rate / 2) continue
            val heard = LocalWhisper.transcribe(model, samples.copyOfRange(piece.first, piece.last + 1), profile, words)
            found += heard.map { LocalWhisper.Cue(it.startSeconds + at, it.endSeconds + at, it.text) }
        }
        return found
    }

    /** [decode] for a window of any length, a minute at a time. */
    fun decodeLong(file: File, start: Double, duration: Double): FloatArray {
        val parts = ArrayList<FloatArray>()
        var at = 0.0
        while (duration - at >= 0.1) {
            val length = minOf(60.0, duration - at)
            parts.add(decode(file, start + at, length))
            at += length
        }
        val all = FloatArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            part.copyInto(all, offset)
            offset += part.size
        }
        return all
    }

    fun decode(file: File, start: Double, duration: Double): FloatArray {
        require(start.isFinite() && start >= 0 && duration in 0.1..60.0) { "Pilih klip berdurasi maksimal satu menit." }
        val end = start + duration
        val startUs = (start * 1_000_000).toLong()
        val endUs = (end * 1_000_000).toLong()
        val target = FloatArray((duration * LocalWhisper.SAMPLE_RATE).roundToInt())
        val counts = IntArray(target.size)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Klip tidak mempunyai trek audio.")
            val sourceFormat = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val codec = MediaCodec.createDecoderByType(requireNotNull(sourceFormat.getString(MediaFormat.KEY_MIME)))
            try {
                codec.configure(sourceFormat, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var rate = sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var inputEnded = false
                var idle = 0
                while (idle < 200) {
                    var progress = false
                    if (!inputEnded) {
                        val index = codec.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val buffer = checkNotNull(codec.getInputBuffer(index))
                            val sampleUs = extractor.sampleTime
                            val size = if (sampleUs >= endUs + 150_000L) -1 else extractor.readSampleData(buffer, 0)
                            inputEnded = size < 0
                            codec.queueInputBuffer(index, 0, size.coerceAtLeast(0), if (inputEnded) endUs else sampleUs,
                                if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                            if (!inputEnded) extractor.advance()
                            progress = true
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, 10_000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val format = codec.outputFormat
                        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        require(rate in 8_000..192_000 && channels in 1..8)
                        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            require(format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT) {
                                "Format PCM klip belum didukung untuk subtitle."
                            }
                        }
                        progress = true
                    } else if (index >= 0) {
                        if (info.size > 0) {
                            val buffer = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val pcm = buffer.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            var frame = 0
                            while (pcm.remaining() >= channels) {
                                var sum = 0
                                repeat(channels) { sum += pcm.get().toInt() }
                                val seconds = (info.presentationTimeUs - startUs) / 1_000_000.0 + frame.toDouble() / rate
                                if (seconds >= 0.0) {
                                    val at = (seconds * LocalWhisper.SAMPLE_RATE).toInt()
                                    if (at < target.size) {
                                        target[at] += sum / (channels * 32768f)
                                        counts[at]++
                                    }
                                }
                                frame++
                            }
                        }
                        codec.releaseOutputBuffer(index, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        progress = true
                    }
                    idle = if (progress) 0 else idle + 1
                }
                check(idle < 200) { "Decoder suara tidak merespons." }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
        check(counts.any { it > 0 }) { "Tidak ada sampel suara pada bagian klip ini." }
        for (i in target.indices) {
            if (counts[i] > 0) target[i] /= counts[i].toFloat()
            else if (i > 0 && counts[i - 1] > 0 && i + 1 < counts.size && counts[i + 1] > 0) {
                // In the 8 kHz case every other output sample is between decoded samples.
                target[i] = (target[i - 1] + target[i + 1] / counts[i + 1]) * 0.5f
            }
        }
        return target
    }
}
