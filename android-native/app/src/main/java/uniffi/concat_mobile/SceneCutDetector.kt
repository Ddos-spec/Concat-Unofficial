package uniffi.concat_mobile

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class SceneFrame(
    val timeUs: Long,
    val luma: ByteArray,
    val chroma: ByteArray = byteArrayOf(),
)

/** Detects hard scene changes in a bounded run without changing the original media or project. */
internal object SceneCutDetector {
    private const val SAMPLE_INTERVAL_US = 50_000L
    private const val MIN_SCENE_US = 300_000L
    private const val CONFIRM_US = 150_000L
    private const val DECODE_TIMEOUT_NS = 25_000_000_000L
    private const val MAX_RANGE_SEC = 300.0
    private const val GRID_W = 24
    private const val GRID_H = 14

    fun detect(
        source: File,
        fromSec: Double,
        untilSec: Double,
        shouldCancel: () -> Boolean = { false },
    ): List<Double> {
        require(source.isFile) { "Video sumber tidak ditemukan." }
        require(fromSec.isFinite() && untilSec.isFinite() && fromSec >= 0 && untilSec > fromSec) {
            "Rentang analisis video tidak valid."
        }
        require(untilSec - fromSec <= MAX_RANGE_SEC) {
            "AutoCut menganalisis maksimal 5 menit per klip. Pangkas klip lalu coba lagi."
        }
        val firstUs = (fromSec * 1_000_000).roundToLong()
        val lastUs = (untilSec * 1_000_000).roundToLong()
        if (lastUs - firstUs < 2 * MIN_SCENE_US) return emptyList()
        val frames = decode(source, firstUs, lastUs, shouldCancel)
        require(frames.size >= 3) { "Video tidak menghasilkan cukup frame untuk AutoCut." }
        require(frames.first().timeUs - firstUs <= 500_000L && lastUs - frames.last().timeUs <= 500_000L) {
            "Sebagian rentang video gagal dibaca untuk AutoCut."
        }
        return findCuts(frames, firstUs, lastUs).map { it / 1_000_000.0 }
    }

    /**
     * A candidate must change abruptly and stay different from the preceding scene.
     * This rejects a brief flash and avoids treating gradual drift as a hard cut.
     */
    internal fun findCuts(frames: List<SceneFrame>, firstUs: Long, lastUs: Long): List<Long> {
        if (frames.size < 3) return emptyList()
        val scores = frames.zipWithNext(::distance)
        val median = scores.sorted()[scores.size / 2]
        val threshold = maxOf(28.0, median * 2.5 + 9.0)
        val candidates = mutableListOf<Pair<Long, Double>>()
        var confirmAt = 0
        var priorAt = 0
        for (i in 1 until frames.size) {
            val current = frames[i]
            val score = scores[i - 1]
            if (score < threshold || current.timeUs - firstUs < MIN_SCENE_US || lastUs - current.timeUs < MIN_SCENE_US) continue
            if (current.timeUs - frames[i - 1].timeUs > CONFIRM_US) continue
            confirmAt = maxOf(i + 1, confirmAt)
            while (confirmAt < frames.size && frames[confirmAt].timeUs - current.timeUs < CONFIRM_US) confirmAt++
            if (confirmAt >= frames.size || frames[confirmAt].timeUs - current.timeUs > 2 * CONFIRM_US) continue
            while (priorAt + 1 < i && current.timeUs - frames[priorAt + 1].timeUs >= CONFIRM_US) priorAt++
            if (current.timeUs - frames[priorAt].timeUs !in CONFIRM_US..2 * CONFIRM_US) continue
            val remainingChange = distance(frames[priorAt], frames[confirmAt])
            if (remainingChange >= maxOf(20.0, score * 0.56)) candidates += current.timeUs to score
        }
        val accepted = mutableListOf<Long>()
        for ((timestamp, _) in candidates.sortedByDescending { it.second }) {
            if (accepted.none { abs(it - timestamp) < MIN_SCENE_US }) accepted.add(timestamp)
        }
        return accepted.sorted()
    }

    private fun distance(a: SceneFrame, b: SceneFrame): Double {
        fun meanDifference(first: ByteArray, second: ByteArray): Double {
            if (first.isEmpty() || first.size != second.size) return 0.0
            var difference = 0
            for (i in first.indices) {
                difference += abs((first[i].toInt() and 0xFF) - (second[i].toInt() and 0xFF))
            }
            return difference.toDouble() / first.size
        }
        return meanDifference(a.luma, b.luma) + meanDifference(a.chroma, b.chroma) * 0.7
    }

    internal fun decode(
        source: File,
        firstUs: Long,
        lastUs: Long,
        shouldCancel: () -> Boolean,
        intervalUs: Long = SAMPLE_INTERVAL_US,
        timeoutNs: Long = DECODE_TIMEOUT_NS,
    ): List<SceneFrame> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw IllegalArgumentException("Video tidak memiliki gambar yang bisa dianalisis.")
            val format = extractor.getTrackFormat(track)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            extractor.selectTrack(track)
            extractor.seekTo(firstUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val codec = MediaCodec.createDecoderByType(mime)
            val result = mutableListOf<SceneFrame>()
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val deadline = System.nanoTime() + timeoutNs
                val info = MediaCodec.BufferInfo()
                // Keep codec timestamps nonnegative, then restore original source time.
                val shiftUs = (-extractor.sampleTime).coerceAtLeast(0L)
                var inputEnded = false
                var outputEnded = false
                var nextSampleUs = firstUs
                while (!outputEnded) {
                    if (shouldCancel() || Thread.currentThread().isInterrupted) throw CancellationException("Analisis dibatalkan.")
                    check(System.nanoTime() < deadline) { "Analisis terlalu lama. Coba pada klip yang lebih pendek." }
                    if (!inputEnded) {
                        val inputIndex = codec.dequeueInputBuffer(5_000)
                        if (inputIndex >= 0) {
                            val pts = extractor.sampleTime
                            val buffer = requireNotNull(codec.getInputBuffer(inputIndex))
                            val size = if (extractor.sampleTrackIndex < 0 || pts > lastUs + 500_000L) -1
                            else extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                codec.queueInputBuffer(inputIndex, 0, size, (pts + shiftUs).coerceAtLeast(0), 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outputIndex = codec.dequeueOutputBuffer(info, 5_000)
                    if (outputIndex < 0) continue
                    try {
                        val timeUs = info.presentationTimeUs - shiftUs
                        if (info.size > 0 && timeUs in nextSampleUs until lastUs) {
                            codec.getOutputImage(outputIndex)?.use { image ->
                                result += sample(image, timeUs)
                                nextSampleUs = timeUs + intervalUs.coerceAtLeast(1L)
                            }
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    } finally {
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            return result
        } finally {
            extractor.release()
        }
    }

    private fun sample(image: Image, timeUs: Long): SceneFrame {
        val crop = image.cropRect
        val planes = image.planes
        require(planes.size == 3) { "Format frame video tidak didukung oleh AutoCut." }
        val y = samplePlane(planes[0], crop.left, crop.top, crop.width(), crop.height(), GRID_W, GRID_H)
        val u = samplePlane(planes[1], crop.left / 2, crop.top / 2, (crop.width() + 1) / 2, (crop.height() + 1) / 2, GRID_W / 2, GRID_H / 2)
        val v = samplePlane(planes[2], crop.left / 2, crop.top / 2, (crop.width() + 1) / 2, (crop.height() + 1) / 2, GRID_W / 2, GRID_H / 2)
        return SceneFrame(timeUs, y, u + v)
    }

    private fun samplePlane(
        plane: Image.Plane, left: Int, top: Int, width: Int, height: Int, gridW: Int, gridH: Int,
    ): ByteArray {
        val buffer = plane.buffer
        val origin = buffer.position()
        return ByteArray(gridW * gridH) { index ->
            val x = left + (index % gridW) * (width - 1) / (gridW - 1)
            val y = top + (index / gridW) * (height - 1) / (gridH - 1)
            buffer.get(origin + y * plane.rowStride + x * plane.pixelStride)
        }
    }
}
