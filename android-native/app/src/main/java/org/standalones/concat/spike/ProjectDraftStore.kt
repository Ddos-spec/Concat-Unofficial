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
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.SavedTimeline
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.Timelines
import uniffi.concat_mobile.TransitionCut
import uniffi.concat_mobile.VideoInfo

/** One saved project as the home list shows it. */
internal data class ProjectSummary(
    val id: String,
    val name: String,
    val updatedAt: Long,
    val durationSec: Double,
    val clipCount: Int,
    val lead: ClipView?,
    val coverPath: String,
)

/**
 * The project library on disk: one JSON file per project, so timelines survive process death and
 * reopen with real clips, edits, audio tracks, and thumbnails. `drafts/current` names the project
 * the editor has open.
 */
internal object ProjectDraftStore {
    /** The project kept by earlier versions of the app, which held only one. */
    const val FIRST_ID = "last"
    private const val FIRST_FILE = "last_draft.json"
    private const val FOLDER = "drafts"
    private const val CURRENT_FILE = "current"
    private val idPattern = Regex("[A-Za-z0-9_-]+")

    private fun fileFor(filesDir: File, id: String): File {
        require(id.matches(idPattern)) { "Nama proyek tidak sah." }
        return if (id == FIRST_ID) File(filesDir, FIRST_FILE) else File(File(filesDir, FOLDER), "$id.json")
    }

    fun newId(): String = "p${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(8)}"

    @Synchronized
    fun currentId(filesDir: File): String =
        runCatching { File(File(filesDir, FOLDER), CURRENT_FILE).readText().trim() }.getOrNull()
            ?.takeIf { it.matches(idPattern) } ?: FIRST_ID

    @Synchronized
    fun setCurrent(filesDir: File, id: String) {
        runCatching { write(File(File(filesDir, FOLDER), CURRENT_FILE), id) }
    }

    /** Whether any of its timelines holds a clip. */
    private fun hasClips(project: EditProject): Boolean =
        project.clips.isNotEmpty() || project.timelines.any { it.project.clips.isNotEmpty() }

    /** The clips a project is known by: the open timeline's, or another's when that one is empty. */
    private fun shownClips(project: EditProject): List<ClipView> =
        project.clips.ifEmpty {
            project.timelines.sortedBy { it.render.isNotEmpty() }
                .firstOrNull { it.project.clips.isNotEmpty() }?.project?.clips.orEmpty()
        }

    /** A project without clips has nothing to reopen, so saving it removes its file. */
    @Synchronized
    fun save(
        filesDir: File,
        project: EditProject,
        id: String = currentId(filesDir),
        now: Long = System.currentTimeMillis(),
    ) {
        val file = fileFor(filesDir, id)
        if (!hasClips(project)) {
            file.delete()
            return
        }
        runCatching {
            val old = readDoc(file)
            val doc = encode(project)
            // Opening a project saves it back unchanged; that must not move it up the list.
            if (old != null) {
                val content = JSONObject(old.toString()).apply { remove("name"); remove("updatedAt") }
                if (content.toString() == doc.toString()) return
            }
            val name = old?.optString("name").orEmpty().ifBlank { defaultName(project) }
            write(file, doc.put("name", name).put("updatedAt", now).toString())
        }
    }

    @Synchronized
    fun load(filesDir: File, id: String = currentId(filesDir)): EditProject? =
        readDoc(fileFor(filesDir, id))?.let(::decode)

    /** The media files a saved project refers to that are no longer there. */
    @Synchronized
    fun missing(filesDir: File, id: String): List<String> {
        val doc = readDoc(fileFor(filesDir, id)) ?: return emptyList()
        return sourceEntries(doc).map { it.optString("sourcePath") }.filter { it.isNotBlank() && !File(it).isFile }.distinct()
    }

    /** Points every use of the file [from] in a saved project at [to]. */
    @Synchronized
    fun relink(filesDir: File, id: String, from: String, to: String) {
        val file = fileFor(filesDir, id)
        val doc = readDoc(file) ?: return
        sourceEntries(doc).filter { it.optString("sourcePath") == from }.forEach { it.put("sourcePath", to) }
        // A compound clip is known by the file it plays.
        if (doc.optString("openRender") == from) doc.put("openRender", to)
        timelineDocs(doc).filter { it.optString("render") == from }.forEach { it.put("render", to) }
        write(file, doc.toString())
    }

    private fun objects(doc: JSONObject, key: String): List<JSONObject> {
        val list = doc.optJSONArray(key)
        return (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it) }
    }

    private fun timelineDocs(doc: JSONObject): List<JSONObject> = objects(doc, "timelines")

    /** Every clip and sound of every timeline in a stored project. */
    internal fun sourceEntries(doc: JSONObject): List<JSONObject> =
        objects(doc, "clips") + objects(doc, "audios") +
            timelineDocs(doc).flatMap { line -> line.optJSONObject("content")?.let(::sourceEntries).orEmpty() }

    /** Every project that can still be opened, the most recently changed first. */
    @Synchronized
    fun list(filesDir: File): List<ProjectSummary> {
        val saved = File(filesDir, FOLDER).listFiles().orEmpty()
            .filter { it.name.endsWith(".json") && it.name.removeSuffix(".json").matches(idPattern) }
            .map { it.name.removeSuffix(".json") to it }
        return (listOf(FIRST_ID to File(filesDir, FIRST_FILE)) + saved).mapNotNull { (id, file) ->
            val doc = readDoc(file) ?: return@mapNotNull null
            val project = decode(doc) ?: return@mapNotNull null
            val clips = shownClips(project)
            ProjectSummary(
                id = id,
                name = doc.optString("name").ifBlank { defaultName(project) },
                updatedAt = doc.optLong("updatedAt", file.lastModified()),
                durationSec = TimelineOps.duration(clips),
                clipCount = clips.size,
                lead = TimelineOps.mainClips(clips).firstOrNull(),
                coverPath = project.coverImagePath,
            )
        }.sortedByDescending { it.updatedAt }
    }

    @Synchronized
    fun rename(filesDir: File, id: String, name: String) {
        val trimmed = name.trim().take(80)
        if (trimmed.isEmpty()) return
        val file = fileFor(filesDir, id)
        val doc = readDoc(file) ?: return
        runCatching { write(file, doc.put("name", trimmed).toString()) }
    }

    /** A copy of the project under a new id, sharing the same media files; null if it cannot be read. */
    @Synchronized
    fun duplicate(filesDir: File, id: String, now: Long = System.currentTimeMillis()): String? {
        val doc = readDoc(fileFor(filesDir, id)) ?: return null
        val copy = newId()
        val name = doc.optString("name").ifBlank { "Proyek" }
        return runCatching {
            write(fileFor(filesDir, copy), doc.put("name", "$name (salinan)").put("updatedAt", now).toString())
            copy
        }.getOrNull()
    }

    /** Removes the project only; its media may be used by another one. */
    @Synchronized
    fun delete(filesDir: File, id: String) {
        fileFor(filesDir, id).delete()
    }

    private fun defaultName(project: EditProject): String =
        TimelineOps.mainClips(shownClips(project)).firstOrNull()?.name.orEmpty()
            // Imported files carry a random prefix that means nothing to the user.
            .replaceFirst(Regex("^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}_"), "")
            .substringBeforeLast('.')
            .ifBlank { "Proyek" }

    private fun readDoc(file: File): JSONObject? =
        if (file.isFile) runCatching { JSONObject(file.readText()) }.getOrNull() else null

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private fun keyArray(values: List<Pair<Double, Double>>): JSONArray =
        JSONArray().also { array -> values.forEach { (time, value) -> array.put(JSONArray().put(time).put(value)) } }

    private fun keyList(array: JSONArray?): List<Pair<Double, Double>> {
        if (array == null) return emptyList()
        return List(array.length()) { i ->
            val key = array.getJSONArray(i)
            key.getDouble(0) to key.getDouble(1)
        }
    }

    /** The draft as it is stored, for a project file. */
    internal fun toJson(project: EditProject): JSONObject = encode(project)

    internal fun fromJson(doc: JSONObject): EditProject? = decode(doc)

    private fun encode(project: EditProject): JSONObject {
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
            .put("markers", JSONArray().apply { project.markers.forEach { put(it) } })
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
                                .put("background", c.background)
                                .put("motionX", keyArray(c.motionX))
                                .put("motionY", keyArray(c.motionY))
                                .put("motionScale", keyArray(c.motionScale))
                                .put("motionRotation", keyArray(c.motionRotation))
                                .put("motionOpacity", keyArray(c.motionOpacity))
                                .put("motionVolume", keyArray(c.motionVolume))
                                .put("motionEase", c.motionEase)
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
                                .put("off", c.off)
                                .put("curves", c.curves)
                                .put("hsl", c.hsl)
                                .put("cutout", c.cutout)
                                .put("bodyFx", c.bodyFx)
                                .put("focusX", keyArray(c.focusX))
                                .put("focusY", keyArray(c.focusY))
                                .put("reframeW", c.reframeW)
                                .put("reframeH", c.reframeH)
                                .put("smooth", c.smooth)
                                .put("light", c.light)
                                .put("deflicker", keyArray(c.deflicker))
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
                                .put("curve", t.curve.toDouble())
                                .put("glow", t.glow.toDouble())
                                .put("glowColor", t.glowColor)
                                .put("behind", t.behind)
                                .put("original", t.original)
                                .put("trackX", keyArray(t.trackX))
                                .put("trackY", keyArray(t.trackY))
                                .put("wordStarts", JSONArray().apply { t.wordStarts.forEach { put(it) } })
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
                                .put("voice", a.voice)
                                .put("volumeKeys", keyArray(a.volumeKeys))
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
        // Only when there is something to say, so a project with one timeline is stored as before.
        if (project.timelineId != Timelines.FIRST) doc.put("timelineId", project.timelineId)
        if (project.timelineName.isNotEmpty()) doc.put("timelineName", project.timelineName)
        if (project.openRender.isNotEmpty()) doc.put("openRender", project.openRender)
        if (project.laneFlags.isNotEmpty()) doc.put("laneFlags", JSONArray(project.laneFlags.sorted()))
        if (project.timelines.isNotEmpty()) {
            doc.put(
                "timelines",
                JSONArray().apply {
                    for (line in project.timelines) {
                        put(
                            JSONObject()
                                .put("id", line.id)
                                .put("name", line.name)
                                .put("render", line.render)
                                .put("content", encode(line.project)),
                        )
                    }
                },
            )
        }
        return doc
    }

    private fun decode(doc: JSONObject): EditProject? = content(doc)?.takeIf(::hasClips)

    /** One timeline of a stored project, which may be empty. */
    private fun content(doc: JSONObject): EditProject? {
        return runCatching {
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
                        background = o.optString("background", ""),
                        motionX = keyList(o.optJSONArray("motionX")),
                        motionY = keyList(o.optJSONArray("motionY")),
                        motionScale = keyList(o.optJSONArray("motionScale")),
                        motionRotation = keyList(o.optJSONArray("motionRotation")),
                        motionOpacity = keyList(o.optJSONArray("motionOpacity")),
                        motionVolume = keyList(o.optJSONArray("motionVolume")),
                        motionEase = o.optString("motionEase", "").takeIf { EditOps.isEase(it) }.orEmpty(),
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
                        off = o.optBoolean("off", false),
                        curves = o.optString("curves", ""),
                        hsl = o.optString("hsl", ""),
                        cutout = o.optString("cutout", ""),
                        bodyFx = o.optString("bodyFx", ""),
                        focusX = keyList(o.optJSONArray("focusX")),
                        focusY = keyList(o.optJSONArray("focusY")),
                        reframeW = o.optDouble("reframeW", 1.0),
                        reframeH = o.optDouble("reframeH", 1.0),
                        smooth = o.optBoolean("smooth", false),
                        light = o.optString("light", ""),
                        deflicker = keyList(o.optJSONArray("deflicker")),
                        speedCurve = o.optJSONArray("speedCurve")?.let { sc ->
                            (0 until sc.length()).mapNotNull { idx ->
                                val pt = sc.optJSONArray(idx) ?: return@mapNotNull null
                                if (pt.length() >= 2) pt.optDouble(0) to pt.optDouble(1) else null
                            }
                        } ?: emptyList(),
                    )
                )
            }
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
                    curve = o.optDouble("curve", 0.0).toFloat(),
                    glow = o.optDouble("glow", 0.0).toFloat(),
                    glowColor = o.optInt("glowColor", 0),
                    behind = o.optBoolean("behind", false),
                    original = o.optString("original", ""),
                    trackX = keyList(o.optJSONArray("trackX")),
                    trackY = keyList(o.optJSONArray("trackY")),
                    wordStarts = o.optJSONArray("wordStarts")
                        ?.let { times -> (0 until times.length()).map { times.optDouble(it, 0.0) } }
                        .orEmpty(),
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
                    voice = o.optString("voice", ""),
                    volumeKeys = keyList(o.optJSONArray("volumeKeys")).map { it.first to it.second.coerceIn(0.0, 2.0) },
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
                markers = doc.optJSONArray("markers")?.let { list ->
                    (0 until list.length()).map { list.optDouble(it, -1.0) }.filter { it >= 0.0 }
                }.orEmpty(),
                timelineId = doc.optString("timelineId").ifBlank { Timelines.FIRST },
                timelineName = doc.optString("timelineName"),
                openRender = doc.optString("openRender"),
                laneFlags = doc.optJSONArray("laneFlags")?.let { list ->
                    (0 until list.length()).map { list.optString(it) }.toSet()
                }.orEmpty(),
                timelines = timelineDocs(doc).mapNotNull { line ->
                    val inner = line.optJSONObject("content")?.let(::content) ?: return@mapNotNull null
                    SavedTimeline(line.optString("id"), line.optString("name"), inner, line.optString("render"))
                },
            )
        }.getOrNull()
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
