package uniffi.concat_mobile

import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Writes a stretch of a video backwards, without its sound, on the phone's own decoder and
 * encoder. A decoder only runs forwards, so a few frames at a time are decoded from the nearest
 * key frame, held, and handed to the encoder newest first.
 */
internal object VideoReverser {
    private const val WAIT_US = 10_000L
    /** This many empty waits in a row and the codec is taken to be stuck. */
    private const val PATIENCE = 500

    /** How many frames are held at once: about 48 MB of them. */
    fun chunkSize(width: Int, height: Int): Int =
        (48_000_000 / (width.toLong() * height * 3 / 2).coerceAtLeast(1L)).toInt().coerceIn(4, 30)

    /** The frame times in the order they are decoded: the last stretch first, each newest first. */
    fun plan(times: List<Long>, chunk: Int): List<List<Long>> = times.sorted().asReversed().chunked(chunk)

    /** One plane of a decoded picture, its rows packed end to end into [into] from [at]. */
    fun pack(from: ByteBuffer, base: Int, rowStride: Int, pixelStride: Int, width: Int, height: Int, into: ByteArray, at: Int) {
        val source = from.duplicate()
        for (row in 0 until height) {
            val start = base + row * rowStride
            if (pixelStride == 1) {
                source.position(start)
                source.get(into, at + row * width, width)
            } else {
                for (x in 0 until width) into[at + row * width + x] = source.get(start + x * pixelStride)
            }
        }
    }

    /** The other way: packed rows of [from], from [at], into a plane of an encoder's picture. */
    fun unpack(from: ByteArray, at: Int, into: ByteBuffer, base: Int, rowStride: Int, pixelStride: Int, width: Int, height: Int) {
        val target = into.duplicate()
        for (row in 0 until height) {
            val start = base + row * rowStride
            if (pixelStride == 1) {
                target.position(start)
                target.put(from, at + row * width, width)
            } else {
                for (x in 0 until width) target.put(start + x * pixelStride, from[at + row * width + x])
            }
        }
    }

    private fun videoTrack(extractor: MediaExtractor): Int = (0 until extractor.trackCount).firstOrNull {
        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
    } ?: error("Klip tidak punya gambar.")

    private fun frameTimes(source: File, fromUs: Long, toUs: Long): List<Long> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.absolutePath)
            extractor.selectTrack(videoTrack(extractor))
            val times = ArrayList<Long>()
            while (extractor.sampleTime >= 0) {
                if (extractor.sampleTime in fromUs until toUs) times.add(extractor.sampleTime)
                if (!extractor.advance()) break
            }
            return times
        } finally {
            extractor.release()
        }
    }

    private fun rotation(source: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** The frames of [source] between the two times, last frame first, written to [out]. */
    suspend fun reverse(source: File, fromUs: Long, toUs: Long, out: File) {
        val times = frameTimes(source, fromUs, toUs)
        require(times.isNotEmpty()) { "Tidak ada bingkai untuk dibalik." }
        val end = times.max()
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var writer: Writer? = null
        try {
            extractor.setDataSource(source.absolutePath)
            val track = videoTrack(extractor)
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            require(width % 2 == 0 && height % 2 == 0) { "Ukuran video ganjil." }
            val rate = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(30).coerceIn(1, 120)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val reads = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            decoder = reads
            reads.configure(format, null, null, 0)
            reads.start()
            val wanted = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                // Generous: this file is encoded again by the export that reads it.
                setInteger(MediaFormat.KEY_BIT_RATE, (width.toLong() * height * rate / 4).coerceIn(4_000_000L, 60_000_000L).toInt())
                setInteger(MediaFormat.KEY_FRAME_RATE, rate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val writes = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = writes
            writes.configure(wanted, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            writes.start()
            val file = Writer(writes, MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), rotation(source))
            writer = file
            var first = true
            for (stretch in plan(times, chunkSize(width, height))) {
                coroutineContext.ensureActive()
                val frames = decode(extractor, reads, stretch, width, height, flush = !first)
                first = false
                for (time in stretch) {
                    val frame = frames[time] ?: continue
                    file.add(frame, width, height, end - time)
                }
            }
            file.finish(end - times.min() + 1_000_000L / rate)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            writer?.close()
            extractor.release()
        }
    }

    private fun decode(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        stretch: List<Long>,
        width: Int,
        height: Int,
        flush: Boolean,
    ): Map<Long, ByteArray> {
        val wanted = stretch.toHashSet()
        val last = stretch.first()
        val frames = HashMap<Long, ByteArray>()
        extractor.seekTo(stretch.last(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        // Not before the first output: that would throw away the codec's own setup data.
        if (flush) decoder.flush()
        val info = MediaCodec.BufferInfo()
        var fed = false
        var idle = 0
        while (frames.size < wanted.size) {
            if (!fed) {
                val input = decoder.dequeueInputBuffer(WAIT_US)
                if (input >= 0) {
                    val size = extractor.readSampleData(requireNotNull(decoder.getInputBuffer(input)), 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(input, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val output = decoder.dequeueOutputBuffer(info, WAIT_US)
            if (output < 0) {
                check(++idle < PATIENCE) { "Dekoder video berhenti menjawab." }
                continue
            }
            idle = 0
            val time = info.presentationTimeUs
            if (info.size > 0 && time in wanted) {
                decoder.getOutputImage(output)?.let { image -> frames[time] = copy(image, width, height) }
            }
            val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            decoder.releaseOutputBuffer(output, false)
            if (ended || time > last) break
        }
        check(frames.isNotEmpty()) { "Bingkai video tidak bisa dibaca." }
        return frames
    }

    /** A decoded picture as packed I420, cut to its visible part. */
    private fun copy(image: Image, width: Int, height: Int): ByteArray {
        // Ten-bit pictures come out two bytes a sample; those are left to the software export.
        require(image.format == ImageFormat.YUV_420_888) { "Format warna video tidak didukung." }
        val crop = image.cropRect
        val packed = ByteArray(width * height * 3 / 2)
        var at = 0
        image.planes.forEachIndexed { index, plane ->
            val half = if (index == 0) 1 else 2
            val base = crop.top / half * plane.rowStride + crop.left / half * plane.pixelStride
            pack(plane.buffer, base, plane.rowStride, plane.pixelStride, width / half, height / half, packed, at)
            at += width / half * (height / half)
        }
        return packed
    }

    /** The encoder and the file it writes into. */
    private class Writer(private val encoder: MediaCodec, private val muxer: MediaMuxer, rotation: Int) {
        private val info = MediaCodec.BufferInfo()
        private var track = -1

        init {
            if (rotation != 0) muxer.setOrientationHint(rotation)
        }

        private fun input(): Int {
            var idle = 0
            while (true) {
                val index = encoder.dequeueInputBuffer(WAIT_US)
                if (index >= 0) return index
                drain(false)
                check(++idle < PATIENCE) { "Enkoder video berhenti menjawab." }
            }
        }

        fun add(frame: ByteArray, width: Int, height: Int, timeUs: Long) {
            val index = input()
            // Asked for first: the buffer may not be touched once the picture has been taken.
            val room = requireNotNull(encoder.getInputBuffer(index)).capacity()
            val image = requireNotNull(encoder.getInputImage(index)) { "Enkoder tidak menerima gambar." }
            var at = 0
            image.planes.forEachIndexed { plane, into ->
                val half = if (plane == 0) 1 else 2
                unpack(frame, at, into.buffer, 0, into.rowStride, into.pixelStride, width / half, height / half)
                at += width / half * (height / half)
            }
            encoder.queueInputBuffer(index, 0, minOf(room, frame.size), timeUs, 0)
            drain(false)
        }

        fun finish(timeUs: Long) {
            encoder.queueInputBuffer(input(), 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            muxer.stop()
        }

        private fun drain(toEnd: Boolean) {
            var idle = 0
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, if (toEnd) WAIT_US else 0L)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                } else if (index >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(track, requireNotNull(encoder.getOutputBuffer(index)), info)
                    }
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    encoder.releaseOutputBuffer(index, false)
                    if (ended) return
                } else if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!toEnd) return
                    check(++idle < PATIENCE) { "Enkoder video berhenti menjawab." }
                }
            }
        }

        fun close() {
            runCatching { muxer.release() }
        }
    }
}
