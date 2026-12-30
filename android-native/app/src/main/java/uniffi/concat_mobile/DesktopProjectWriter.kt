package uniffi.concat_mobile

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

/**
 * Writes the phone's edit as a real Concat desktop project folder:
 *
 *   <name>/concat.json   the desktop document (concat-project, version 1, flat lane layout)
 *   <name>/media/       copies of every source clip, referenced as "media/<file>"
 *
 * Open concat.json in Concat on the desktop; the files are found by the desktop's own "missing
 * media" dialog by pointing it at this folder's media/ directory. Plain cuts, per-clip speed,
 * volume, fades, opacity and text overlays are carried; phone-only features are not written
 * rather than invented.
 */
internal object DesktopProjectWriter {
    private class Probe(
        val width: Int,
        val height: Int,
        val durationSec: Double,
        val fps: Double,
        val hasAudio: Boolean,
    )

    fun write(
        root: File,
        projectName: String,
        clips: List<ClipView>,
        texts: List<TextOverlayItem>,
        video: VideoInfo,
        audios: List<AudioItem> = emptyList(),
    ): File {
        val safeName = safeName(projectName)
        val dir = File(root, safeName)
        val mediaDir = File(dir, "media").apply { mkdirs() }
        val usedNames = HashSet<String>()
        // Each source is copied beside the document.
        val doc = document(safeName, clips, texts, video, audios) { src ->
            var fileName = src.name
            var suffix = 2
            while (!usedNames.add(fileName)) fileName = "${suffix++}_${src.name}"
            val copy = File(mediaDir, fileName)
            if (!copy.isFile || copy.length() != src.length()) src.copyTo(copy, overwrite = true)
            "media/$fileName"
        }
        File(dir, "concat.json").writeText(doc.toString(2))
        return dir
    }

    private fun safeName(name: String) =
        name.trim().ifEmpty { "Proyek CipCit" }.replace(Regex("[^A-Za-z0-9 _-]+"), "-").trim()

    /** The desktop document. [place] says what each source file is called inside it. */
    fun document(
        projectName: String,
        clips: List<ClipView>,
        texts: List<TextOverlayItem>,
        video: VideoInfo,
        audios: List<AudioItem>,
        place: (File) -> String,
    ): JSONObject {
        val ordered = clips.sortedBy { it.start }.filter { File(it.sourcePath).isFile }
        val orderedAudios = audios.sortedBy { it.start }.filter { File(it.sourcePath).isFile }
        require(ordered.isNotEmpty()) { "Tidak ada klip dengan sumber yang bisa dibaca." }
        val safeName = safeName(projectName)

        // One media item per distinct source file.
        val mediaIds = LinkedHashMap<String, String>()
        val mediaJson = JSONArray()
        var firstFps = 0.0
        fun addMediaSource(sourcePath: String, kind: String) {
            if (mediaIds.containsKey(sourcePath)) return
            val src = File(sourcePath)
            val path = place(src)
            val fileName = path.substringAfterLast('/')
            val probe = probe(src)
            if (kind == "video" && firstFps == 0.0) firstFps = probe.fps
            val id = "m${mediaIds.size + 1}"
            mediaIds[sourcePath] = id
            mediaJson.put(
                JSONObject()
                    .put("id", id)
                    .put("path", path)
                    .put("name", fileName)
                    .put("duration", probe.durationSec)
                    .put("kind", kind)
                    .put("width", probe.width)
                    .put("height", probe.height)
                    .put("frameRate", probe.fps)
                    .put("hasAudio", if (kind == "audio") true else probe.hasAudio),
            )
        }
        for (clip in ordered) addMediaSource(clip.sourcePath, if (MediaKind.isPhoto(clip.sourcePath)) "image" else "video")
        for (audio in orderedAudios) addMediaSource(audio.sourcePath, "audio")

        val tracks = JSONArray()
            .put(JSONObject().put("id", "v1").put("visible", true).put("muted", false))
        if (orderedAudios.isNotEmpty()) tracks.put(JSONObject().put("id", "a1").put("visible", true).put("muted", false))
        if (texts.isNotEmpty()) tracks.put(JSONObject().put("id", "t1").put("visible", true).put("muted", false))

        val clipsJson = JSONArray()
        for ((i, c) in ordered.withIndex()) {
            clipsJson.put(
                JSONObject()
                    .put("id", "c${i + 1}")
                    .put("trackId", "v1")
                    .put("mediaId", mediaIds.getValue(c.sourcePath))
                    .put("name", c.name)
                    .put("kind", if (MediaKind.isPhoto(c.sourcePath)) "image" else "video")
                    .put("start", c.start)
                    .put("duration", c.duration)
                    .put("sourceStart", c.sourceOffset)
                    .put("volume", c.volume)
                    .put("speed", c.playbackRate)
                    .put("fadeIn", c.fadeIn)
                    .put("fadeOut", c.fadeOut)
                    .put("opacity", c.opacity),
            )
        }
        for ((i, a) in orderedAudios.withIndex()) {
            clipsJson.put(
                JSONObject()
                    .put("id", "a${i + 1}")
                    .put("trackId", "a1")
                    .put("mediaId", mediaIds.getValue(a.sourcePath))
                    .put("name", File(a.sourcePath).name)
                    .put("kind", "audio")
                    .put("start", a.start)
                    .put("duration", a.duration)
                    .put("sourceStart", a.sourceOffset)
                    .put("speed", a.playbackRate)
                    .put("preservePitch", a.pitchPreserve)
                    .put("volume", a.volume)
                    .put("fadeIn", a.fadeIn)
                    .put("fadeOut", a.fadeOut),
            )
        }
        for ((i, t) in texts.withIndex()) {
            val hexColor = "#%06X".format(0xFFFFFF and t.colorArgb)
            clipsJson.put(
                JSONObject()
                    .put("id", "x${i + 1}")
                    .put("trackId", "t1")
                    .put("mediaId", "")
                    .put("name", t.text)
                    .put("kind", "text")
                    .put("start", t.startSec)
                    .put("duration", t.durationSec)
                    .put("text", JSONObject().put("content", t.text).put("color", hexColor).put("fontWeight", 700)),
            )
        }

        val (rateNum, rateDen) = rateFraction(firstFps)
        val doc = JSONObject()
            .put("concat", "0.2.8")
            .put("version", 1)
            .put("name", safeName)
            .put("media", mediaJson)
            .put("tracks", tracks)
            .put("clips", clipsJson)
            .put(
                "video",
                JSONObject()
                    .put("width", video.width.toInt())
                    .put("height", video.height.toInt())
                    .put("rateNum", rateNum)
                    .put("rateDen", rateDen),
            )
        return doc
    }

    private fun rateFraction(fps: Double): Pair<Long, Long> {
        val f = if (fps in 1.0..240.0) fps else 30.0
        return when {
            abs(f - 23.976) < 0.02 -> 24000L to 1001L
            abs(f - 29.97) < 0.02 -> 30000L to 1001L
            abs(f - 59.94) < 0.02 -> 60000L to 1001L
            else -> f.roundToLong() to 1L
        }
    }

    private fun probe(file: File): Probe {
        if (MediaKind.isPhoto(file.name)) {
            val (w, h) = requireNotNull(FrameCache.photoSize(file.absolutePath)) { "Foto tidak terbaca: ${file.name}" }
            return Probe(w, h, 0.0, 0.0, false)
        }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            return Probe(w, h, durMs / 1000.0, frameRate(file, r), hasAudio)
        } finally {
            runCatching { r.release() }
        }
    }

    private fun frameRate(file: File, r: MediaMetadataRetriever): Double {
        val frames = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toDoubleOrNull()
        val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull()
        if (frames != null && durMs != null && durMs > 0) {
            val v = frames * 1000.0 / durMs
            if (v in 1.0..240.0) return (v * 100).roundToInt() / 100.0
        }
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true && f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    return f.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
                }
            }
            30.0
        } catch (_: Exception) {
            30.0
        } finally {
            runCatching { ex.release() }
        }
    }
}
