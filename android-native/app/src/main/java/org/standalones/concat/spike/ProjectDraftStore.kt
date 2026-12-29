package org.standalones.concat.spike

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.TransitionCut
import uniffi.concat_mobile.VideoInfo

/**
 * Persists the open project timeline on disk (`last_draft.json`) so drafts survive
 * process death and reopen with real clips, edits, audio tracks, and thumbnails.
 */
internal object ProjectDraftStore {
    private const val FILE_NAME = "last_draft.json"

    @Synchronized
    fun save(filesDir: File, project: EditProject) {
        val file = File(filesDir, FILE_NAME)
        if (project.clips.isEmpty()) {
            file.delete()
            return
        }
        runCatching {
            val doc = JSONObject()
                .put(
                    "video",
                    JSONObject()
                        .put("w", project.video.width.toInt())
                        .put("h", project.video.height.toInt())
                        .put("fps", project.video.fps),
                )
                .put("effects", JSONArray(project.effects))
                .put("speedPreset", project.speedPreset)
                .put("coverImagePath", project.coverImagePath)
                .put(
                    "clips",
                    JSONArray().apply {
                        for (c in project.clips) {
                            put(
                                JSONObject()
                                    .put("id", c.id)
                                    .put("name", c.name)
                                    .put("lane", c.lane.toInt())
                                    .put("start", c.start)
                                    .put("duration", c.duration)
                                    .put("sourcePath", c.sourcePath)
                                    .put("sourceOffset", c.sourceOffset)
                                    .put("sourceDuration", c.sourceDuration)
                                    .put("speedPreset", c.speedPreset)
                                    .put("playbackRate", c.playbackRate)
                                    .put("volume", c.volume)
                                    .put("reversed", c.reversed)
                                    .put("frozen", c.frozen)
                                    .put("opacity", c.opacity)
                                    .put("mirror", c.mirror)
                                    .put("crop", c.crop)
                                    .put("mask", c.mask)
                                    .put("blend", c.blend)
                                    .put("fadeIn", c.fadeIn)
                                    .put("fadeOut", c.fadeOut)
                                    .put("animation", c.animation)
                                    .put("adjust", c.adjust)
                                    .put("filterName", c.filterName)
                                    .put("stabilize", c.stabilize)
                                    .put("denoise", c.denoise)
                                    .put("voice", c.voice)
                                    .put("chroma", c.chroma)
                                    .put("extracted", c.extracted)
                                    .put("brightness", c.brightness.toDouble())
                                    .put("contrast", c.contrast.toDouble())
                                    .put("saturation", c.saturation.toDouble())
                                    .put("rotationDeg", c.rotationDeg)
                                    .put("pitchPreserve", c.pitchPreserve)
                                    .put("frozenSourceSec", c.frozenSourceSec)
                                    .put("filterIntensity", c.filterIntensity.toDouble())
                                    .put("exposure", c.exposure.toDouble())
                                    .put("temperature", c.temperature.toDouble())
                                    .put("tint", c.tint.toDouble())
                                    .put("highlights", c.highlights.toDouble())
                                    .put("shadows", c.shadows.toDouble())
                                    .put("sharpen", c.sharpen.toDouble())
                                    .put("vignette", c.vignette.toDouble())
                                    .put("fade", c.fade.toDouble())
                                    .put("posX", c.posX)
                                    .put("posY", c.posY)
                                    .put("zoom", c.zoom)
                                    .put("angle", c.angle)
                                    .put("animInSec", c.animInSec)
                                    .put("animOutSec", c.animOutSec)
                                    .put("animIn", c.animIn)
                                    .put("animOut", c.animOut)
                                    .put("animCombo", c.animCombo)
                                    .put(
                                        "speedCurve",
                                        JSONArray().apply {
                                            for ((x, y) in c.speedCurve) {
                                                put(JSONArray().put(x).put(y))
                                            }
                                        },
                                    )
                            )
                        }
                    },
                )
                .put(
                    "texts",
                    JSONArray().apply {
                        for (t in project.texts) {
                            put(
                                JSONObject()
                                    .put("id", t.id)
                                    .put("text", t.text)
                                    .put("stylePreset", t.stylePreset)
                                    .put("startSec", t.startSec)
                                    .put("durationSec", t.durationSec)
                                    .put("inSec", t.inSec)
                                    .put("outSec", t.outSec)
                                    .put("colorArgb", t.colorArgb)
                                    .put("x", t.x)
                                    .put("y", t.y)
                                    .put("scale", t.scale)
                                    .put("rotation", t.rotation)
                                    .put("font", t.font)
                                    .put("strokeColor", t.strokeColor)
                                    .put("strokeWidth", t.strokeWidth.toDouble())
                                    .put("shadow", t.shadow.toDouble())
                                    .put("backgroundColor", t.backgroundColor)
                                    .put("animation", t.animation)
                            )
                        }
                    },
                )
                .put(
                    "audios",
                    JSONArray().apply {
                        for (a in project.audios) {
                            put(
                                JSONObject()
                                    .put("id", a.id)
                                    .put("sourcePath", a.sourcePath)
                                    .put("start", a.start)
                                    .put("duration", a.duration)
                                    .put("sourceOffset", a.sourceOffset)
                                    .put("volume", a.volume)
                                    .put("fadeIn", a.fadeIn)
                                    .put("fadeOut", a.fadeOut)
                                    .put("playbackRate", a.playbackRate)
                                    .put("pitchPreserve", a.pitchPreserve)
                            )
                        }
                    },
                )
                .put(
                    "transitions",
                    JSONArray().apply {
                        for (tr in project.transitions) {
                            put(
                                JSONObject()
                                    .put("id", tr.id)
                                    .put("atSec", tr.atSec)
                                    .put("duration", tr.duration)
                                    .put("outgoingId", tr.outgoingId)
                                    .put("incomingId", tr.incomingId)
                                    .put("type", tr.type)
                            )
                        }
                    },
                )
            val tmpFile = File(filesDir, "$FILE_NAME.tmp")
            tmpFile.writeText(doc.toString())
            if (!tmpFile.renameTo(file)) {
                file.writeText(doc.toString())
                tmpFile.delete()
            }
        }
    }

    @Synchronized
    fun load(filesDir: File): EditProject? {
        val file = File(filesDir, FILE_NAME)
        if (!file.isFile) return null
        return runCatching {
            val doc = JSONObject(file.readText())
            val vObj = doc.optJSONObject("video")
            val video = VideoInfo(
                width = (vObj?.optInt("w", 1080) ?: 1080).coerceAtLeast(2).toUInt(),
                height = (vObj?.optInt("h", 1920) ?: 1920).coerceAtLeast(2).toUInt(),
                fps = vObj?.optDouble("fps", 60.0) ?: 60.0,
            )
            val effectsArr = doc.optJSONArray("effects") ?: JSONArray()
            val effects = (0 until effectsArr.length()).mapNotNull { effectsArr.optString(it).takeIf { s -> s.isNotBlank() } }

            val clipsArr = doc.optJSONArray("clips") ?: JSONArray()
            val clips = ArrayList<ClipView>()
            for (i in 0 until clipsArr.length()) {
                val o = clipsArr.optJSONObject(i) ?: continue
                val sourcePath = o.optString("sourcePath")
                if (sourcePath.isBlank() || !File(sourcePath).isFile) continue
                clips.add(
                    ClipView(
                        id = o.optString("id"),
                        name = o.optString("name", "Klip"),
                        lane = o.optInt("lane", 0).coerceAtLeast(0).toUInt(),
                        start = o.optDouble("start", 0.0),
                        duration = o.optDouble("duration", 1.0).coerceAtLeast(0.1),
                        sourcePath = sourcePath,
                        sourceOffset = o.optDouble("sourceOffset", 0.0).coerceAtLeast(0.0),
                        sourceDuration = o.optDouble("sourceDuration", 0.0).coerceAtLeast(0.0),
                        speedPreset = o.optString("speedPreset", "Normal"),
                        playbackRate = o.optDouble("playbackRate", 1.0).coerceIn(0.25, 4.0),
                        volume = o.optDouble("volume", 1.0).coerceIn(0.0, 2.0),
                        reversed = o.optBoolean("reversed", false),
                        frozen = o.optBoolean("frozen", false),
                        opacity = o.optDouble("opacity", 1.0).coerceIn(0.05, 1.0),
                        mirror = o.optString("mirror", ""),
                        crop = o.optString("crop", ""),
                        mask = o.optString("mask", ""),
                        blend = o.optString("blend", ""),
                        fadeIn = o.optDouble("fadeIn", 0.0).coerceAtLeast(0.0),
                        fadeOut = o.optDouble("fadeOut", 0.0).coerceAtLeast(0.0),
                        animation = o.optString("animation", ""),
                        adjust = o.optString("adjust", ""),
                        filterName = o.optString("filterName", ""),
                        stabilize = o.optBoolean("stabilize", false),
                        denoise = o.optBoolean("denoise", false),
                        voice = o.optString("voice", ""),
                        chroma = o.optString("chroma", ""),
                        extracted = o.optBoolean("extracted", false),
                        brightness = o.optDouble("brightness", 0.0).toFloat(),
                        contrast = o.optDouble("contrast", 0.0).toFloat(),
                        saturation = o.optDouble("saturation", 0.0).toFloat(),
                        rotationDeg = o.optInt("rotationDeg", 0),
                        pitchPreserve = o.optBoolean("pitchPreserve", true),
                        frozenSourceSec = o.optDouble("frozenSourceSec", -1.0),
                        filterIntensity = o.optDouble("filterIntensity", 1.0).toFloat(),
                        exposure = o.optDouble("exposure", 0.0).toFloat(),
                        temperature = o.optDouble("temperature", 0.0).toFloat(),
                        tint = o.optDouble("tint", 0.0).toFloat(),
                        highlights = o.optDouble("highlights", 0.0).toFloat(),
                        shadows = o.optDouble("shadows", 0.0).toFloat(),
                        sharpen = o.optDouble("sharpen", 0.0).toFloat(),
                        vignette = o.optDouble("vignette", 0.0).toFloat(),
                        fade = o.optDouble("fade", 0.0).toFloat(),
                        posX = o.optDouble("posX", 0.0),
                        posY = o.optDouble("posY", 0.0),
                        zoom = o.optDouble("zoom", 1.0),
                        angle = o.optDouble("angle", 0.0),
                        animInSec = o.optDouble("animInSec", 0.5),
                        animOutSec = o.optDouble("animOutSec", 0.5),
                        animIn = o.optString("animIn", ""),
                        animOut = o.optString("animOut", ""),
                        animCombo = o.optString("animCombo", ""),
                        speedCurve = o.optJSONArray("speedCurve")?.let { sc ->
                            (0 until sc.length()).mapNotNull { idx ->
                                val pt = sc.optJSONArray(idx) ?: return@mapNotNull null
                                if (pt.length() >= 2) pt.optDouble(0) to pt.optDouble(1) else null
                            }
                        } ?: emptyList(),
                    )
                )
            }
            if (clips.isEmpty()) return null

            val textsArr = doc.optJSONArray("texts") ?: JSONArray()
            val texts = (0 until textsArr.length()).mapNotNull { i ->
                val o = textsArr.optJSONObject(i) ?: return@mapNotNull null
                val text = o.optString("text")
                if (text.isBlank()) return@mapNotNull null
                TextOverlayItem(
                    id = o.optString("id", "txt_${i + 1}"),
                    text = text,
                    stylePreset = o.optString("stylePreset", "Bold"),
                    startSec = o.optDouble("startSec", 0.0).coerceAtLeast(0.0),
                    durationSec = o.optDouble("durationSec", 2.0).coerceAtLeast(0.2),
                    inSec = o.optDouble("inSec", 0.0).coerceAtLeast(0.0),
                    outSec = o.optDouble("outSec", 0.0).coerceAtLeast(0.0),
                    colorArgb = o.optInt("colorArgb", 0xFFFFFFFF.toInt()),
                    x = o.optDouble("x", 0.5),
                    y = o.optDouble("y", 0.86),
                    scale = o.optDouble("scale", 1.0),
                    rotation = o.optDouble("rotation", 0.0),
                    font = o.optString("font", "sans"),
                    strokeColor = o.optInt("strokeColor", 0xFF000000.toInt()),
                    strokeWidth = o.optDouble("strokeWidth", 0.0).toFloat(),
                    shadow = o.optDouble("shadow", 0.0).toFloat(),
                    backgroundColor = o.optInt("backgroundColor", 0),
                    animation = o.optString("animation", ""),
                )
            }

            val audiosArr = doc.optJSONArray("audios") ?: JSONArray()
            val audios = (0 until audiosArr.length()).mapNotNull { i ->
                val o = audiosArr.optJSONObject(i) ?: return@mapNotNull null
                val sourcePath = o.optString("sourcePath")
                if (sourcePath.isBlank() || !File(sourcePath).isFile) return@mapNotNull null
                AudioItem(
                    id = o.optString("id", "aud_${i + 1}"),
                    sourcePath = sourcePath,
                    start = o.optDouble("start", 0.0).coerceAtLeast(0.0),
                    duration = o.optDouble("duration", 1.0).coerceAtLeast(0.1),
                    sourceOffset = o.optDouble("sourceOffset", 0.0).coerceAtLeast(0.0),
                    volume = o.optDouble("volume", 1.0).coerceIn(0.0, 2.0),
                    fadeIn = o.optDouble("fadeIn", 0.0).coerceAtLeast(0.0),
                    fadeOut = o.optDouble("fadeOut", 0.0).coerceAtLeast(0.0),
                    playbackRate = o.optDouble("playbackRate", 1.0).coerceIn(0.25, 4.0),
                    pitchPreserve = o.optBoolean("pitchPreserve", true),
                )
            }

            val transArr = doc.optJSONArray("transitions") ?: JSONArray()
            val transitions = (0 until transArr.length()).mapNotNull { i ->
                val o = transArr.optJSONObject(i) ?: return@mapNotNull null
                TransitionCut(
                    id = o.optString("id", "tr_${i + 1}"),
                    atSec = o.optDouble("atSec", 0.0),
                    duration = o.optDouble("duration", 0.5).coerceAtLeast(0.1),
                    outgoingId = o.optString("outgoingId").takeIf(String::isNotBlank),
                    incomingId = o.optString("incomingId").takeIf(String::isNotBlank),
                    type = o.optString("type", "dissolve"),
                )
            }

            EditProject(
                clips = clips,
                texts = texts,
                effects = effects,
                video = video,
                watermark = false,
                audios = audios,
                transitions = transitions,
                speedPreset = doc.optString("speedPreset", "Normal"),
                coverImagePath = doc.optString("coverImagePath", "").takeIf { it.isNotBlank() && File(it).isFile }.orEmpty(),
            )
        }.getOrNull()
    }

    fun clear(filesDir: File) {
        runCatching { File(filesDir, FILE_NAME).delete() }
    }

    fun loadFirstClipThumbnail(clips: List<ClipView>, customCoverPath: String = ""): ImageBitmap? {
        if (customCoverPath.isNotBlank()) {
            val coverFile = File(customCoverPath)
            if (coverFile.isFile) {
                runCatching { PhotoProcessor.decodeBitmap(coverFile, maxDim = 240).asImageBitmap() }
                    .getOrNull()?.let { return it }
            }
        }
        val lead = clips.sortedBy { it.start }.firstOrNull() ?: return null
        val file = File(lead.sourcePath)
        if (!file.isFile) return null
        if (MediaKind.isPhoto(lead.sourcePath)) return FrameCache.loadPhoto(lead.sourcePath, 240)?.asImageBitmap()
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val us = (lead.sourceOffset * 1_000_000.0).toLong().coerceAtLeast(0L)
            val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)
            } else {
                retriever.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                    val maxDim = maxOf(full.width, full.height).coerceAtLeast(1)
                    if (maxDim > 240) {
                        val s = 240.0 / maxDim
                        val scaled = Bitmap.createScaledBitmap(full, (full.width * s).toInt().coerceAtLeast(1), (full.height * s).toInt().coerceAtLeast(1), true)
                        if (scaled !== full) full.recycle()
                        scaled
                    } else {
                        full
                    }
                }
            }
            bmp?.asImageBitmap()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun extractFrameToPng(clip: ClipView, atTimelineSec: Double, dest: File): File? {
        val src = File(clip.sourcePath)
        if (!src.isFile) return null
        if (MediaKind.isPhoto(clip.sourcePath)) {
            val photo = FrameCache.loadPhoto(clip.sourcePath, 1080) ?: return null
            dest.parentFile?.mkdirs()
            dest.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 95, it) }
            return dest.takeIf { it.isFile && it.length() > 128L }
        }
        val local = (atTimelineSec - clip.start).coerceIn(0.0, clip.duration)
        val sourceTimeUs = ((clip.sourceOffset + local * clip.playbackRate) * 1_000_000.0).toLong().coerceAtLeast(0L)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(src.absolutePath)
            val bmp = retriever.getFrameAtTime(sourceTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            dest.parentFile?.mkdirs()
            dest.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            bmp.recycle()
            dest.takeIf { it.isFile && it.length() > 128L }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
