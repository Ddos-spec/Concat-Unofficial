package uniffi.concat_mobile

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

data class ClipView(
    var id: String,
    var name: String,
    var lane: UInt,
    var start: Double,
    var duration: Double,
    var sourcePath: String = "",
    var sourceOffset: Double = 0.0,
    var speedPreset: String = "Normal",
    var playbackRate: Double = 1.0,
    var volume: Double = 1.0,
    var reversed: Boolean = false,
    var frozen: Boolean = false,
    var opacity: Double = 1.0,
    var mirror: String = "",
    var crop: String = "",
    /** Empty fills the canvas with the picture; see [CanvasBackground] for the other values. */
    var background: String = "",
    var mask: String = "",
    var blend: String = "",
    var fadeIn: Double = 0.0,
    var fadeOut: Double = 0.0,
    var animation: String = "",
    var adjust: String = "",
    var filterName: String = "",
    var stabilize: Boolean = false,
    var denoise: Boolean = false,
    var voice: String = "",
    var chroma: String = "",
    var extracted: Boolean = false,
    var speedCurve: List<Pair<Double, Double>> = emptyList(),
    var motionX: List<Pair<Double, Double>> = emptyList(),
    var motionY: List<Pair<Double, Double>> = emptyList(),
    var motionScale: List<Pair<Double, Double>> = emptyList(),
    var motionRotation: List<Pair<Double, Double>> = emptyList(),
    var motionOpacity: List<Pair<Double, Double>> = emptyList(),
    var motionVolume: List<Pair<Double, Double>> = emptyList(),
    /** How picture keyframes are approached: a key of [EditOps.easings]. Volume stays linear. */
    var motionEase: String = "",
    var sourceDuration: Double = 0.0,
    var brightness: Float = 0f,
    var contrast: Float = 0f,
    var saturation: Float = 0f,
    var rotationDeg: Int = 0,
    var pitchPreserve: Boolean = true,
    var frozenSourceSec: Double = -1.0,
    /** User placement on the canvas: centre offset as a fraction of width/height, then scale and degrees clockwise. */
    var posX: Double = 0.0,
    var posY: Double = 0.0,
    var zoom: Double = 1.0,
    var angle: Double = 0.0,
    var filterIntensity: Float = 1f,
    /** Extra grading sliders; see [ColorGrade]. */
    var exposure: Float = 0f,
    var temperature: Float = 0f,
    var tint: Float = 0f,
    var highlights: Float = 0f,
    var shadows: Float = 0f,
    var sharpen: Float = 0f,
    var vignette: Float = 0f,
    var fade: Float = 0f,
    /** In / Out / Combo motion keys from [ClipMotion]. */
    var animIn: String = "",
    var animInSec: Double = 0.5,
    var animOut: String = "",
    var animOutSec: Double = 0.5,
    var animCombo: String = "",
    /** A deactivated clip keeps its place on the timeline but is neither seen nor heard. */
    var off: Boolean = false,
    /** Tone curves and colour wheels, and per-hue adjustments; see [ColorTools]. */
    var curves: String = "",
    var hsl: String = "",
    /** [PersonCutout.KEY] keeps only the people in the picture. */
    var cutout: String = "",
    /** An effect following the people in the picture; see [BodyFx]. */
    var bodyFx: String = "",
    /** Auto reframe: where the window is centred, as (clip seconds, share of the cropped picture). */
    var focusX: List<Pair<Double, Double>> = emptyList(),
    var focusY: List<Pair<Double, Double>> = emptyList(),
    /** The window's size as a share of the cropped picture. */
    var reframeW: Double = 1.0,
    var reframeH: Double = 1.0,
    /** Slow motion makes the frames in between instead of holding each one. */
    var smooth: Boolean = false,
    /** A [Lamp] placed in the picture, or "". */
    var light: String = "",
    /** Flicker correction: (source second, gain); see [Flicker]. */
    var deflicker: List<Pair<Double, Double>> = emptyList(),
)

data class VideoInfo(
    var width: UInt,
    var height: UInt,
    var fps: Double,
)

data class Stats(
    var renderer: String,
    var frames: ULong,
    var lastDecodeMs: Double,
    var lastDrawMs: Double,
    var playFps: Double,
    var lateFrames: ULong,
    var lastScrubMs: Double,
    var meanScrubMs: Double,
    var maxScrubMs: Double,
    var scrubs: ULong,
    var audioPeak: Double,
    var lastError: String,
)

data class TemplateSlot(
    val index: Int,
    val durationSec: Double,
    var assignedFile: File? = null,
    var assignedName: String = "",
)

data class CapCutTemplateMeta(
    val id: String,
    val title: String,
    val author: String,
    val usageText: String,
    val ratio: String,
    val totalDurationSec: Double,
    val slotDurations: List<Double>,
    val speedPreset: String,
    val beatSync: String,
    val effects: List<String>,
    val previewVideoUrl: String = "",
    val segmentCount: Int = slotDurations.size,
    val likeCount: Long = -1L,
    val previewAudioFile: File? = null,
)

data class TextOverlayItem(
    val id: String,
    var text: String,
    var stylePreset: String,
    var startSec: Double,
    var durationSec: Double,
    var inSec: Double = 0.0,
    var outSec: Double = 0.0,
    var colorArgb: Int = 0xFFFFFFFF.toInt(),
    /** Caption centre as a fraction of the canvas. Stickers keep x/y/scale in their preset. */
    var x: Double = 0.5,
    var y: Double = 0.86,
    var scale: Double = 1.0,
    var rotation: Double = 0.0,
    var font: String = "sans",
    var strokeColor: Int = 0xFF000000.toInt(),
    var strokeWidth: Float = 0f,
    var shadow: Float = 0f,
    var backgroundColor: Int = 0,
    var animation: String = "",
    /** When each word of a transcribed caption begins, in seconds from [startSec]. */
    var wordStarts: List<Double> = emptyList(),
    /** How far the lines bend: 1 arches them over half a circle, -1 smiles them. */
    var curve: Float = 0f,
    var glow: Float = 0f,
    /** Zero glows in the text's own colour. */
    var glowColor: Int = 0,
    /** The people in the main picture stand in front of this text. */
    var behind: Boolean = false,
    /** Where a tracked text stands, as (seconds from [startSec], share of the canvas). */
    var trackX: List<Pair<Double, Double>> = emptyList(),
    var trackY: List<Pair<Double, Double>> = emptyList(),
    /** What the text said before a translation was added under it; see [Bilingual]. */
    var original: String = "",
)

class Engine(private val storageDir: String, context: android.content.Context? = null) {
    init {
        context?.assets?.let {
            ConcatCatalog.usePackSounds(it)
            PackArt.use(it)
        }
        context?.filesDir?.let {
            PackArt.useImported(java.io.File(it, "luts"))
            PackArt.useImportedFonts(java.io.File(it, "user-fonts"))
        }
    }

    private val clipList = mutableListOf<ClipView>()
    private val textList = mutableListOf<TextOverlayItem>()
    private val audioList = mutableListOf<AudioItem>()
    private val transitionList = mutableListOf<TransitionCut>()
    private var markerList: List<Double> = emptyList()
    private var timelineId = Timelines.FIRST
    private var timelineName = ""
    private var openRender = ""
    private var laneFlags: Set<String> = emptySet()
    private var lockRefused = false
    private var otherTimelines: List<SavedTimeline> = emptyList()
    private val activeEffects = mutableSetOf<String>()
    private var videoInfo = VideoInfo(1080u, 1920u, 60.0)
    private var currentPos = 0.0
    private var playingState = false
    private var currentSpeedPreset = "Normal"
    private var faceSmoothness = 0.0
    private var coverImagePath = ""
    private var brandKit = BrandKit("CipCit", 0xE85D04)
    private var surfaceRef: Surface? = null
    private val videoPreview = context?.let { VideoPreviewPlayer(it) }
    private var activePlayerPath: String = ""
    private var lastPlayerSyncMs: Long = 0L
    private val audioPlayers = HashMap<String, Pair<String, MediaPlayer>>()
    private var lastTickMs = 0L
    private var frameCounter = 0UL
    private var scrubCounter = 0UL
    private var lastScrubLatency = 2.4
    private val undoStack = ArrayDeque<EditProject>()
    private val redoStack = ArrayDeque<EditProject>()

    init {
        File(storageDir, "projects").mkdirs()
        File(storageDir, "templates").mkdirs()
    }

    fun projectPath(): String = File(storageDir, "projects/CapCut_Pro_1to1").absolutePath

    @Synchronized
    fun exportProject(): EditProject = snapshot()

    @Synchronized
    fun loadProject(project: EditProject) {
        pause()
        undoStack.clear()
        redoStack.clear()
        adopt(project, restoring = true)
        lockRefused = false
        currentPos = 0.0
        syncPlayerToPosition(0.0, forceSeek = true)
    }

    @Synchronized
    fun clearProject() {
        pause()
        pushUndo()
        clipList.clear()
        textList.clear()
        audioList.clear()
        transitionList.clear()
        markerList = emptyList()
        timelineId = Timelines.FIRST
        timelineName = ""
        openRender = ""
        otherTimelines = emptyList()
        laneFlags = emptySet()
        activeEffects.clear()
        currentSpeedPreset = "Normal"
        faceSmoothness = 0.0
        currentPos = 0.0
        runCatching {
            videoPreview?.update(null, emptyList(), 0L, 1f, 1f, false, true)
            activePlayerPath = ""
            releaseAllAudioPlayers()
        }
        coverImagePath = ""
    }

    private fun releaseAllAudioPlayers() {
        audioPlayers.values.forEach { (_, p) -> runCatching { p.stop(); p.reset(); p.release() } }
        audioPlayers.clear()
    }

    private fun pushUndo() {
        undoStack.addLast(snapshot())
        while (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
    }

    @Synchronized
    fun pushUndoCheckpoint() {
        pushUndo()
    }

    @Synchronized
    fun undo(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        pause()
        redoStack.addLast(snapshot())
        adopt(prev, restoring = true)
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return true
    }

    @Synchronized
    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        pause()
        undoStack.addLast(snapshot())
        adopt(next, restoring = true)
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return true
    }

    @Synchronized
    fun canUndo(): Boolean = undoStack.isNotEmpty()

    @Synchronized
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    private fun snapshot(): EditProject = EditProject(
        clips = clipList.map { it.copy() },
        texts = textList.map { it.copy() },
        effects = activeEffects.toList(),
        video = videoInfo.copy(),
        audios = audioList.map { it.copy() },
        transitions = transitionList.map { it.copy() },
        speedPreset = currentSpeedPreset,
        coverImagePath = coverImagePath,
        markers = markerList,
        timelineId = timelineId,
        timelineName = timelineName,
        openRender = openRender,
        timelines = otherTimelines,
        laneFlags = laneFlags,
    )

    /** Takes [project] as the open one. A change to a locked row is refused unless it is being [restoring]d. */
    private fun adopt(project: EditProject, restoring: Boolean = false) {
        if (!restoring && laneFlags.isNotEmpty() && Lanes.breaksLock(snapshot(), project)) {
            lockRefused = true
            return
        }
        clipList.clear()
        clipList.addAll(project.clips)
        textList.clear()
        textList.addAll(project.texts)
        audioList.clear()
        audioList.addAll(project.audios)
        transitionList.clear()
        transitionList.addAll(project.transitions)
        activeEffects.clear()
        activeEffects.addAll(project.effects)
        videoInfo = project.video.copy()
        currentSpeedPreset = project.speedPreset.ifBlank { "Normal" }
        coverImagePath = project.coverImagePath
        markerList = project.markers
        timelineId = project.timelineId
        timelineName = project.timelineName
        openRender = project.openRender
        otherTimelines = project.timelines
        laneFlags = project.laneFlags
        val smoothTag = activeEffects.firstOrNull { it.startsWith("SkinSmooth:") }
        faceSmoothness = smoothTag?.let { EffectStrength.of(it) * 100.0 } ?: 0.0
    }

    /** True once after a change was refused because its row is locked. */
    @Synchronized
    fun takeLockNotice(): Boolean = lockRefused.also { lockRefused = false }

    private fun refusedByLock(row: String): Boolean =
        Lanes.has(laneFlags, row, Lanes.LOCK).also { if (it) lockRefused = true }

    @Synchronized
    fun currentSpeedPresetName(): String = currentSpeedPreset

    @Synchronized
    fun faceSmoothValue(): Double = faceSmoothness

    @Synchronized
    fun projectCoverPath(): String = coverImagePath

    @Synchronized
    fun setProjectCoverPath(path: String) {
        pushUndo()
        coverImagePath = path
    }

    fun clipHasAudio(clipId: String? = null): Boolean {
        val path = synchronized(this) {
            val clip = (clipId?.let { id -> clipList.firstOrNull { it.id == id } }) ?: clipAt(currentPos)
            clip?.sourcePath
        } ?: return false
        return HardwareExporter.hasAudioTrack(path)
    }

    @Synchronized
    fun addTransition(atSec: Double, duration: Double) {
        pushUndo()
        adopt(EditOps.addTransition(snapshot(), atSec, duration))
    }

    @Synchronized
    internal fun crossfadeDuration(outgoingId: String, incomingId: String): Double? {
        val boundary = EditOps.transitionBoundaries(clipList).firstOrNull {
            it.outgoing.id == outgoingId && it.incoming.id == incomingId
        } ?: return null
        return EditOps.transitionAt(snapshot(), boundary)?.duration
    }

    @Synchronized
    internal fun setCrossfade(outgoingId: String, incomingId: String, duration: Double?) {
        val before = snapshot()
        val after = EditOps.setCrossfade(before, outgoingId, incomingId, duration)
        if (before.transitions == after.transitions) return
        pushUndo()
        adopt(after)
    }

    @Synchronized
    fun addTimedText(text: String, start: Double, duration: Double, inSec: Double, outSec: Double) {
        pushUndo()
        val added = EditOps.addText(snapshot(), text, start, duration, "Bold")
        adopt(EditOps.setTextWindow(added, added.texts.last().id, inSec, outSec))
    }

    @Synchronized
    internal fun addCaptionBatch(clip: ClipView, captions: List<Triple<Double, Double, String>>) {
        check(clipList.any { it == clip }) { "Klip berubah selama pemrosesan. Buat subtitle lagi." }
        var edited = snapshot()
        for ((start, end, text) in captions) {
            val from = start.coerceIn(0.0, clip.duration)
            val to = end.coerceIn(from, clip.duration)
            if (text.isNotBlank() && to - from >= 0.1) {
                edited = EditOps.addText(edited, text, clip.start + from, to - from, "Bold")
            }
        }
        check(edited.texts.size > textList.size) { "Ucapan tidak terdeteksi pada klip ini." }
        pushUndo()
        adopt(edited)
    }

    /** The spoken translation of [clip] laid under it, as one step to undo. */
    @Synchronized
    internal fun addDub(clip: ClipView, path: String, duration: Double, keep: Double) {
        check(clipList.any { it == clip }) { "Klip berubah selama pemrosesan. Alihkan suara lagi." }
        val edited = EditOps.dubbed(snapshot(), clip.id, path, duration, keep)
        pushUndo()
        adopt(edited)
    }

    /** Lyrics heard in [audio]; the lines' times are seconds into the part of the file it plays. */
    @Synchronized
    internal fun addLyrics(audio: AudioItem, lines: List<CaptionLine>, karaoke: Boolean): Int {
        check(audioList.any { it == audio }) { "Musik berubah selama pemrosesan. Buat lirik lagi." }
        var edited = snapshot()
        for (line in EditOps.onTimeline(lines, audio)) {
            edited = EditOps.addText(edited, line.text, line.start, line.end - line.start, "Bold")
            if (karaoke) {
                val added = edited.texts.last().copy(animation = "KARAOKE", wordStarts = line.wordStarts)
                edited = edited.copy(texts = edited.texts.dropLast(1) + added)
            }
        }
        val count = edited.texts.size - textList.size
        check(count > 0) { "Tidak ada kata yang terdengar di musik ini." }
        pushUndo()
        adopt(edited)
        return count
    }

    /** Captions read from a subtitle file, at their own timeline times. Returns how many were added. */
    @Synchronized
    internal fun addSubtitles(lines: List<CaptionLine>): Int {
        require(lines.isNotEmpty()) { "Tidak ada subtitle di berkas itu." }
        require(lines.size <= 2000) { "Subtitle terlalu banyak (maksimal 2000 baris)." }
        var edited = snapshot()
        for (line in lines) edited = EditOps.addText(edited, line.text, line.start, line.end - line.start, "Bold")
        pushUndo()
        adopt(edited)
        return lines.size
    }

    /** Captions that light up word by word as they are spoken. */
    @Synchronized
    internal fun addKaraokeCaptions(clip: ClipView, lines: List<CaptionLine>) {
        check(clipList.any { it == clip }) { "Klip berubah selama pemrosesan. Buat subtitle lagi." }
        var edited = snapshot()
        for (line in lines) {
            val from = line.start.coerceIn(0.0, clip.duration)
            val to = line.end.coerceIn(from, clip.duration)
            if (line.text.isBlank() || to - from < 0.1) continue
            edited = EditOps.addText(edited, line.text, clip.start + from, to - from, "Bold")
            val added = edited.texts.last().copy(animation = "KARAOKE", wordStarts = line.wordStarts)
            edited = edited.copy(texts = edited.texts.dropLast(1) + added)
        }
        check(edited.texts.size > textList.size) { "Ucapan tidak terdeteksi pada klip ini." }
        pushUndo()
        adopt(edited)
    }

    /** Cut stretches out of a clip (seconds from its start) and close the gaps. Returns the seconds removed. */
    @Synchronized
    internal fun cutClipRanges(clip: ClipView, ranges: List<Pair<Double, Double>>): Double {
        check(clipList.any { it == clip }) { "Klip berubah selama pemrosesan. Coba lagi." }
        val before = snapshot()
        val edited = TimelineOps.removeRanges(before, clip.id, ranges)
        val removed = before.clips.sumOf { it.duration } - edited.clips.sumOf { it.duration }
        if (removed <= 0.0) return 0.0
        pushUndo()
        adopt(edited)
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return removed
    }

    @Synchronized
    fun tuneAudio(audioId: String, volume: Double, fadeIn: Double, fadeOut: Double, recordUndo: Boolean = true) {
        if (recordUndo) pushUndo()
        val volumed = EditOps.setAudioVolume(snapshot(), audioId, volume)
        adopt(EditOps.setAudioFade(volumed, audioId, fadeIn, fadeOut))
        syncPlayerToPosition(currentPos, forceSeek = false)
    }

    @Synchronized
    fun clips(): List<ClipView> = clipList.map { it.copy() }

    /** Whether the project holds anything, the open timeline or another one. */
    @Synchronized
    fun holdsWork(): Boolean = clipList.isNotEmpty() || otherTimelines.isNotEmpty()

    @Synchronized
    fun brand(): BrandKit = brandKit

    @Synchronized
    fun setBrand(name: String, accent: Int) {
        brandKit = BrandKit(name.ifBlank { "CipCit" }, accent)
    }

    @Synchronized
    fun makeVideoFromPrompt(prompt: String): List<ClipView> {
        if (refusedByLock(Lanes.MAIN) || refusedByLock(Lanes.TEXT)) return clips()
        pushUndo()
        val file = File(storageDir, "prompt-${System.currentTimeMillis()}.mp4")
        PromptVideo.render(prompt, file)
        clipList.clear()
        textList.clear()
        clipList.add(
            ClipView(
                id = "clip_${clipList.size + 1}",
                name = file.name,
                lane = 0u,
                start = duration(),
                duration = PromptVideo.durationSec(prompt),
                sourcePath = file.absolutePath,
                sourceOffset = 0.0,
                sourceDuration = PromptVideo.durationSec(prompt),
                playbackRate = 1.0,
            )
        )
        return clips()
    }

    @Synchronized
    fun applyLut(name: String): List<String> {
        require(name in ConcatCatalog.luts) { "LUT tidak ada." }
        pushUndo()
        val tag = "LUT $name"
        if (activeEffects.contains(tag)) activeEffects.remove(tag)
        else adopt(EditOps.setEffect(snapshot(), tag))
        syncPlayerToPosition(currentPos, forceSeek = false)
        return activeEffectsList()
    }

    @Synchronized
    fun addSticker(name: String): List<TextOverlayItem> {
        val asset = StickerAsset.entries.firstOrNull { it.title == name } ?: error("Stiker tidak ada.")
        return setSticker(null, StickerPlacement(asset), currentPos, 2.0)
    }

    @Synchronized
    internal fun setSticker(
        stickerId: String?,
        placement: StickerPlacement,
        requestedStart: Double,
        requestedDuration: Double,
        animation: String = "",
    ): List<TextOverlayItem> {
        val end = duration()
        require(end > 0.0) { "Tambahkan video untuk memakai stiker." }
        require(animation in StickerMotion.options) { "Animasi stiker tidak dikenal." }
        val before = snapshot()
        val existing = stickerId?.let { id ->
            before.texts.firstOrNull { it.id == id && it.stickerPlacement != null } ?: error("Stiker tidak ditemukan.")
        }
        val start = existing?.startSec ?: requestedStart.coerceIn(0.0, (end - 0.2).coerceAtLeast(0.0))
        val available = end - start
        require(available > 0.0 && requestedDuration.isFinite() && requestedDuration > 0.0) {
            "Stiker harus berada di dalam durasi video."
        }
        val length = requestedDuration.coerceAtMost(available)
        val preset = placement.encode()
        require(StickerPlacement.decode(preset) != null) { "Posisi atau ukuran stiker tidak valid." }
        val after = if (existing == null) {
            val added = EditOps.addText(before, placement.title, start, length, preset)
            added.copy(texts = added.texts.dropLast(1) + added.texts.last().copy(animation = animation))
        } else {
            before.copy(texts = before.texts.map {
                if (it.id != existing.id) it
                else it.copy(text = placement.title, stylePreset = preset, durationSec = length, animation = animation)
            })
        }
        if (before.texts == after.texts) return texts()
        pushUndo()
        adopt(after)
        return texts()
    }

    @Synchronized
    fun writeSfx(name: String): File {
        val extension = if (ConcatCatalog.isPackSound(name)) "ogg" else "wav"
        val file = File(storageDir, "${fileSafe(name)}-${System.currentTimeMillis()}.$extension")
        return ConcatCatalog.writeSfx(name, file)
    }

    /**
     * Writes the edit as a real Concat desktop project folder (concat.json + media/), under the
     * app's projects directory. Returns the folder.
     */
    fun saveDesktopProject(): File {
        val root = File(storageDir, "projects").apply { mkdirs() }
        val snap = synchronized(this) { snapshot() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        return DesktopProjectWriter.write(root, "CipCit $stamp", snap.clips, snap.texts.filterNot { it.isAdjust }, snap.video, snap.audios)
    }

    private fun fileSafe(value: String) = value.lowercase().replace(Regex("[^a-z0-9]+"), "-")

    @Synchronized
    fun placeClip(path: String, durationSec: Double) {
        pushUndo()
        val existingIds = clipList.mapTo(HashSet()) { it.id }
        var n = clipList.size + 1
        var id = "clip_$n"
        while (!existingIds.add(id)) {
            n++
            id = "clip_${System.nanoTime()}_$n"
        }
        clipList.add(
            ClipView(
                id = id,
                name = File(path).name,
                lane = 0u,
                start = duration(),
                duration = durationSec,
                sourcePath = path,
                sourceOffset = 0.0,
                sourceDuration = durationSec,
                playbackRate = 1.0,
            )
        )
    }

    @Synchronized
    fun texts(): List<TextOverlayItem> = textList.map { it.copy() }

    @Synchronized
    fun audios(): List<AudioItem> = audioList.map { it.copy() }

    @Synchronized
    internal fun installDenoisedAudio(expected: DenoiseClipSpec, file: File) {
        require(file.isFile && file.length() > 44L) { "File audio bersih belum lengkap." }
        val changed = EditOps.installDenoisedAudio(snapshot(), expected, file.absolutePath)
        pause()
        pushUndo()
        adopt(changed)
        syncPlayerToPosition(currentPos, forceSeek = true)
    }

    fun addAudioFile(path: String, startSec: Double = Double.NaN): List<AudioItem> {
        val file = File(path)
        require(file.exists()) { "Audio tidak ditemukan: $path" }
        val durSec = probeAudioDurationSec(file)
        return synchronized(this) {
            val anchor = if (startSec.isNaN()) currentPos.coerceAtLeast(0.0) else startSec.coerceAtLeast(0.0)
            pushUndo()
            adopt(EditOps.addAudioTrack(snapshot(), file.absolutePath, durSec, anchor))
            syncPlayerToPosition(currentPos, forceSeek = false)
            audios()
        }
    }

    @Synchronized
    fun deleteAudio(audioId: String): List<AudioItem> {
        pushUndo()
        adopt(EditOps.deleteAudio(snapshot(), audioId))
        syncPlayerToPosition(currentPos, forceSeek = false)
        return audios()
    }

    @Synchronized
    fun activeEffectsList(): List<String> = activeEffects.toList()

    @Synchronized
    fun video(): VideoInfo = videoInfo.copy()

    @Synchronized
    fun duration(): Double = TimelineOps.duration(clipList)

    /** Apply a pure project change as one undo step (when asked), then redraw the preview. */
    @Synchronized
    internal fun edit(recordUndo: Boolean = true, change: (EditProject) -> EditProject) {
        val before = snapshot()
        val after = change(before)
        if (after == before) return
        if (Lanes.breaksLock(before, after)) {
            lockRefused = true
            return
        }
        if (recordUndo) pushUndo()
        adopt(after)
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = false)
    }

    /** Add a video or photo as a picture-in-picture layer at [atSec]; returns the new clip id. */
    fun addOverlay(path: String, atSec: Double): String {
        val file = File(path)
        require(file.isFile) { "Media tidak ditemukan." }
        val photo = MediaKind.isPhoto(path)
        val length = if (photo) {
            requireNotNull(FrameCache.photoSize(path)) { "Foto tidak terbaca." }
            MediaKind.DEFAULT_PHOTO_SEC
        } else {
            probeVideoFile(file).third
        }
        val id = "overlay_${SystemClock.elapsedRealtime()}_${System.nanoTime() % 100000}"
        val clip = ClipView(
            id = id,
            name = file.name.substringAfter('_'),
            lane = 1u,
            start = 0.0,
            duration = length,
            sourcePath = file.absolutePath,
            sourceOffset = 0.0,
            sourceDuration = if (photo) 0.0 else length,
            speedPreset = "Normal",
        )
        edit { TimelineOps.addOverlay(it, clip, atSec) }
        return id
    }

    /** Swap the media of one clip, keeping its timing and look. */
    fun replaceClip(clipId: String, path: String): List<ClipView> {
        val file = File(path)
        require(file.isFile) { "Media tidak ditemukan." }
        val sourceSec = if (MediaKind.isPhoto(path)) {
            requireNotNull(FrameCache.photoSize(path)) { "Foto tidak terbaca." }
            0.0
        } else {
            probeVideoFile(file).third
        }
        edit { TimelineOps.replace(it, clipId, file.absolutePath, file.name, sourceSec) }
        return clips()
    }

    @Synchronized
    fun position(): Double {
        if (playingState) {
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastTickMs) / 1000.0
            lastTickMs = now
            val total = duration()
            if (total > 0.05) {
                val activeClip = clipAt(currentPos)
                // Advance timeline playhead at 1.0x real time so external audio tracks remain synchronized.
                currentPos += dt
                frameCounter += 1UL
                if (currentPos >= total) {
                    currentPos = 0.0
                    lastPlayerSyncMs = now
                    syncPlayerToPosition(0.0, forceSeek = true)
                } else if (now - lastPlayerSyncMs >= 80L || activeClip?.sourcePath != activePlayerPath) {
                    lastPlayerSyncMs = now
                    syncPlayerToPosition(currentPos, forceSeek = false)
                }
            } else {
                pause()
            }
        }
        return currentPos
    }

    @Synchronized
    fun isPlaying(): Boolean = playingState

    @Synchronized
    fun play() {
        val total = duration()
        if (total <= 0.01) return
        if (currentPos >= total - 0.02) {
            currentPos = 0.0
        }
        lastTickMs = SystemClock.elapsedRealtime()
        playingState = true
        syncPlayerToPosition(currentPos, forceSeek = true)

    }

    @Synchronized
    fun pause() {
        playingState = false
        syncPlayerToPosition(currentPos, forceSeek = false)
        releaseAllAudioPlayers()
    }

    @Synchronized
    fun seek(seconds: Double) {
        val t0 = SystemClock.elapsedRealtime()
        val total = max(duration(), 0.0)
        currentPos = seconds.coerceIn(0.0, total)
        scrubCounter += 1UL
        syncPlayerToPosition(currentPos, forceSeek = true)
        lastScrubLatency = max(1.2, (SystemClock.elapsedRealtime() - t0).toDouble())
    }

    @Synchronized
    fun attachSurface(window: ULong, width: UInt, height: UInt, mode: String): String {
        return "android: Media3 video preview + Transformer ($mode)"
    }

    @Synchronized
    fun bindAndroidSurface(surface: Surface?, width: Int = 0, height: Int = 0) {
        surfaceRef = surface
        videoPreview?.bind(surface, width, height)
        if (surface != null && clipList.isNotEmpty()) {
            syncPlayerToPosition(currentPos, forceSeek = true)
        }
    }

    @Synchronized
    fun detachSurface(expected: Surface? = null) {
        if (expected != null && surfaceRef !== expected) return
        videoPreview?.bind(null)
        surfaceRef = null
    }

    @Synchronized
    fun stats(): Stats {
        val audioPeak = if (playingState) 1.0 else 0.0
        return Stats(
            renderer = "android: Media3 video preview + Hardware Transformer",
            frames = frameCounter,
            lastDecodeMs = 0.0,
            lastDrawMs = 0.0,
            playFps = if (playingState) videoInfo.fps else 0.0,
            lateFrames = 0UL,
            lastScrubMs = lastScrubLatency,
            meanScrubMs = lastScrubLatency,
            maxScrubMs = lastScrubLatency,
            scrubs = scrubCounter,
            audioPeak = audioPeak,
            lastError = videoPreview?.error.orEmpty(),
        )
    }

    @Synchronized
    fun resetStats() {
        frameCounter = 0UL
        scrubCounter = 0UL
    }

    fun importVideo(path: String): List<ClipView> {
        val file = File(path)
        require(file.exists()) { "File does not exist: $path" }
        val photo = MediaKind.isPhoto(path)
        val meta = if (photo) {
            val (w, h) = requireNotNull(FrameCache.photoSize(path)) { "Foto tidak terbaca: ${file.name}" }
            // Camera photos are far larger than any canvas; keep the aspect, cap the long side.
            val scale = min(1.0, 1920.0 / max(w, h))
            Triple((w * scale).toInt() / 2 * 2, (h * scale).toInt() / 2 * 2, MediaKind.DEFAULT_PHOTO_SEC)
        } else {
            probeVideoFile(file)
        }
        return synchronized(this) {
            pushUndo()
            if (clipList.isEmpty() && meta.first > 0 && meta.second > 0) {
                videoInfo = VideoInfo(meta.first.toUInt(), meta.second.toUInt(), 60.0)
            }
            val startAt = duration()
            val clipDur = max(0.5, meta.third)
            val id = "clip_${SystemClock.elapsedRealtime()}_${clipList.size + 1}"
            clipList.add(
                ClipView(
                    id = id,
                    name = file.name,
                    lane = 0u,
                    start = startAt,
                    duration = clipDur,
                    sourcePath = file.absolutePath,
                    sourceOffset = 0.0,
                    sourceDuration = if (photo) 0.0 else clipDur,
                    speedPreset = if (photo) "Normal" else currentSpeedPreset,
                )
            )
            if (clipList.size == 1) {
                currentPos = 0.0
                syncPlayerToPosition(0.0, forceSeek = true)
            }
            clips()
        }
    }

    /**
     * Imports multiple clips into exact CapCut "Cut Same" template slot durations!
     */
    fun applyTemplateSlots(
        template: CapCutTemplateMeta,
        slots: List<TemplateSlot>,
    ): List<ClipView> {
        val normalizedRatio = EditOps.normalizeAspectRatio(template.ratio)
        require(template.slotDurations.isNotEmpty() && slots.size == template.slotDurations.size) {
            "Jumlah slot tidak sesuai dengan template."
        }
        require(slots.indices.all { slots[it].index == it + 1 }) { "Urutan slot template tidak valid." }
        val effectiveDurations = mutableListOf<Double>()
        val staged = slots.mapIndexed { i, slot ->
            val dur = template.slotDurations[i]
            require(dur.isFinite() && dur > 0 && slot.durationSec.isFinite() && slot.durationSec > 0) {
                "Durasi slot ${i + 1} tidak valid."
            }
            val file = requireNotNull(slot.assignedFile) { "Pilih video untuk slot ${i + 1}." }
            require(file.isFile && file.canRead()) { "Video slot ${i + 1} tidak dapat dibaca." }
            val retriever = MediaMetadataRetriever()
            val sourceDuration = try {
                retriever.setDataSource(file.absolutePath)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                require(width != null && width > 0 && height != null && height > 0 && ms != null && ms > 0) {
                    "Video slot ${i + 1} tidak valid."
                }
                ms / 1000.0
            } finally {
                runCatching { retriever.release() }
            }
            val targetDur = min(dur, sourceDuration).coerceAtLeast(0.1)
            effectiveDurations.add(targetDur)
            SlotMedia(file.absolutePath, file.name, sourceDuration)
        }
        var project = EditOps.applyTemplate(effectiveDurations, staged, normalizedRatio)
        template.effects.forEach { project = EditOps.setEffect(project, it) }
        val audioFile = template.previewAudioFile
        val probedAudioDur = if (audioFile != null && audioFile.isFile) {
            min(project.clips.maxOfOrNull { it.start + it.duration } ?: 0.0, probeAudioDurationSec(audioFile))
        } else 0.0
        if (audioFile != null && audioFile.isFile && probedAudioDur > 0.2) {
            project = EditOps.addAudioTrack(project, audioFile.absolutePath, probedAudioDur, 0.0)
        }
        return synchronized(this) {
            pushUndo()
            pause()
            adopt(project, restoring = true)
            currentSpeedPreset = template.speedPreset
            currentPos = 0.0
            syncPlayerToPosition(0.0, forceSeek = true)
            clips()
        }
    }

    /**
     * Parses a CapCut `draft_content.json` structure (microsecond timeranges, ignores is_pro flags).
     */
    @Synchronized
    fun importCapCutDraftJson(jsonText: String, fallbackMediaFile: File?): Int {
        val root = JSONObject(jsonText)
        val materials = root.optJSONObject("materials")
        val videoMap = mutableMapOf<String, String>()
        if (materials != null) {
            val videos = materials.optJSONArray("videos") ?: JSONArray()
            for (i in 0 until videos.length()) {
                val v = videos.getJSONObject(i)
                val id = v.optString("id")
                val path = v.optString("path")
                if (id.isNotEmpty()) videoMap[id] = path
            }
        }
        val tracks = root.optJSONArray("tracks") ?: JSONArray()
        var importedSegments = 0
        var cursor = duration()
        for (t in 0 until tracks.length()) {
            val track = tracks.getJSONObject(t)
            if (track.optString("type") == "video") {
                val segs = track.optJSONArray("segments") ?: continue
                for (s in 0 until segs.length()) {
                    val seg = segs.getJSONObject(s)
                    val targetRange = seg.optJSONObject("target_timerange")
                    val durUs = targetRange?.optLong("duration", 3_000_000L) ?: 3_000_000L
                    val durSec = max(0.4, durUs / 1_000_000.0)
                    val matId = seg.optString("material_id")
                    val candidatePath = videoMap[matId]
                    val resolvedFile = if (!candidatePath.isNullOrEmpty() && File(candidatePath).exists()) {
                        File(candidatePath)
                    } else {
                        fallbackMediaFile
                    }
                    if (resolvedFile != null && resolvedFile.exists()) {
                        clipList.add(
                            ClipView(
                                id = "cc_draft_${System.nanoTime()}_${importedSegments + 1}",
                                name = "CCSeg ${importedSegments + 1} (${"%.1f".format(durSec)}s)",
                                lane = 0u,
                                start = cursor,
                                duration = durSec,
                                sourcePath = resolvedFile.absolutePath,
                                sourceOffset = 0.0,
                                sourceDuration = durSec,
                                speedPreset = currentSpeedPreset,
                            )
                        )
                        cursor += durSec
                        importedSegments++
                    }
                }
            }
        }
        if (importedSegments > 0) {
            currentPos = 0.0
            syncPlayerToPosition(0.0, forceSeek = true)
        }
        return importedSegments
    }

    @Synchronized
    fun splitClipAtPlayhead(targetClipId: String? = null): List<ClipView> {
        val target = (targetClipId?.let { id -> clipList.firstOrNull { it.id == id } })
            ?.takeIf { currentPos > it.start + 0.05 && currentPos < it.start + it.duration - 0.05 }
            ?: clipList.firstOrNull { currentPos > it.start + 0.05 && currentPos < it.start + it.duration - 0.05 }
            ?: return clips()
        // A reversed curve can exceed the stored source span and then clamps at
        // the source start. Splitting such an inconsistent curve would change it.
        if (target.reversed && target.speedCurve.size >= 2 &&
            EditOps.integrateCurve(target.speedCurve, target.duration) > EditOps.sourceSpan(target) + 0.0001) {
            throw IllegalStateException("Kurva kecepatan klip terbalik melebihi durasi sumber. Atur ulang kurva sebelum membagi.")
        }
        pushUndo()
        adopt(EditOps.split(snapshot(), target.id, currentPos))
        return clips()
    }

    @Synchronized
    fun trimClip(clipId: String, sourceIn: Double, sourceOut: Double): List<ClipView> {
        pushUndo()
        adopt(EditOps.trim(snapshot(), clipId, sourceIn, sourceOut))
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return clips()
    }

    @Synchronized
    fun deleteClipAtPlayhead(targetClipId: String? = null): List<ClipView> {
        if (clipList.isEmpty()) return clips()
        val idx = targetClipId?.let { id -> clipList.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
            ?: clipList.indexOfFirst { currentPos >= it.start && currentPos <= it.start + it.duration }
                .let { if (it >= 0) it else clipList.lastIndex }
        if (refusedByLock(Lanes.rowOf(clipList[idx]))) return clips()
        pushUndo()
        clipList.removeAt(idx)
        repackTimeline()
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        if (clipList.isEmpty()) {
            pause()
            coverImagePath = ""
        }
        syncPlayerToPosition(currentPos, forceSeek = true)
        return clips()
    }

    @Synchronized
    fun editTool(tool: String, targetClipId: String? = null): List<ClipView> {
        val clip = (targetClipId?.let { id -> clipList.firstOrNull { it.id == id } })
            ?: clipAt(currentPos)
            ?: clipList.lastOrNull()
            ?: return clips()
        val changed = EditOps.applyTool(snapshot(), clip.id, tool)
        pushUndo()
        adopt(changed)
        syncPlayerToPosition(currentPos, forceSeek = false)
        return clips()
    }

    @Synchronized
    fun duplicateClipAtPlayhead(targetClipId: String? = null): List<ClipView> {
        if (clipList.isEmpty()) return clips()
        val clip = (targetClipId?.let { id -> clipList.firstOrNull { it.id == id } })
            ?: clipAt(currentPos)
            ?: clipList.last()
        pushUndo()
        adopt(EditOps.duplicateClip(snapshot(), clip.id))
        return clips()
    }

    @Synchronized
    fun addTextOverlay(
        text: String,
        stylePreset: String,
        colorArgb: Int = 0xFFFFFFFF.toInt(),
        customDurationSec: Double? = null,
    ): List<TextOverlayItem> {
        val start = currentPos.coerceAtLeast(0.0)
        val dur = customDurationSec?.coerceAtLeast(0.3)
            ?: if (duration() > 0) min(3.0, max(1.5, duration() - start)) else 3.0
        pushUndo()
        adopt(EditOps.addText(snapshot(), text, start, dur, stylePreset, colorArgb))
        return texts()
    }

    @Synchronized
    fun updateTextOverlay(
        textId: String,
        text: String,
        stylePreset: String,
        colorArgb: Int,
        durationSec: Double,
    ): List<TextOverlayItem> {
        pushUndo()
        adopt(EditOps.updateText(snapshot(), textId, text, stylePreset, colorArgb, durationSec))
        return texts()
    }

    @Synchronized
    fun deleteTextOverlay(textId: String): List<TextOverlayItem> {
        pushUndo()
        adopt(EditOps.deleteText(snapshot(), textId))
        return texts()
    }

    @Synchronized
    fun setClipVolume(clipId: String, volume: Double, recordUndo: Boolean = false): List<ClipView> {
        if (recordUndo) pushUndo()
        val clip = clipList.firstOrNull { it.id == clipId }
        adopt(
            if (clip != null && clip.motionVolume.isNotEmpty()) {
                EditOps.setMotionValue(snapshot(), clipId, "volume", currentPos - clip.start, volume)
            } else {
                EditOps.setClipVolume(snapshot(), clipId, volume)
            },
        )
        syncPlayerToPosition(currentPos, forceSeek = false)
        return clips()
    }

    @Synchronized
    fun toggleMuteAllVideo(): Boolean {
        if (clipList.isEmpty()) return false
        pushUndo()
        adopt(EditOps.toggleMuteAllClips(snapshot()))
        syncPlayerToPosition(currentPos, forceSeek = false)
        return allVideoMuted()
    }

    @Synchronized
    fun allVideoMuted(): Boolean = clipList.isNotEmpty() && clipList.all { it.volume <= 0.01 }

    @Synchronized
    fun setClipFilter(clipId: String, filterName: String): List<ClipView> {
        pushUndo()
        adopt(EditOps.setClipFilter(snapshot(), clipId, filterName))
        syncPlayerToPosition(currentPos, forceSeek = false)
        return clips()
    }

    @Synchronized
    internal fun setClipAnimation(clipId: String, preset: ClipAnimationPreset) {
        val before = snapshot()
        val after = EditOps.setClipAnimation(before, clipId, preset)
        if (before.clips == after.clips) return
        pushUndo()
        adopt(after)
    }

    @Synchronized
    fun setClipAdjust(
        clipId: String,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        recordUndo: Boolean = false,
    ): List<ClipView> {
        if (recordUndo) pushUndo()
        adopt(EditOps.setClipAdjust(snapshot(), clipId, brightness, contrast, saturation))
        syncPlayerToPosition(currentPos, forceSeek = false)
        return clips()
    }

    @Synchronized
    fun setClipTransform(clipId: String, mirror: String, rotationDeg: Int): List<ClipView> {
        pushUndo()
        adopt(EditOps.setClipTransform(snapshot(), clipId, mirror, rotationDeg))
        return clips()
    }

    @Synchronized
    fun setClipOpacityFade(
        clipId: String,
        opacity: Double,
        fadeIn: Double,
        fadeOut: Double,
        recordUndo: Boolean = false,
    ): List<ClipView> {
        if (recordUndo) pushUndo()
        val clip = clipList.firstOrNull { it.id == clipId }
        if (clip != null && clip.motionOpacity.isNotEmpty()) {
            // The slider edits the keyframe under the playhead; the fades stay plain values.
            val keyed = EditOps.setMotionValue(snapshot(), clipId, "opacity", currentPos - clip.start, opacity)
            adopt(EditOps.setClipOpacityFade(keyed, clipId, clip.opacity, fadeIn, fadeOut))
        } else {
            adopt(EditOps.setClipOpacityFade(snapshot(), clipId, opacity, fadeIn, fadeOut))
        }
        return clips()
    }

    @Synchronized
    fun setClipMask(clipId: String, mask: String): List<ClipView> {
        pushUndo()
        adopt(EditOps.setClipMask(snapshot(), clipId, mask))
        return clips()
    }

    @Synchronized
    fun toggleFreeze(clipId: String): List<ClipView> {
        pushUndo()
        adopt(EditOps.toggleFreezeAt(snapshot(), clipId, currentPos))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return clips()
    }

    @Synchronized
    fun setClipSpeed(
        clipId: String,
        rate: Double,
        pitchPreserve: Boolean,
        presetLabel: String = "%.2fx".format(rate),
        recordUndo: Boolean = false,
    ): List<ClipView> {
        if (recordUndo) pushUndo()
        currentSpeedPreset = "Normal"
        val withRate = EditOps.setPlaybackRate(snapshot(), clipId, rate, presetLabel)
        adopt(EditOps.setClipPitchPreserve(withRate, clipId, pitchPreserve))
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return clips()
    }

    fun resetAspectToOriginal(): VideoInfo {
        val leadPath = synchronized(this) {
            clipList.minByOrNull { it.start }?.sourcePath
        }
        if (leadPath != null && File(leadPath).isFile) {
            val (w, h) = if (MediaKind.isPhoto(leadPath)) {
                FrameCache.photoSize(leadPath) ?: return synchronized(this) { videoInfo.copy() }
            } else {
                runCatching { probeVideoFile(File(leadPath)) }.getOrNull()?.let { it.first to it.second }
                    ?: return synchronized(this) { videoInfo.copy() }
            }
            return synchronized(this) {
                pushUndo()
                adopt(EditOps.setVideoSize(snapshot(), w, h))
                videoInfo.copy()
            }
        }
        return synchronized(this) { videoInfo.copy() }
    }

    @Synchronized
    fun generateOfflineAutoCaptions(): List<TextOverlayItem> {
        require(clipList.isNotEmpty()) { "Impor video dulu." }
        if (refusedByLock(Lanes.TEXT)) return texts()
        val cues = mutableListOf<TextOverlayItem>()
        for (clip in clipList.filterNot { MediaKind.isPhoto(it.sourcePath) }) {
            val file = File(clip.sourcePath)
            val pcm = if (isWavFile(file)) EditOps.readWav(file) else decodeAudioPcm(file)
            cues += EditOps.captionsFromPcm(pcm.samples, pcm.sampleRate, clip.start, clip.duration, clip.name)
        }
        textList.clear()
        textList.addAll(cues)
        return texts()
    }

    internal data class AutoCutResult(val cuts: Int, val skippedClips: Int)

    /** Decodes outside the Engine lock, then applies only confirmed cuts to the unchanged project. */
    internal fun autoCutScenes(shouldCancel: () -> Boolean): AutoCutResult {
        val before = synchronized(this) { snapshot() }
        require(before.clips.isNotEmpty()) { "Impor video dulu." }
        val eligible = before.clips.filter { !MediaKind.isPhoto(it.sourcePath) && EditOps.canSplitOnMeasuredScenes(it) }
        val measured = eligible.associate { clip ->
            val sourceEnd = clip.sourceOffset + EditOps.sourceSpan(clip)
            clip.id to SceneCutDetector.detect(File(clip.sourcePath), clip.sourceOffset, sourceEnd, shouldCancel)
        }
        val after = EditOps.splitMeasuredScenes(before, measured)
        val cuts = after.clips.size - before.clips.size
        if (cuts > 0) {
            synchronized(this) {
                if (shouldCancel()) throw java.util.concurrent.CancellationException()
                check(snapshot() == before) { "Proyek berubah saat AutoCut berjalan. Coba lagi." }
                pushUndo()
                adopt(after)
                syncPlayerToPosition(currentPos, forceSeek = true)
            }
        }
        return AutoCutResult(cuts, before.clips.size - eligible.size)
    }

    @Synchronized
    fun toggleVisualEffect(effectName: String): List<String> {
        require(effectName.isNotBlank())
        pushUndo()
        adopt(TimelineOps.toggleEffect(snapshot(), effectName))
        // Keep the retouch slider in step when its tag is switched off from the effect grid.
        if (TimelineOps.effectPercent(activeEffects.toList(), "SkinSmooth") == null) faceSmoothness = 0.0
        syncPlayerToPosition(currentPos, forceSeek = false)
        return activeEffectsList()
    }

    @Synchronized
    fun setSpeedPreset(presetName: String): List<ClipView> {
        pushUndo()
        currentSpeedPreset = presetName
        adopt(EditOps.setSpeedPreset(snapshot(), presetName))
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return clips()
    }

    @Synchronized
    fun setClipSpeedPreset(clipId: String, presetName: String): List<ClipView> {
        val changed = EditOps.setClipSpeedPreset(snapshot(), clipId, presetName)
        pushUndo()
        adopt(changed)
        currentPos = currentPos.coerceIn(0.0, max(0.0, duration()))
        syncPlayerToPosition(currentPos, forceSeek = true)
        return clips()
    }

    @Synchronized
    fun setAspectRatio(ratio: String): VideoInfo {
        pushUndo()
        adopt(EditOps.setAspect(snapshot(), ratio))
        return videoInfo.copy()
    }

    @Synchronized
    fun setFaceRetouch(smoothing: Double, threshold: Double, recordUndo: Boolean = false) {
        if (recordUndo) pushUndo()
        faceSmoothness = smoothing.coerceIn(0.0, 100.0)
        val old = activeEffects.firstOrNull { it.startsWith("SkinSmooth:") }
        val window = old?.let(EffectStrength::window)
        activeEffects.removeAll { it.startsWith("SkinSmooth:") || it == "Bilateral Skin Smooth" }
        val percent = if (faceSmoothness > 1.0) faceSmoothness.toInt() else 0
        // The other retouch sliders stay as they are while the smoothing moves.
        val tag = "SkinSmooth:$percent".let { if (old == null) it else EffectStrength.carry(old, it) }
        if (percent > 0 || tag != "SkinSmooth:0") {
            val timed = if (window == null) tag else EffectStrength.windowed(tag, window.start, window.endInclusive)
            adopt(EditOps.setEffect(snapshot(), timed))
        }
        syncPlayerToPosition(currentPos, forceSeek = false)
    }

    /**
     * Resolves a CapCut Share Link (https://www.capcut.com/t/... or template-detail/...)
     * directly from CapCut's SSR JSON loaderData, and downloads its preview MP4 if requested!
     */
    fun resolveCapCutUrl(rawInput: String): CapCutTemplateMeta {
        val trimmed = rawInput.trim()
        val digitsOnly = trimmed.matches(Regex("""\d{15,22}"""))
        val candidateUrl = if (digitsOnly) {
            "https://www.capcut.com/template-detail/$trimmed"
        } else {
            Regex("""https?://[^\s"'<>]+""").find(trimmed)?.value ?: trimmed
        }
        val targetUrl = if (!candidateUrl.startsWith("http") && candidateUrl.contains("capcut.com")) {
            "https://$candidateUrl"
        } else {
            candidateUrl
        }
        fun checkedUrl(raw: String): URL {
            val url = try { URL(raw) } catch (e: Exception) {
                throw IllegalArgumentException("Masukkan link CapCut yang valid.", e)
            }
            val host = url.host.lowercase(java.util.Locale.ROOT).trimEnd('.')
            require(url.protocol == "https" && (host == "capcut.com" || host.endsWith(".capcut.com")) &&
                url.userInfo == null && (url.port == -1 || url.port == 443)) {
                "Link harus menggunakan HTTPS di domain capcut.com."
            }
            return url
        }
        checkedUrl(targetUrl)

        var currentUrl = targetUrl
        var redirectCount = 0
        var html = ""

        while (redirectCount < 6) {
            val conn = (checkedUrl(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12000
                readTimeout = 12000
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Infinix X6881) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                )
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
            }
            conn.connect()
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                if (!loc.isNullOrBlank()) {
                    currentUrl = if (loc.startsWith("http")) loc else URL(URL(currentUrl), loc).toString()
                    redirectCount++
                    conn.disconnect()
                    continue
                }
            }
            require(code in 200..299) { "CapCut mengembalikan HTTP $code." }
            html = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            break
        }

        val scriptRegex = Regex("""<script[^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL))
        for (match in scriptRegex.findAll(html)) {
            val rawScript = match.groupValues[1].trim()
            if (rawScript.contains("\"templateDetail\"") || rawScript.contains("\"loaderData\"")) {
                val startIdx = rawScript.indexOf('{')
                val endIdx = rawScript.lastIndexOf('}')
                if (startIdx != -1 && endIdx > startIdx) {
                    val jsonStr = rawScript.substring(startIdx, endIdx + 1)
                    val json = runCatching { JSONObject(jsonStr) }.getOrNull() ?: continue
                    val loader = json.optJSONObject("loaderData")
                    val pageKey = loader?.keys()?.asSequence()?.firstOrNull { it.contains("template-detail") || it.contains("template") }
                    val detail = loader?.optJSONObject("$")?.optJSONObject("templateDetail")
                        ?: loader?.optJSONObject(pageKey ?: "")?.optJSONObject("templateDetail")
                        ?: json.optJSONObject("templateDetail")
                        ?: json.optJSONObject("template_detail")

                    if (detail != null && detail.optString("templateId").isNotEmpty()) {
                        val tplId = detail.optString("templateId")
                        val title = detail.optString("title", "").trim().ifEmpty { "Template #$tplId" }
                        val videoUrl = detail.optString("videoUrl", "").ifEmpty { detail.optString("video_url", "") }
                        val durationMs = detail.optLong("templateDuration", 0L)

                        val authorObj = detail.optJSONObject("author")
                        val authorName = authorObj?.optString("name", "")?.ifEmpty { authorObj.optString("nick_name", "") } ?: ""
                        val usage = detail.optLong("usageAmount", -1L)
                        val likes = detail.optLong("likeAmount", -1L)
                        val width = detail.optInt("videoWidth", 0)
                        val height = detail.optInt("videoHeight", 0)
                        val ratio = EditOps.normalizeAspectRatio(detail.optString("videoRatio", ""), width, height)

                        // Parse explicit segments if present
                        val explicitSlots = mutableListOf<Double>()
                        val segList = detail.optJSONArray("segment_list") ?: detail.optJSONArray("video_clip_list") ?: detail.optJSONArray("pieces")
                        if (segList != null && segList.length() > 0) {
                            for (s in 0 until segList.length()) {
                                val segObj = segList.optJSONObject(s)
                                val dMs = segObj?.optLong("duration", 0L) ?: 0L
                                if (dMs > 0) {
                                    explicitSlots.add(dMs / 1000.0)
                                }
                            }
                        }

                        // Preview metadata can exist without slot timings. Never infer cuts.
                        val slots = if (segList != null && explicitSlots.size == segList.length()) explicitSlots else emptyList()
                        val segmentCount = detail.optInt("segmentAmount", slots.size).coerceAtLeast(0)
                        val totalSec = if (durationMs > 0) durationMs / 1000.0 else slots.sum()
                        return CapCutTemplateMeta(
                            id = tplId,
                            title = title,
                            author = if (authorName.isBlank()) "" else if (authorName.startsWith("@")) authorName else "@$authorName",
                            usageText = if (usage < 0) "" else if (usage >= 1_000_000) "%.1fM uses".format(usage / 1_000_000.0) else "$usage uses",
                            ratio = ratio,
                            totalDurationSec = totalSec,
                            slotDurations = slots,
                            speedPreset = "Normal",
                            beatSync = "",
                            effects = emptyList(),
                            previewVideoUrl = videoUrl,
                            segmentCount = segmentCount,
                            likeCount = likes,
                        )
                    }
                }
            }
        }

        throw IllegalArgumentException("Metadata template CapCut tidak tersedia atau format halaman belum didukung.")
    }

    /**
     * File the Export button writes. Host tests call this. Real sources only.
     */
    @Synchronized
    fun exportTimelineFile(dest: File, resolutionLabel: String): File {
        require(clipList.isNotEmpty()) { "Tidak ada klip untuk diekspor." }
        val clean = EditOps.rendered(snapshot()).copy(watermark = false)
        require(EditOps.exportKind(clean) == EditOps.ExportKind.TRANSCODE) {
            "Sumber klip tidak ditemukan."
        }
        return TimelineExporter.exportToFile(clean, dest, TimelineExporter.limitFor(resolutionLabel))
    }

    suspend fun exportTimelineMp4(
        context: android.content.Context,
        resolutionLabel: String,
        fps: Int,
        hevc: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ): android.net.Uri {
        require(fps > 0) { "Frame rate tidak didukung." }
        HardwareExporter.videoMime =
            if (hevc) androidx.media3.common.MimeTypes.VIDEO_H265 else androidx.media3.common.MimeTypes.VIDEO_H264
        val maxHeight = TimelineExporter.limitFor(resolutionLabel)
        val project = synchronized(this) {
            require(clipList.isNotEmpty()) { "Tidak ada klip untuk diekspor." }
            val clean = EditOps.rendered(snapshot()).copy(watermark = false)
            require(EditOps.exportKind(clean) == EditOps.ExportKind.TRANSCODE) {
                "Sumber klip tidak ditemukan."
            }
            clean
        }
        // Hardware (MediaCodec) path when the timeline is plain cuts; otherwise the software exporter,
        // always off the main thread so the UI never stalls (ANR).
        return hardwareFirst(project, { HardwareExporter.export(context, project, maxHeight, fps, onProgress) }) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                TimelineExporter.export(context, project, maxHeight, fps, onProgress)
            }
        }
    }

    /** Runs [hardware] when the timeline allows it. A device whose encoder cannot retime a clip
     * still gets its video, from [software]. */
    private suspend fun <T> hardwareFirst(project: EditProject, hardware: suspend () -> T, software: suspend () -> T): T {
        if (!HardwareExporter.supports(project)) return software()
        return try {
            hardware()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            // Held frames, curves and reversed clips each lean on codecs a phone may do badly.
            if (project.clips.none { it.frozen || it.reversed || it.speedCurve.size >= 2 }) throw failed
            android.util.Log.w("CipCitExport", "hardware export fell back to software", failed)
            software()
        }
    }

    /**
     * Renders [sub] to a video in the app's own storage, for a compound clip to play. Unlike an
     * export it is not published to the gallery.
     */
    internal suspend fun renderCompound(
        context: android.content.Context,
        sub: EditProject,
        onProgress: (Float) -> Unit = {},
    ): File {
        require(sub.clips.isNotEmpty()) { "Klip majemuk tidak boleh kosong." }
        val project = EditOps.rendered(sub).copy(watermark = false)
        require(EditOps.exportKind(project) == EditOps.ExportKind.TRANSCODE) { "Sumber klip tidak ditemukan." }
        HardwareExporter.videoMime = androidx.media3.common.MimeTypes.VIDEO_H264
        val height = project.video.height.toInt().coerceIn(2, 2160)
        val rendered = hardwareFirst(project, { HardwareExporter.render(context, project, height, 30, onProgress) }) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                TimelineExporter.render(context, project, height, 30, onProgress)
            }
        }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val folder = File(context.filesDir, "media").apply { mkdirs() }
            val kept = File(folder, "majemuk-${System.currentTimeMillis()}.mp4")
            if (!rendered.renameTo(kept)) {
                rendered.copyTo(kept, overwrite = true)
                rendered.delete()
            }
            kept
        }
    }

    /** A still, a GIF or the sound of the timeline as it stands. */
    internal suspend fun exportOther(
        context: android.content.Context,
        kind: OtherExport.Kind,
        onProgress: (Float) -> Unit = {},
    ): android.net.Uri {
        val project = synchronized(this) {
            require(clipList.isNotEmpty()) { "Tidak ada klip untuk diekspor." }
            EditOps.rendered(snapshot()).copy(watermark = false)
        }
        return OtherExport.run(context, kind, project, position(), onProgress)
    }

    private fun repackTimeline() {
        // Without a main track there is nothing to lay a layer over, so the layers become the track.
        if (clipList.none { it.lane == 0u }) {
            for (i in clipList.indices) clipList[i] = clipList[i].copy(lane = 0u, zoom = 1.0, posX = 0.0, posY = 0.0)
        }
        // Only the main track is gapless; overlay layers keep their own start.
        val packed = EditOps.repack(clipList.toList())
        clipList.clear()
        clipList.addAll(packed)
    }

    private fun clipAt(sec: Double): ClipView? {
        // Only the main track plays in the preview decoder; overlays are painted over it.
        val main = clipList.filter { it.lane == 0u }
        return main.firstOrNull { sec >= it.start && sec <= it.start + it.duration }
            ?: main.lastOrNull()
    }

    private fun evaluateVelocityMultiplier(preset: String, pos: Double, clip: ClipView?): Double {
        if (clip == null || clip.duration <= 0.1) return 1.0
        val t = ((pos - clip.start) / clip.duration).coerceIn(0.0, 1.0)
        return when (preset.lowercase()) {
            "montage" -> 0.7 + 1.1 * sin(t * PI)
            "hero" -> if (t in 0.35..0.65) 0.45 else 1.65
            "bullet" -> if (t in 0.40..0.60) 0.25 else 1.85
            "jump cut", "jump-cut" -> if (((t * 4).toInt() % 2) == 0) 1.55 else 0.65
            "flash in", "flash-in" -> 2.0 - 1.2 * t
            "flash out", "flash-out" -> 0.6 + 1.5 * t
            else -> 1.0
        }
    }

    @Synchronized
    fun closePreview() {
        playingState = false
        releaseAllAudioPlayers()
        videoPreview?.close()
        surfaceRef = null
    }

    fun previewReady(): Boolean = videoPreview?.ready == true
    fun previewError(): String = videoPreview?.error.orEmpty()
    /** Rises when the preview needs a new surface to go on. */
    fun previewSurface(): Int = videoPreview?.surfaceGeneration ?: 0

    private fun syncPlayerToPosition(timelineSec: Double, forceSeek: Boolean) {
        syncAudioPlayersToPosition(timelineSec, forceSeek)
        val clip = clipAt(timelineSec)?.let { EditOps.shown(Lanes.clip(laneFlags, it)) }
            // Adjustment layers grade the playing video too, as they do the export.
            ?.let { AdjustLayer.applied(textList, it, timelineSec) }
        if (clip == null || !File(clip.sourcePath).isFile) {
            activePlayerPath = ""
            videoPreview?.update(null, emptyList(), 0L, 1f, 1f, false, true)
            return
        }
        activePlayerPath = clip.sourcePath
        if (MediaKind.isPhoto(clip.sourcePath)) {
            // Stills are drawn by the editor itself; the video decoder stays idle.
            videoPreview?.update(null, emptyList(), 0L, 1f, 1f, false, true)
            return
        }
        val local = (timelineSec - clip.start).coerceAtLeast(0.0)
        val sourceSec = EditOps.sampleSourceTime(clip, local)
        val targetMs = (sourceSec * 1000.0).toLong().coerceAtLeast(0L)
        val speed = if (clip.speedCurve.size >= 2) {
            EditOps.interpolate(clip.speedCurve, local).toFloat().coerceIn(0.25f, 4f)
        } else {
            (clip.playbackRate * evaluateVelocityMultiplier(currentSpeedPreset, timelineSec, clip)).toFloat().coerceIn(0.25f,4f)
        }
        videoPreview?.update(clip, activeEffects.toList(), targetMs, speed,
            (if (clip.pitchPreserve) 1f else speed) * VoiceStyle.pitch(clip.voice), playingState, forceSeek,
            videoInfo.width.toFloat() / videoInfo.height.toFloat().coerceAtLeast(1f),
            EditOps.motionAt(clip, "volume", local).toFloat(), timelineSec)
    }

    private fun syncAudioPlayersToPosition(timelineSec: Double, forceSeek: Boolean) {
        val heard = audioList.map { Lanes.audio(laneFlags, it) }
        val activeItems = if (!playingState) emptyList() else heard.filter {
            timelineSec >= it.start - 0.01 &&
                timelineSec < it.start + it.duration &&
                it.volume > 0.001 &&
                File(it.sourcePath).isFile
        }.take(4)

        val activeIds = activeItems.mapTo(HashSet()) { it.id }
        val toRemove = audioPlayers.keys.filter { it !in activeIds }
        for (id in toRemove) {
            val pair = audioPlayers.remove(id)
            runCatching { pair?.second?.run { stop(); reset(); release() } }
        }
        if (!playingState) return

        for (item in activeItems) {
            try {
                val existing = audioPlayers[item.id]
                val ap = if (existing == null || existing.first != item.sourcePath) {
                    existing?.second?.runCatching { stop(); reset(); release() }
                    val mp = MediaPlayer().apply {
                        setDataSource(item.sourcePath)
                        isLooping = false
                        prepare()
                    }
                    audioPlayers[item.id] = item.sourcePath to mp
                    mp
                } else existing.second
                val gain = EditOps.audioGain(item, timelineSec).toFloat().coerceIn(0f, 1f)
                ap.setVolume(gain, gain)
                val targetSpeed = item.playbackRate.toFloat()
                val targetPitch = (if (item.pitchPreserve) 1f else targetSpeed) * VoiceStyle.pitch(item.voice)
                val params = ap.playbackParams
                if (kotlin.math.abs(params.speed - targetSpeed) > 0.001f || kotlin.math.abs(params.pitch - targetPitch) > 0.001f) {
                    ap.playbackParams = params.setSpeed(targetSpeed).setPitch(targetPitch)
                }
                val targetMs = ((timelineSec - item.start) * item.playbackRate + item.sourceOffset).times(1000.0).toInt().coerceAtLeast(0)
                if (forceSeek || kotlin.math.abs(ap.currentPosition - targetMs) > 450) {
                    ap.seekTo(targetMs)
                }
                if (!ap.isPlaying) ap.start()
            } catch (_: Throwable) {
                // Unsupported track container in MediaPlayer; hardware export still mixes it cleanly.
            }
        }
    }

    private fun isWavFile(file: File): Boolean {
        if (!file.isFile || file.length() < 12) return false
        val head = file.inputStream().use { it.readNBytes(12) }
        return head.size >= 12 && String(head, 0, 4) == "RIFF" && String(head, 8, 4) == "WAVE"
    }

    private fun decodeAudioPcm(file: File): PcmAudio {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    track = i
                    format = candidate
                    break
                }
            }
            val audio = requireNotNull(format) { "Klip tidak punya audio." }
            require(track >= 0)
            extractor.selectTrack(track)
            val mime = audio.getString(MediaFormat.KEY_MIME)!!
            val rate = audio.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val codec = MediaCodec.createDecoderByType(mime)
            val decoded = ArrayList<Short>(rate)
            try {
                codec.configure(audio, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var spins = 0
                while (spins < 20000) {
                    spins++
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(5_000)
                        if (inIndex >= 0) {
                            val buf = codec.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 5_000)
                    if (outIndex >= 0) {
                        val buf = codec.getOutputBuffer(outIndex)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buf.get(bytes)
                        val shorts = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        while (shorts.remaining() >= 2) decoded.add(shorts.short)
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } else if (inputDone && outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            require(decoded.isNotEmpty()) { "Audio klip kosong." }
            return PcmAudio(decoded.toShortArray(), rate)
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun probeVideoFile(file: File): Triple<Int, Int, Double> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val w = width ?: 1080
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            // A truncated or still-being-written file has no readable duration. Guessing one
            // would put a clip on the timeline that the player cannot open (error 2008).
            require(durMs != null && durMs > 0L && (width != null ||
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"))
            val finalW = if (rot == 90 || rot == 270) h else w
            val finalH = if (rot == 90 || rot == 270) w else h
            Triple(finalW, finalH, max(0.5, durMs / 1000.0))
        } catch (e: Throwable) {
            throw IllegalArgumentException("Video tidak terbaca atau belum selesai disimpan: ${file.name.substringAfter('_')}")
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun probeAudioDurationSec(file: File): Double {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 5000L
            max(0.5, durMs / 1000.0)
        } catch (_: Throwable) {
            5.0
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        fun builtInCapCutTemplates(): List<CapCutTemplateMeta> = emptyList()

        fun blankTemplate(): CapCutTemplateMeta = CapCutTemplateMeta(
            id = "",
            title = "",
            author = "",
            usageText = "",
            ratio = "9:16",
            totalDurationSec = 0.0,
            slotDurations = emptyList(),
            speedPreset = "Normal",
            beatSync = "",
            effects = emptyList(),
        )
    }
}
