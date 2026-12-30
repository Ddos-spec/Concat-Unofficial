package org.standalones.concat.spike

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

/**
 * CapCut publishes only the slot COUNT (segmentAmount) and total duration of a template, not the
 * per-slot timings. The public preview mp4 is the template's own sample edit, so its real cut
 * points can be measured: frame-to-frame change spikes mark the boundaries, and the strongest
 * (segmentCount - 1) spikes become the slot edges. Nothing is guessed: if the preview cannot be
 * fetched or analysed, [detect] throws and the caller reports it.
 */
object TemplateCutDetector {
    private const val MIN_SLOT_MS = 400L
    private const val MAX_BYTES = 40L * 1024 * 1024
    private const val GRID_W = 36
    private const val GRID_H = 64

    data class DetectedTemplate(val slots: List<Double>, val previewAudioFile: File?)

    /** Returns slot durations in seconds (size >= 1, sum == total duration). Blocking. */
    fun detect(cacheDir: File, previewUrl: String, segmentCount: Int, totalSecHint: Double): List<Double> =
        detectWithAudio(cacheDir, previewUrl, segmentCount, totalSecHint).slots

    /**
     * Detects template slot durations and retains the downloaded preview MP4 in [cacheDir]
     * if it carries an audio track, so applying the template keeps its real music.
     */
    fun detectWithAudio(
        cacheDir: File,
        previewUrl: String,
        segmentCount: Int,
        totalSecHint: Double,
    ): DetectedTemplate {
        val hintedTotalMs = if (totalSecHint.isFinite() && totalSecHint > 0.5) (totalSecHint * 1000).toLong() else 0L
        val downloaded = if (previewUrl.startsWith("https://")) {
            runCatching { download(cacheDir, previewUrl) }.getOrNull()
        } else {
            // A video the user picked. Work on a copy: the file below is deleted when done.
            File(previewUrl).takeIf { it.isFile }?.let { source ->
                File.createTempFile("tpl_local", ".mp4", cacheDir).also { source.copyTo(it, overwrite = true) }
            }
        }
        var preservedAudio: File? = null
        try {
            val videoMs = downloaded?.let { runCatching { videoDurationMs(it) }.getOrDefault(0L) } ?: 0L
            val totalMs = when {
                hintedTotalMs > 0 && videoMs > 0 -> minOf(hintedTotalMs, videoMs)
                hintedTotalMs > 0 -> hintedTotalMs
                videoMs > 0 -> videoMs
                else -> error("Durasi template tidak bisa dibaca.")
            }
            val effectiveCount = when {
                segmentCount >= 1 -> segmentCount
                else -> autoSegmentCount(downloaded, totalMs)
            }
            val slots = if (effectiveCount <= 1) {
                listOf(totalMs / 1000.0)
            } else {
                val minSlotMs = minOf(MIN_SLOT_MS, maxOf(120L, totalMs / (effectiveCount * 2L)))
                val scores = if (downloaded != null) {
                    runCatching { scoreWithCodec(downloaded, totalMs) }.getOrNull()
                        ?.takeIf { it.times.size >= 2 }
                        ?: runCatching { scoreWithRetriever(downloaded, totalMs) }.getOrNull()
                } else null

                require(scores != null && scores.times.size >= 2) {
                    "Pratinjau template tidak bisa dianalisis. Coba lagi saat video tersedia."
                }
                slotsFromScores(scores, effectiveCount, totalMs, minSlotMs)
            }
            if (downloaded != null && hasAudioTrack(downloaded)) {
                val mediaOutDir = cacheDir.parentFile?.let { File(it, "files/tpl_media") } ?: cacheDir
                mediaOutDir.mkdirs()
                val hash = (previewUrl.hashCode().toLong() and 0xFFFFFFFFL).toString(16)
                val cached = File(mediaOutDir, "tpl_audio_$hash.mp4")
                runCatching { downloaded.copyTo(cached, overwrite = true) }
                if (cached.isFile && cached.length() > 1024L) {
                    preservedAudio = cached
                }
            }
            return DetectedTemplate(slots, preservedAudio)
        } finally {
            downloaded?.delete()
        }
    }

    private fun hasAudioTrack(file: File): Boolean {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } catch (_: Exception) {
            false
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun autoSegmentCount(file: File?, totalMs: Long): Int {
        requireNotNull(file) { "Pratinjau template tidak tersedia." }
        val scores = runCatching { scoreWithCodec(file, totalMs) }.getOrNull()
            ?.takeIf { it.diffs.size >= 4 }
            ?: runCatching { scoreWithRetriever(file, totalMs) }.getOrNull()
            ?: error("Jumlah potongan template tidak bisa dideteksi.")
        val mean = scores.diffs.average()
        val threshold = maxOf(mean * 2.5, 18.0)
        val cuts = ArrayList<Long>()
        for (i in scores.diffs.indices.sortedByDescending { scores.diffs[it] }) {
            if (scores.diffs[i] < threshold || cuts.size >= 5) break
            val at = scores.times[i]
            if (at < MIN_SLOT_MS || totalMs - at < MIN_SLOT_MS) continue
            if (cuts.any { abs(it - at) < MIN_SLOT_MS }) continue
            cuts.add(at)
        }
        return (cuts.size + 1).coerceIn(1, 6)
    }

    private class Scores(val times: List<Long>, val diffs: List<Double>)

    /** Use measured change spikes and reject a preview with too few reliable boundaries. */
    private fun slotsFromScores(s: Scores, segmentCount: Int, totalMs: Long, minSlotMs: Long): List<Double> {
        val order = s.diffs.indices.sortedByDescending { s.diffs[it] }
        val threshold = maxOf(8.0, s.diffs.sorted()[s.diffs.size / 2] * 2.0)
        val cuts = ArrayList<Long>()
        for (idx in order) {
            if (cuts.size == segmentCount - 1) break
            if (s.diffs[idx] < threshold) break
            val at = s.times[idx]
            if (at < minSlotMs || totalMs - at < minSlotMs) continue
            if (cuts.any { abs(it - at) < minSlotMs }) continue
            cuts.add(at)
        }
        require(cuts.size == segmentCount - 1) {
            "Potongan video tidak cukup jelas untuk menyusun template ini."
        }
        cuts.sort()
        val edges = listOf(0L) + cuts + listOf(totalMs)
        return edges.zipWithNext { a, b -> (b - a) / 1000.0 }
    }

    private fun videoDurationMs(file: File): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    // ---- Fast path: sequential MediaCodec decode, luma plane only --------------------------

    private fun scoreWithCodec(file: File, maxMs: Long): Scores {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                extractor.selectTrack(i)
                format = f
                break
            }
        }
        requireNotNull(format) { "Preview tidak punya trek video." }
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        val times = ArrayList<Long>()
        val diffs = ArrayList<Double>()
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var prev: IntArray? = null
            val deadline = System.nanoTime() + 45_000_000_000L
            while (!outputDone) {
                require(System.nanoTime() < deadline) { "Analisis preview terlalu lama." }
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi >= 0) {
                    if (info.size > 0) {
                        val ms = info.presentationTimeUs / 1000
                        if (ms <= maxMs) {
                            val img = codec.getOutputImage(oi)
                            if (img != null) {
                                val px = try { lumaGrid(img) } finally { img.close() }
                                val p = prev
                                if (p != null) {
                                    var sum = 0L
                                    for (i in px.indices) sum += abs(px[i] - p[i])
                                    times.add(ms)
                                    diffs.add(sum.toDouble() / px.size)
                                }
                                prev = px
                            }
                        }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
        }
        return Scores(times, diffs)
    }

    private fun lumaGrid(img: Image): IntArray {
        val plane = img.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixStride = plane.pixelStride
        val w = img.width
        val h = img.height
        val out = IntArray(GRID_W * GRID_H)
        for (gy in 0 until GRID_H) {
            val y = gy * (h - 1) / (GRID_H - 1)
            for (gx in 0 until GRID_W) {
                val x = gx * (w - 1) / (GRID_W - 1)
                val idx = y * rowStride + x * pixStride
                out[gy * GRID_W + gx] = if (idx < buf.limit()) buf.get(idx).toInt() and 0xFF else 0
            }
        }
        return out
    }

    // ---- Fallback: sampled frames through MediaMetadataRetriever (slow, 200 ms steps) ------

    private fun scoreWithRetriever(file: File, totalMs: Long): Scores {
        val mmr = MediaMetadataRetriever()
        val times = ArrayList<Long>()
        val diffs = ArrayList<Double>()
        try {
            mmr.setDataSource(file.absolutePath)
            var prev: IntArray? = null
            var t = 0L
            while (t < totalMs) {
                val px = retrieverLuma(mmr, t)
                if (px != null) {
                    val p = prev
                    if (p != null) {
                        var sum = 0L
                        for (i in px.indices) sum += abs(px[i] - p[i])
                        times.add(t)
                        diffs.add(sum.toDouble() / px.size)
                    }
                    prev = px
                }
                t += 200L
            }
        } finally {
            runCatching { mmr.release() }
        }
        return Scores(times, diffs)
    }

    private fun retrieverLuma(mmr: MediaMetadataRetriever, ms: Long): IntArray? {
        val bmp: Bitmap = (if (Build.VERSION.SDK_INT >= 27) {
            mmr.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, GRID_W, GRID_H)
        } else {
            mmr.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        }) ?: return null
        val small = if (bmp.width == GRID_W && bmp.height == GRID_H) bmp else Bitmap.createScaledBitmap(bmp, GRID_W, GRID_H, true)
        val px = IntArray(GRID_W * GRID_H)
        small.getPixels(px, 0, GRID_W, 0, 0, GRID_W, GRID_H)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        return IntArray(px.size) { i ->
            val c = px[i]
            (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
    }

    // ---- Download ----------------------------------------------------------------------------

    internal fun isAllowedPreviewUrl(url: URL): Boolean {
        if (url.protocol != "https" || url.userInfo != null || (url.port != -1 && url.port != 443)) return false
        val host = url.host.lowercase(Locale.ROOT).trimEnd('.')
        return listOf(
            "capcutvod.com", "capcut.com", "capcutstatic.com", "byteoversea.com",
            "tiktokcdn.com", "tiktokcdn-us.com", "ibytedtos.com", "ibyteimg.com",
        ).any { domain -> host == domain || host.endsWith(".$domain") }
    }

    private fun download(cacheDir: File, raw: String): File {
        var current = raw
        var conn: HttpURLConnection? = null
        val out = File.createTempFile("tpl_preview_", ".mp4", cacheDir)
        try {
            repeat(5) {
                val url = URL(current)
                require(isAllowedPreviewUrl(url)) {
                    "Alamat preview di luar CDN CapCut ditolak."
                }
                conn?.disconnect()
                val next = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 12000
                    readTimeout = 20000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                }
                conn = next
                val code = next.responseCode
                if (code in 300..399) {
                    val loc = next.getHeaderField("Location") ?: error("Redirect preview tanpa tujuan.")
                    current = URL(url, loc).toString()
                    return@repeat
                }
                require(code in 200..299) { "Preview template tidak bisa diunduh (HTTP $code)." }
                var total = 0L
                next.inputStream.use { input ->
                    out.outputStream().use { os ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_BYTES) { "Preview template terlalu besar." }
                            os.write(buf, 0, n)
                        }
                    }
                }
                return out
            }
            error("Terlalu banyak redirect dari CDN preview CapCut.")
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }
}
