package org.standalones.concat.spike

import uniffi.concat_mobile.TimelineMath
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.SoundSync
import uniffi.concat_mobile.MaskShape
import androidx.core.content.FileProvider
import uniffi.concat_mobile.OtherExport
import uniffi.concat_mobile.FaceShape
import uniffi.concat_mobile.TimelineExporter
import uniffi.concat_mobile.Pose
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.PackArt
import uniffi.concat_mobile.PersonCutout
import uniffi.concat_mobile.AdjustLayer
import uniffi.concat_mobile.isAdjust
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.ColorGrade
import uniffi.concat_mobile.ColorTools
import uniffi.concat_mobile.Ducking
import uniffi.concat_mobile.CanvasBackground
import uniffi.concat_mobile.CropRect
import uniffi.concat_mobile.EffectStrength
import uniffi.concat_mobile.Framing
import uniffi.concat_mobile.ClipMotion
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.produceState
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.graphics.SurfaceTexture
import android.view.Surface as AndroidSurface
import android.view.TextureView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.CapCutTemplateMeta
import uniffi.concat_mobile.ClipAnimation
import uniffi.concat_mobile.ClipAnimationPreset
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.ConcatCatalog
import uniffi.concat_mobile.HardwareExporter
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.Engine
import uniffi.concat_mobile.Timelines
import uniffi.concat_mobile.Lanes
import uniffi.concat_mobile.Lamp
import uniffi.concat_mobile.TemplateSlot
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.StickerPlacement
import uniffi.concat_mobile.stickerPlacement

/**
 * 1:1 Replica of CapCut 20.0.0 Studio Matte Dark Video Editor Workspace
 * (`CAPCUT_10_root_bottom_bar.png` through `CAPCUT_21_rasio_aspek.png`).
 */
@Composable
internal fun CapCutStudioEditorScreen(
    engine: Engine,
    clips: List<ClipView>,
    audios: List<AudioItem> = emptyList(),
    texts: List<TextOverlayItem>,
    activeEffects: List<String>,
    selectedClipId: String? = null,
    frames: List<ImageBitmap>,
    coverThumbnail: ImageBitmap? = null,
    duration: Double,
    position: Double,
    playing: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    allVideoMuted: Boolean,
    isFullscreenPreview: Boolean,
    exportRes: String,
    selectedAspect: String,
    canvasAspect: Float,
    videoWidth: Int = 1080,
    videoHeight: Int = 1920,
    selectedRatioOption: String = selectedAspect,
    selectedSpeedPreset: String,
    faceRetouchStrength: Float,
    activeTab: String,
    onBack: () -> Unit,
    onOpenExport: () -> Unit,
    onSelectAspect: (String) -> Unit,
    onAddMedia: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Double) -> Unit,
    onSelectTab: (String) -> Unit,
    onChangeTransition: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleMuteAll: () -> Unit,
    onEditCover: () -> Unit,
    onSplitClip: () -> Unit,
    onDeleteClip: () -> Unit,
    onDuplicateClip: () -> Unit,
    onToggleBalik: () -> Unit,
    onToggleFreeze: () -> Unit,
    onChangeClipVolume: (Double, Boolean) -> Unit,
    onEditClip: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onTrimEdge: (String, Boolean, Double) -> Unit,
    onReorderClip: (String, Double) -> Unit,
    onReplaceClip: (String) -> Unit,
    onTransformClip: (String, Int) -> Unit,
    onOpacityFadeClip: (Double, Double, Double, Boolean) -> Unit,
    onSelectClipMask: (String) -> Unit,
    onSetClipSpeed: (Double, Boolean, Boolean) -> Unit,
    onSelectSpeedPreset: (String) -> Unit,
    project: EditProject,
    onEditProject: (Boolean, (EditProject) -> EditProject) -> Unit,
    onAddOverlay: () -> Unit,
    onDeleteTextOverlay: (String) -> Unit,
    onSetSticker: (String?, StickerPlacement, Double, Double, String) -> Boolean,
    onInstallDenoisedAudio: (uniffi.concat_mobile.DenoiseClipSpec, File) -> Unit,
    onTuneAudio: (String, Double, Double, Double, Boolean) -> Unit,
    onDeleteAudio: (String) -> Unit,
    onExtractAudio: () -> Unit,
    onAttachAudioFile: (File) -> Unit,
    onAddSfx: (String) -> Unit,
    onToggleEffect: (String) -> Unit,
    onChangeFaceSmooth: (Float, Boolean) -> Unit,
    onSelectClip: (String) -> Unit = {},
    onPickAudio: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onCopyIn: (android.net.Uri) -> File = { error("Impor belum tersedia.") },
    onTrimClip: (String, Double, Double) -> Unit,
) {
    val aspect = canvasAspect.coerceIn(0.1f, 10f)
    var zoomDp by rememberSaveable { mutableStateOf(TimelineMath.DEFAULT_ZOOM) }
    val editorPrefs = LocalContext.current.getSharedPreferences("editor", Context.MODE_PRIVATE)
    var snapping by remember { mutableStateOf(editorPrefs.getBoolean("snapping", true)) }
    var guides by remember { mutableStateOf(Guides.entries.getOrElse(editorPrefs.getInt("guides", 0)) { Guides.OFF }) }
    var showScopes by remember { mutableStateOf(false) }
    var trackHeight by remember { mutableStateOf(editorPrefs.getInt("track_height", 1).coerceIn(TRACK_HEIGHTS.indices)) }
    var drawing by remember { mutableStateOf(false) }
    // The phone's own camera records into app storage; the path outlives the trip to the camera.
    var recordingPath by rememberSaveable { mutableStateOf("") }
    val cameraScope = rememberCoroutineScope()
    val cameraContext = LocalContext.current.applicationContext
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { recorded ->
        val file = File(recordingPath)
        if (!recorded || !file.isFile || file.length() == 0L) {
            file.delete()
        } else {
            cameraScope.launch {
                withContext(Dispatchers.IO) { runCatching { engine.importVideo(file.absolutePath) } }
                    .onSuccess { onChangeTransition() }
                    .onFailure { Toast.makeText(cameraContext, it.message ?: "Rekaman tidak bisa dipakai.", Toast.LENGTH_LONG).show() }
            }
        }
    }
    val screenRecorder = rememberScreenRecorder { path ->
        cameraScope.launch {
            withContext(Dispatchers.IO) { runCatching { engine.importVideo(path) } }
                .onSuccess { onChangeTransition() }
                .onFailure { Toast.makeText(cameraContext, it.message ?: "Rekaman tidak bisa dipakai.", Toast.LENGTH_LONG).show() }
        }
    }
    var selectedEffect by remember { mutableStateOf<String?>(null) }
    var copiedClip by remember { mutableStateOf<ClipView?>(null) }
    // Ids of the clips picked together; null while one clip is edited at a time.
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    fun togglePicked(id: String) {
        picked = picked?.let { if (id in it) it - id else it + id }
    }
    // The system back gesture ends the picking before it leaves anything else.
    BackHandler(enabled = picked != null) { picked = null }
    val compound = rememberCompoundJob(engine, onEditProject) {
        picked = null
        onSeek(0.0)
    }
    val freezeScope = rememberCoroutineScope()
    var faceNote by remember { mutableStateOf("") }
    val freezeContext = LocalContext.current.applicationContext
    // The cut whose button was tapped, so that the transition panel opens on it.
    var tappedCut by remember { mutableStateOf<Double?>(null) }
    var ratioChoiceLabel by remember(selectedRatioOption) { mutableStateOf(selectedRatioOption) }
    // The caption being written; an empty id means it is new, null means the editor is closed.
    var textDraft by remember { mutableStateOf<TextOverlayItem?>(null) }
    var selectedElementId by remember { mutableStateOf<String?>(null) }
    var showStickerDialog by remember { mutableStateOf(false) }
    var showBin by remember { mutableStateOf(false) }
    var editingSticker by remember { mutableStateOf<TextOverlayItem?>(null) }
    var stickerStart by remember { mutableStateOf(0.0) }
    var inspectingAudioId by remember { mutableStateOf<String?>(null) }
    val (stickers, captions) = remember(texts) { texts.filterNot { it.isAdjust }.partition { it.stickerPlacement != null } }
    val adjustments = remember(texts) { texts.filter { it.isAdjust } }

    fun openSticker(item: TextOverlayItem? = null) {
        engine.pause()
        editingSticker = item
        stickerStart = item?.startSec ?: position.coerceIn(0.0, (duration - 0.2).coerceAtLeast(0.0))
        showStickerDialog = true
    }

    /** Makes the picked text or sticker follow what it sits on, or lets it go again. */
    @Composable
    fun TrackItem() {
        val element = texts.firstOrNull { it.id == selectedElementId && !it.isAdjust } ?: return
        if (element.trackX.isNotEmpty()) {
            EditorBarIconItem("Lepas\nlacak", { CapCutIcons.EditorActionIcon("transform") }) {
                onEditProject(true) { TimelineOps.updateText(it, element.id) { text -> text.copy(trackX = emptyList(), trackY = emptyList()) } }
            }
            return
        }
        EditorBarIconItem("Lacak\ngerak", { CapCutIcons.EditorActionIcon("transform") }) {
            val from = position
            val under = TimelineOps.mainClips(project.clips).firstOrNull { from >= it.start && from < it.start + it.duration }
            Toast.makeText(freezeContext, "Melacak gerak…", Toast.LENGTH_SHORT).show()
            freezeScope.launch {
                val result = withContext(Dispatchers.Default) {
                    runCatching { tracked(element, under?.let(EditOps::shown), from, canvasAspect) }.getOrNull()
                }
                if (result == null) {
                    Toast.makeText(freezeContext, "Letakkan playhead saat teks berada di atas video.", Toast.LENGTH_LONG).show()
                } else {
                    onEditProject(true) {
                        TimelineOps.updateText(it, element.id) { text -> text.copy(trackX = result.trackX, trackY = result.trackY) }
                    }
                }
            }
        }
    }

    /** Velocity: slows [clip] on the timeline's markers, or on the beat of the music under it. */
    fun rampOnBeats(clip: ClipView) {
        freezeScope.launch {
            val end = clip.start + clip.duration
            var beats = project.markers.filter { it > clip.start && it < end }
            if (beats.isEmpty()) {
                val music = audios.firstOrNull { it.start < end && it.start + it.duration > clip.start }
                if (music != null) {
                    Toast.makeText(freezeContext, "Mencari ketukan…", Toast.LENGTH_SHORT).show()
                    beats = withContext(Dispatchers.Default) {
                        runCatching {
                            val samples = CaptionAudio.decodeLong(
                                File(music.sourcePath),
                                music.sourceOffset,
                                (music.duration * music.playbackRate).coerceAtMost(600.0),
                            )
                            BeatDetector.detect(samples, LocalWhisper.SAMPLE_RATE).map { music.start + it / music.playbackRate }
                        }.getOrDefault(emptyList())
                    }
                }
            }
            val local = beats.map { it - clip.start }.filter { it > clip.duration * 0.02 && it < clip.duration * 0.98 }
            if (local.isEmpty()) {
                Toast.makeText(freezeContext, "Tambahkan musik atau Penanda di atas klip ini dulu.", Toast.LENGTH_LONG).show()
            } else {
                onEditProject(true) { EditOps.setVelocity(it, clip.id, local) }
            }
        }
    }

    fun openText(item: TextOverlayItem? = null) {
        engine.pause()
        textDraft = item ?: TextOverlayItem(id = "", text = "", stylePreset = "Bold", startSec = position, durationSec = 3.0)
    }

    LaunchedEffect(activeTab) {
        if (activeTab == "Stiker") {
            openSticker()
            onSelectTab("Root")
        }
    }

    val sortedClips = remember(clips) { clips.sortedBy { it.start } }
    val mainTrack = remember(clips) { TimelineOps.mainClips(clips) }
    val overlayTrack = remember(clips) { TimelineOps.overlayClips(clips) }
    val clipAtPlayhead = mainTrack.firstOrNull { position >= it.start && position < it.start + it.duration }
    val clipUnderPlayhead = clipAtPlayhead
        ?: if (mainTrack.isNotEmpty() && position >= (mainTrack.last().let { it.start + it.duration } - 0.02)) mainTrack.last() else mainTrack.firstOrNull()
    val activeClip = sortedClips.firstOrNull { it.id == selectedClipId } ?: clipUnderPlayhead
    // What is on screen: a deactivated clip is drawn black.
    val previewClip = clipUnderPlayhead?.let { EditOps.shown(Lanes.clip(project.laneFlags, it)) }?.let { AdjustLayer.applied(project, it, position) }
    val previewProject = remember(project) { EditOps.rendered(project) }
    var previewReady by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf("") }
    var previewSurface by remember { mutableStateOf(engine.previewSurface()) }
    LaunchedEffect(engine) {
        while (true) {
            previewReady = engine.previewReady()
            previewError = engine.previewError()
            previewSurface = engine.previewSurface()
            delay(250)
        }
    }

    if (drawing) {
        // The frame under the playhead, to draw over; the drawing alone becomes the overlay.
        val under by produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.Default) {
                runCatching {
                    TimelineExporter.Renderer(previewProject, 720).use { renderer ->
                        val picture = renderer.frame(position)
                        android.graphics.Bitmap.createBitmap(
                            OtherExport.pixels(picture), picture.width, picture.height, android.graphics.Bitmap.Config.ARGB_8888,
                        ).asImageBitmap()
                    }
                }.getOrNull()
            }
        }
        DrawDialog(
            frame = under,
            aspect = aspect,
            onDismiss = { drawing = false },
            onSave = { strokes ->
                drawing = false
                val at = position
                freezeScope.launch {
                    val written = withContext(Dispatchers.IO) {
                        runCatching {
                            val folder = File(freezeContext.filesDir, "drawings").apply { mkdirs() }
                            File(folder, "${System.currentTimeMillis()}_Gambar.png").also { file ->
                                file.outputStream().use {
                                    check(renderDrawing(strokes, videoWidth, videoHeight).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                                }
                            }
                        }
                    }
                    written.onSuccess { file ->
                        onEditProject(true) { TimelineOps.addDrawing(it, file.absolutePath, at) }
                    }.onFailure { Toast.makeText(freezeContext, it.message ?: "Gambar gagal disimpan.", Toast.LENGTH_LONG).show() }
                }
            },
        )
    }

    textDraft?.let { draft ->
        val isNew = draft.id.isEmpty()
        TextEditorDialog(
            initial = draft,
            isNew = isNew,
            canvasAspect = aspect,
            onDismiss = { textDraft = null },
            onSave = { edited ->
                onEditProject(true) { current ->
                    if (isNew) {
                        val added = EditOps.addText(current, edited.text, edited.startSec, edited.durationSec, "Bold", edited.colorArgb)
                        val id = added.texts.last().id
                        selectedElementId = id
                        TimelineOps.updateText(added, id) { edited.copy(id = id) }
                    } else {
                        // Its place in time may have changed on the timeline since the editor opened.
                        TimelineOps.updateText(current, edited.id) { edited.copy(startSec = it.startSec) }
                    }
                }
            },
            onDelete = if (isNew) null else {
                {
                    textDraft = null
                    onDeleteTextOverlay(draft.id)
                }
            },
            onSaveAll = if (isNew) null else {
                { edited ->
                    onEditProject(true) { current ->
                        val saved = TimelineOps.updateText(current, edited.id) { edited.copy(startSec = it.startSec) }
                        TimelineOps.applyTextStyleToAll(saved, edited.id)
                    }
                }
            },
        )
    }
    if (showBin) {
        MediaBinDialog(
            project = project,
            position = position,
            onCopyIn = onCopyIn,
            onEdit = onEditProject,
            onDismiss = { showBin = false },
        )
    }
    if (showStickerDialog) {
        StickerEditorDialog(
            initial = editingSticker,
            canvasAspect = canvasAspect,
            maxDuration = duration - stickerStart,
            onDismiss = { showStickerDialog = false },
            onSave = { placement, length, animation ->
                if (onSetSticker(editingSticker?.id, placement, stickerStart, length, animation)) showStickerDialog = false
            },
            onDelete = editingSticker?.let { item ->
                {
                    showStickerDialog = false
                    onDeleteTextOverlay(item.id)
                }
            },
        )
    }

    val keyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { keyFocus.requestFocus() } }
    Column(
        Modifier.fillMaxSize().background(StudioBlack)
            .focusRequester(keyFocus)
            // Only keys nothing else used reach here, so typing in a field stays typing.
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val shortcut = editorShortcut(event.nativeKeyEvent.keyCode, event.isCtrlPressed, event.isShiftPressed)
                    ?: return@onKeyEvent false
                when (shortcut) {
                    EditorShortcut.PLAY -> onTogglePlay()
                    EditorShortcut.PREVIOUS_FRAME -> onSeek((position - 1.0 / 30.0).coerceAtLeast(0.0))
                    EditorShortcut.NEXT_FRAME -> onSeek((position + 1.0 / 30.0).coerceAtMost(duration))
                    EditorShortcut.START -> onSeek(0.0)
                    EditorShortcut.END -> onSeek(duration)
                    EditorShortcut.UNDO -> if (canUndo) onUndo()
                    EditorShortcut.REDO -> if (canRedo) onRedo()
                    EditorShortcut.SPLIT -> onSplitClip()
                    EditorShortcut.DELETE -> onDeleteClip()
                    EditorShortcut.COPY -> copiedClip = activeClip?.copy()
                    EditorShortcut.PASTE -> copiedClip?.let { copied ->
                        onEditProject(true) { TimelineOps.pasteClip(it, copied, position) }
                    }
                    EditorShortcut.MARKER -> onEditProject(true) { TimelineOps.toggleMarker(it, position) }
                }
                true
            }
            .focusable(),
    ) {
        // 1. Clean Top Bar (only when not fullscreen preview)
        if (!isFullscreenPreview) {
            Row(
                Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "✕",
                    color = Color.White,
                    fontSize = 20.sp,
                    modifier = Modifier.clickable { onBack() }.padding(4.dp),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioElevated)
                            .clickable { onOpenExport() }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(exportRes, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("▾", color = Color.White, fontSize = 11.sp)
                    }

                    Box(
                        Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CapCutActionTeal)
                            .clickable { onOpenExport() }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Ekspor", color = InkBlack, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 2. Single Media3 video preview; composition-only limitations remain visible.
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            // Same pose the exporters render: placement, In/Out/Combo motion, fades and transition.
            val transition = ClipMotion.activeTransition(project, position)
            // Over a canvas background the clip moves only its picture, and a transition the whole frame.
            val onBackdrop = previewClip?.takeIf { CanvasBackground.parse(it.background) != null }
            val pose = if (onBackdrop != null) {
                ClipMotion.sample(onBackdrop, position - onBackdrop.start)
            } else {
                previewClip?.let { ClipMotion.at(it, position, transition) } ?: Pose.IDENTITY
            }
            val frameMove = if (onBackdrop != null && transition != null) {
                ClipMotion.transitionPose(transition, onBackdrop.id)
            } else {
                Pose.IDENTITY
            }
            val pictureAspect = rememberPictureAspect(onBackdrop)
            val photo = previewClip?.takeIf { MediaKind.isPhoto(it.sourcePath) }
            // Video opacity is part of the Media3 effect chain; stills need it applied here.
            val alphaHere = previewClip?.takeIf { it.motionOpacity.isNotEmpty() || photo != null || onBackdrop != null }
            val previewAlpha = pose.alpha * (alphaHere?.let { ClipMotion.opacity(it, position - it.start) } ?: 1f)
            // Crop, mirror and rotation are part of the player's effects; a still gets them here.
            // So are the video effects: animated ones are redrawn every tenth of a second.
            val stillEffects = if (photo == null) emptyList() else activeEffects.filter { EffectStrength.activeAt(it, position) }
            val stillTime = if (stillEffects.any(::isAnimatedEffect)) (position * 10).toInt() / 10.0 else null
            val photoBitmap by produceState<ImageBitmap?>(null, photo?.sourcePath, photo?.let { listOf(it.brightness, it.contrast, it.saturation, it.crop, it.mirror, it.rotationDeg, it.mask, it.chroma, it.curves, it.hsl, it.filterName, it.filterIntensity, it.opacity, it.light) }, photo?.let { ColorGrade.params(it) }, stillEffects, stillTime) {
                val still = photo
                value = if (still == null) null else withContext(Dispatchers.Default) {
                    gradedStill(still)?.let { mattedStill(still, framedStill(still, it)) }
                        ?.let { effectedBitmap(it, stillEffects, stillTime ?: position) }?.asImageBitmap()
                }
            }

            Box(
                Modifier
                    .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                    .clipToBounds(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = frameMove.scale
                            scaleY = frameMove.scale
                            translationX = size.width * frameMove.tx
                            translationY = size.height * frameMove.ty
                            rotationZ = frameMove.angle
                            alpha = frameMove.alpha
                        },
                ) {
                onBackdrop?.let { CanvasBackdrop(it, position, Modifier.fillMaxSize()) }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = pose.scale
                            scaleY = pose.scale
                            translationX = size.width * pose.tx
                            translationY = size.height * pose.ty
                            rotationZ = pose.angle
                            alpha = previewAlpha
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val shaped = pictureAspect?.let { Modifier.aspectRatio(it, matchHeightConstraintsFirst = it < aspect) }
                        ?: Modifier.fillMaxSize()
                    // A new view when the player asks for a new surface.
                    key(aspect, previewSurface) {
                        AndroidView(
                            modifier = shaped,
                            factory = { context ->
                                TextureView(context).apply {
                                    // Keyed and masked pixels let the canvas background through.
                                    isOpaque = false
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        private var boundSurface: AndroidSurface? = null
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                            val s = AndroidSurface(st)
                                            boundSurface = s
                                            runCatching { engine.attachSurface(1UL, w.toUInt(), h.toUInt(), "hardware") }
                                            engine.bindAndroidSurface(s, w, h)
                                        }
                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                            boundSurface?.let { engine.bindAndroidSurface(it, w, h) }
                                        }
                                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                            engine.detachSurface(boundSurface)
                                            boundSurface?.release()
                                            boundSurface = null
                                            return true
                                        }
                                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                                    }
                                }
                            },
                        )
                    }
                    if (photo != null) {
                        Box(if (onBackdrop != null) shaped else Modifier.fillMaxSize().background(Color.Black)) {
                            photoBitmap?.let { bitmap ->
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = "Pratinjau foto",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
                }

                PreviewCanvas(
                    project = previewProject,
                    time = position,
                    baseClip = previewClip,
                    baseFlash = maxOf(pose.white, frameMove.white),
                    selectedElementId = selectedElementId,
                    selectedClipId = selectedClipId,
                    onSelectElement = { selectedElementId = it },
                    onSelectClip = { id ->
                        onSelectClip(id)
                        if (activeTab == "Root") onSelectTab("ClipEdit")
                    },
                    onOpenElement = { if (it.stickerPlacement != null) openSticker(it) else openText(it) },
                    onGestureStart = { if (playing) engine.pause() },
                    onEdit = onEditProject,
                    modifier = Modifier.matchParentSize(),
                )
                PreviewGuides(guides, videoWidth, videoHeight, Modifier.matchParentSize())
                if (project.openRender.isNotEmpty()) {
                    StudioActionPill("Selesai majemuk", true, Modifier.align(Alignment.TopCenter).padding(6.dp)) {
                        compound.finish()
                    }
                }
                if (showScopes) ScopesOverlay(previewProject, position, Modifier.align(Alignment.BottomCenter))
            }

            if (!isFullscreenPreview && activeTab != "Root") {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 2.dp, vertical = 14.dp)
                        .border(1.dp, CapCutActionTeal.copy(alpha = 0.7f)),
                )
            }

            // Masks are not listed: the preview runs the same matte shader as the export.
            val hasExportOnlyPreview = previewClip?.chroma?.isNotBlank() == true ||
                activeEffects.any { it.contains("Halo Blur", true) || it.contains("Bloom Pulse", true) ||
                    it.contains("Neon Glow", true) || it.contains("Retro DV", true) || it.contains("Skin Smooth", true) || it.startsWith("SkinSmooth:", true) }
            val previewWarning = when {
                previewError.isNotBlank() -> previewError
                hasExportOnlyPreview -> "Kroma dan efek komposisi perlu diperiksa pada hasil ekspor."
                previewClip != null && photo == null && !previewReady -> "Menyiapkan pratinjau Media3"
                else -> ""
            }
            if (!isFullscreenPreview && previewWarning.isNotBlank()) {
                Text(
                    previewWarning,
                    color = Color.White,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                        .clip(RoundedCornerShape(4.dp)).background(Color(0xCC000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            // Active status badge for clip currently displayed at playhead
            val badges = buildList {
                if (previewClip?.reversed == true) add("Mundur")
                if (previewClip?.frozen == true) add("Beku")
                if (!previewClip?.filterName.isNullOrBlank()) add(previewClip!!.filterName.let { PackArt.look(it)?.label ?: it })
                addAll(activeEffects.filter { EffectStrength.activeAt(it, position) }.map(EffectStrength::name).take(2))
            }
            if (!isFullscreenPreview && badges.isNotEmpty()) {
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (badge in badges) {
                        Text(
                            badge,
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0x99000000))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        // 3. Transport Bar (real Play/Pause icon, working Undo/Redo, working Fullscreen toggle)
        Row(
            Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTimecode(position), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(" / ${formatTimecode(duration)}", color = StudioMuted, fontSize = 13.sp)
            }

            Box(
                Modifier
                    .size(36.dp)
                    .clickable { onTogglePlay() }
                    .semantics { contentDescription = if (playing) "Jeda pratinjau" else "Putar pratinjau" },
                contentAlignment = Alignment.Center,
            ) {
                if (playing) {
                    CapCutIcons.PauseBars(size = 20.dp, color = Color.White)
                } else {
                    CapCutIcons.PlayTriangle(size = 20.dp, color = Color.White)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!isFullscreenPreview) {
                    Text(
                        "Magnet",
                        color = if (snapping) CapCutActionTeal else StudioMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .semantics { contentDescription = if (snapping) "Magnet aktif" else "Magnet mati" }
                            .clickable {
                                snapping = !snapping
                                editorPrefs.edit().putBoolean("snapping", snapping).apply()
                            }
                            .padding(4.dp),
                    )
                    Box(Modifier.clickable(enabled = canUndo) { onUndo() }.padding(4.dp)) {
                        CapCutIcons.UndoArrow(size = 19.dp, color = if (canUndo) Color.White else StudioMuted)
                    }
                    Box(Modifier.clickable(enabled = canRedo) { onRedo() }.padding(4.dp)) {
                        CapCutIcons.RedoArrow(size = 19.dp, color = if (canRedo) Color.White else StudioMuted)
                    }
                }
                Box(Modifier.clickable { onToggleFullscreen() }.padding(4.dp)) {
                    if (isFullscreenPreview) {
                        Text("Keluar", color = CapCutActionTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    } else {
                        CapCutIcons.ExpandCorner(size = 18.dp, color = Color.White)
                    }
                }
            }
        }

        if (isFullscreenPreview) {
            return@Column
        }

        // 4. Multi-track timeline
        val isLargeHalfSheet = activeTab in listOf("EfekGrid", "Latar", "Crop", "Trim", "OpacityFade", "Sesuaikan", "RekamAudio", "AudioInspector", "Transisi", "Cahaya", "Pendek")
        if (!isLargeHalfSheet) {
            val dpPerSec = zoomDp.dp
            val density = LocalDensity.current
            val pxPerSec = with(density) { dpPerSec.toPx() }
            val scroll = rememberScrollState()
            val trackDur = maxOf(
                duration,
                sortedClips.maxOfOrNull { it.start + it.duration } ?: 0.0,
                texts.maxOfOrNull { it.startSec + it.durationSec } ?: 0.0,
                audios.maxOfOrNull { it.start + it.duration } ?: 0.0,
            )
            val playingNow by rememberUpdatedState(playing)
            val trackDurNow by rememberUpdatedState(trackDur)
            val seekNow by rememberUpdatedState(onSeek)
            LaunchedEffect(position, pxPerSec, scroll.maxValue) {
                if (!scroll.isScrollInProgress) scroll.scrollTo((position * pxPerSec).roundToInt().coerceAtLeast(0))
            }
            LaunchedEffect(scroll.isScrollInProgress) {
                if (scroll.isScrollInProgress && playingNow) {
                    withContext(Dispatchers.IO) { engine.pause() }
                }
            }
            LaunchedEffect(scroll, pxPerSec) {
                snapshotFlow { scroll.value }.collect { v ->
                    if (scroll.isScrollInProgress) {
                        seekNow((v / pxPerSec).toDouble().coerceIn(0.0, trackDurNow.coerceAtLeast(0.0)))
                    }
                }
            }
            val contentW = maxOf(dpPerSec * trackDur.toFloat(), 220.dp)
            val clipSelected = activeTab != "Root"

            Box(
                Modifier.fillMaxWidth().height(186.dp).background(StudioSurface)
                    .testTag("timeline")
                    .pointerInput(Unit) {
                        // Initial pass: a second finger zooms before the scroller or a clip can react.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) {
                                    zoomDp = TimelineMath.zoom(zoomDp, event.calculateZoom())
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val half = maxWidth / 2
                    Row(Modifier.fillMaxSize().horizontalScroll(scroll)) {
                        Spacer(Modifier.width(half))
                        Column(Modifier.width(contentW)) {
                            // Ruler
                            Box(Modifier.fillMaxWidth().height(22.dp)) {
                                val ticks = kotlin.math.ceil(trackDur).toInt().coerceAtLeast(1)
                                val step = TimelineMath.rulerStep(zoomDp)
                                for (s in 0 until ticks step step) {
                                    Text(
                                        "•",
                                        color = StudioMuted,
                                        fontSize = 8.sp,
                                        modifier = Modifier.offset(x = dpPerSec * (s + step / 2f)).align(Alignment.CenterStart),
                                    )
                                    Text(
                                        formatTimecode(s.toDouble()),
                                        color = StudioMuted,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.offset(x = dpPerSec * s.toFloat()).align(Alignment.CenterStart),
                                    )
                                }
                                for (marker in project.markers) {
                                    Box(
                                        Modifier
                                            .offset(x = dpPerSec * marker.toFloat() - 3.dp)
                                            .align(Alignment.BottomStart)
                                            .size(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color(0xFFFFC83D))
                                            .semantics { contentDescription = "Penanda di ${formatTimecode(marker)}" },
                                    )
                                }
                            }
                            // How a row looks under its track head: faded when hidden, tinted when locked.
                            fun rowLook(row: String, height: Dp): Modifier {
                                val tall = height * TRACK_HEIGHTS[trackHeight].second
                                var look = Modifier.fillMaxWidth().height(tall)
                                if (Lanes.has(project, row, Lanes.LOCK)) look = look.background(Color(0x40FFC83D))
                                if (Lanes.has(project, row, Lanes.HIDE)) look = look.alpha(0.35f)
                                else if (Lanes.has(project, row, Lanes.MUTE)) look = look.alpha(0.6f)
                                return look
                            }
                            // Main video track
                            Box(rowLook(Lanes.MAIN, 54.dp)) {
                                // Main clips ripple together, so their own track is not a target.
                                val snapTargets = if (!snapping) {
                                    emptyList()
                                } else {
                                    listOf(position, 0.0) + TimelineMath.snapEdges(project.copy(clips = overlayTrack))
                                }
                                for (clip in mainTrack) {
                                    key(clip.id) {
                                        TimelineClipStrip(
                                            clip = clip,
                                            dpPerSec = dpPerSec,
                                            selected = picked?.contains(clip.id) ?: (clipSelected && clip.id == activeClip?.id),
                                            showTrimHandles = picked == null && clip.id == activeClip?.id,
                                            snapTargets = snapTargets,
                                            onSelect = {
                                                if (picked != null) {
                                                    togglePicked(clip.id)
                                                } else {
                                                    onSelectClip(clip.id)
                                                    onSelectTab("ClipEdit")
                                                }
                                            },
                                            onTrimPanel = {
                                                onSelectClip(clip.id)
                                                onSelectTab("Trim")
                                            },
                                            onTrimEdge = { left, delta -> onTrimEdge(clip.id, left, delta) },
                                            onDragReorder = { offset -> onReorderClip(clip.id, offset) },
                                        )
                                    }
                                }
                                // A button on every cut; the selected clip keeps its edges free for trimming.
                                for (cut in EditOps.transitionBoundaries(project.clips)) {
                                    if (clipSelected && (cut.outgoing.id == activeClip?.id || cut.incoming.id == activeClip?.id)) continue
                                    val set = EditOps.transitionAt(project, cut) != null
                                    Box(
                                        Modifier
                                            .offset(x = dpPerSec * cut.atSec.toFloat() - 10.dp)
                                            .align(Alignment.CenterStart)
                                            .size(20.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(if (set) Color.White else Color(0xCC1C1C1C))
                                            .clickable {
                                                tappedCut = cut.atSec
                                                onSelectTab("Transisi")
                                            }
                                            .semantics { contentDescription = "Transisi di ${formatTimecode(cut.atSec)}" },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("⋈", color = if (set) Color.Black else Color.White, fontSize = 11.sp)
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            fun barTargets(id: String) =
                                if (snapping) listOf(position, 0.0) + TimelineMath.snapEdges(project, id) else emptyList()
                            for ((_, layers) in overlayTrack.groupBy { it.lane }) {
                                Box(rowLook(Lanes.OVERLAY, 30.dp)) {
                                    for (layer in layers) {
                                        key(layer.id) {
                                            TimelineBar(
                                                id = layer.id,
                                                startSec = layer.start,
                                                durationSec = layer.duration,
                                                dpPerSec = dpPerSec,
                                                color = Color(0xFF6D4AA8),
                                                label = if (layer.off) "(nonaktif) ${layer.name}" else layer.name,
                                                description = "overlay ${layer.name}",
                                                selected = picked?.contains(layer.id) ?: (selectedClipId == layer.id),
                                                snapTargets = barTargets(layer.id),
                                                onTap = {
                                                    if (picked != null) {
                                                        togglePicked(layer.id)
                                                    } else {
                                                        selectedElementId = null
                                                        onSelectClip(layer.id)
                                                        onSelectTab("ClipEdit")
                                                    }
                                                },
                                                onMove = { to -> onEditProject(true) { TimelineOps.moveOverlay(it, layer.id, to) } },
                                                onTrim = { left, delta -> onEditProject(true) { TimelineOps.trimEdge(it, layer.id, left, delta) } },
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            // Text and stickers remain separate so one cannot hide the other's edit control.
                            for ((isSticker, items) in listOf(false to captions, true to stickers)) {
                                if (items.isEmpty()) continue
                                Box(rowLook(if (isSticker) Lanes.STICKER else Lanes.TEXT, 28.dp)) {
                                    for (t in items) {
                                        key(t.id) {
                                            TimelineBar(
                                                id = t.id,
                                                startSec = t.startSec,
                                                durationSec = t.durationSec,
                                                dpPerSec = dpPerSec,
                                                color = if (isSticker) Color(0xFF466287) else Color(0xFFA86434),
                                                label = t.text,
                                                description = "${if (isSticker) "stiker" else "teks"} ${t.text}",
                                                selected = selectedElementId == t.id,
                                                snapTargets = barTargets(t.id),
                                                onTap = {
                                                    if (selectedElementId == t.id) {
                                                        if (isSticker) openSticker(t) else openText(t)
                                                    } else {
                                                        selectedElementId = t.id
                                                        if (position < t.startSec || position > t.startSec + t.durationSec) {
                                                            onSeek(t.startSec + minOf(t.durationSec / 2, 0.5))
                                                        }
                                                    }
                                                },
                                                onMove = { to -> onEditProject(true) { TimelineOps.moveText(it, t.id, to) } },
                                                onTrim = { left, delta -> onEditProject(true) { TimelineOps.trimText(it, t.id, left, delta) } },
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                            if (adjustments.isNotEmpty()) {
                                Box(Modifier.fillMaxWidth().height(24.dp)) {
                                    for (t in adjustments) {
                                        key(t.id) {
                                            TimelineBar(
                                                id = t.id,
                                                startSec = t.startSec,
                                                durationSec = t.durationSec,
                                                dpPerSec = dpPerSec,
                                                color = Color(0xFF6D4C9F),
                                                label = t.text,
                                                description = "lapisan penyesuaian",
                                                selected = selectedElementId == t.id,
                                                snapTargets = barTargets(t.id),
                                                onTap = {
                                                    selectedElementId = t.id
                                                    if (position < t.startSec || position > t.startSec + t.durationSec) {
                                                        onSeek(t.startSec + minOf(t.durationSec / 2, 0.5))
                                                    }
                                                    onSelectTab("LapisanWarna")
                                                },
                                                onMove = { to -> onEditProject(true) { TimelineOps.moveText(it, t.id, to) } },
                                                onTrim = { left, delta -> onEditProject(true) { TimelineOps.trimText(it, t.id, left, delta) } },
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            // Effects are layers too: one without its own times covers the whole video.
                            for (name in effectNames) {
                                if (TimelineOps.effectPercent(activeEffects, name) == null) continue
                                val window = TimelineOps.effectWindow(activeEffects, name)
                                val start = window?.start ?: 0.0
                                val length = (window?.endInclusive ?: trackDur) - start
                                val id = "efek:$name"
                                Box(Modifier.fillMaxWidth().height(24.dp)) {
                                    key(id) {
                                        TimelineBar(
                                            id = id,
                                            startSec = start,
                                            durationSec = length.coerceAtLeast(TimelineOps.MIN_EFFECT_SEC),
                                            dpPerSec = dpPerSec,
                                            color = Color(0xFF3F7D4E),
                                            label = name,
                                            description = "efek $name",
                                            selected = selectedEffect == name,
                                            snapTargets = barTargets(id),
                                            onTap = {
                                                if (selectedEffect == name) onSelectTab("EfekGrid") else selectedEffect = name
                                            },
                                            onMove = { to ->
                                                onEditProject(true) { TimelineOps.setEffectWindow(it, name, to, to + length) }
                                            },
                                            onTrim = { left, delta ->
                                                val from = if (left) start + delta else start
                                                val to = if (left) start + length else start + length + delta
                                                onEditProject(true) { TimelineOps.setEffectWindow(it, name, from, to) }
                                            },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            // Audio: tap selects, tap again opens the inspector.
                            if (audios.isNotEmpty()) {
                                Box(rowLook(Lanes.AUDIO, 26.dp)) {
                                    for (a in audios) {
                                        val audioTitle = File(a.sourcePath).name.substringAfter("_", File(a.sourcePath).name)
                                        key(a.id) {
                                            TimelineBar(
                                                id = a.id,
                                                startSec = a.start,
                                                durationSec = a.duration,
                                                dpPerSec = dpPerSec,
                                                color = Color(0xFF0E7490),
                                                label = audioTitle,
                                                description = "audio $audioTitle",
                                                selected = inspectingAudioId == a.id,
                                                snapTargets = barTargets(a.id),
                                                onTap = {
                                                    if (inspectingAudioId == a.id) onSelectTab("AudioInspector")
                                                    else inspectingAudioId = a.id
                                                },
                                                onMove = { to -> onEditProject(true) { TimelineOps.moveAudio(it, a.id, to) } },
                                                onTrim = { left, delta -> onEditProject(true) { TimelineOps.trimAudio(it, a.id, left, delta) } },
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(StudioElevated)
                                    .clickable { onPickAudio() }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("+", color = Color.White, fontSize = 14.sp)
                                Text("Tambahkan audio", color = Color(0xFFD0D2D8), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            }
                            }
                        }
                        Box(Modifier.width(half).padding(start = 10.dp, top = 22.dp), contentAlignment = Alignment.TopStart) {
                            Box(
                                Modifier
                                    .height(54.dp)
                                    .width(54.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioElevated)
                                    .clickable { onAddMedia() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)).background(Color.White),
                                    contentAlignment = Alignment.Center,
                                ) { Text("+", color = InkBlack, fontSize = 20.sp, fontWeight = FontWeight.Medium) }
                            }
                        }
                    }

                    // Pinned left controls: real [Bisukan/Suara] toggle + real [Sampul] cover editor trigger
                    Row(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 22.dp)
                            .background(StudioSurface)
                            .padding(start = 16.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            Modifier.clickable { onToggleMuteAll() }.padding(2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CapCutIcons.SpeakerMuteIcon(
                                size = 20.dp,
                                color = if (allVideoMuted) CapCutActionTeal else Color(0xFFD0D2D8),
                            )
                            Text(
                                if (allVideoMuted) "Suara\nmati" else "Bisukan\naudio",
                                color = if (allVideoMuted) CapCutActionTeal else StudioMuted,
                                fontSize = 9.sp,
                                lineHeight = 11.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Box(
                            Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(StudioElevated)
                                .clickable { onEditCover() },
                            contentAlignment = Alignment.Center,
                        ) {
                            val coverBmp = coverThumbnail ?: frames.firstOrNull()
                            if (coverBmp != null) {
                                Image(bitmap = coverBmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                Box(Modifier.fillMaxSize().background(Color(0x55000000)))
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                CapCutIcons.PencilCoverIcon(size = 16.dp)
                                Text("Sampul", color = Color.White, fontSize = 9.sp)
                            }
                        }
                    }

                    // Playhead
                    Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(Color.White))
                }
            }
        }

        // 5. Contextual Sub-Panels & Bottom Action Bars (100% Genuine End-to-End Controls)
        val picking = picked
        if (picking != null) {
            MultiSelectBar(
                project = project,
                picked = picking,
                onPick = { picked = it },
                onEdit = onEditProject,
                onDone = { picked = null },
                onCompound = { compound.group(it) },
            )
        } else when (activeTab) {
            "Cahaya" -> LightPanel(clip = activeClip, onEditClip = onEditClip, onDone = { onSelectTab("ClipEdit") })
            "Tubuh" -> BodyPanel(clip = activeClip, onEditClip = onEditClip, onDone = { onSelectTab("ClipEdit") })
            "Pendek" -> ShortsPanel(
                clip = activeClip,
                project = project,
                onEdit = onEditProject,
                onMade = { onSelectTab("Linimasa") },
                onDone = { onSelectTab("ClipEdit") },
            )
            "Trek" -> TrackPanel(
                project = project,
                heightIndex = trackHeight,
                onHeight = {
                    trackHeight = it
                    editorPrefs.edit().putInt("track_height", it).apply()
                },
                onEdit = onEditProject,
                onDone = { onSelectTab("Root") },
            )
            "Linimasa" -> TimelinesPanel(
                project = project,
                onEdit = onEditProject,
                onSwitched = { onSeek(0.0) },
                onDone = { onSelectTab("Root") },
            )
            "Volume" -> ClipVolumePanel(
                clip = activeClip?.let { ClipMotion.posed(it, position - it.start) },
                onChangeVolume = onChangeClipVolume,
                onDone = { onSelectTab("ClipEdit") },
            )
            "NoiseReduction" -> DenoisePanel(
                clip = activeClip,
                onApply = onInstallDenoisedAudio,
                onDone = { onSelectTab("Audio") },
            )
            "Filter" -> ClipFilterPanel(
                clip = activeClip,
                onEdit = onEditClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Sesuaikan" -> ClipAdjustPanel(
                clip = activeClip,
                onEdit = onEditClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Warna" -> ColorPanel(
                clip = activeClip,
                others = sortedClips.filter { it.id != activeClip?.id },
                onEdit = onEditClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Campur" -> BlendPanel(
                clip = activeClip,
                onEdit = onEditClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Transform" -> ClipTransformPanel(
                clip = activeClip?.let { ClipMotion.posed(it, position - it.start) },
                onTransform = onTransformClip,
                // The same keyframe-aware values a finger on the preview writes.
                onPlace = { values ->
                    val id = activeClip?.id
                    if (id != null) {
                        val local = position - (activeClip?.start ?: 0.0)
                        onEditProject(true) { start ->
                            values.entries.fold(start) { project, (channel, value) ->
                                EditOps.setMotionValue(project, id, channel, local, value)
                            }
                        }
                    }
                },
                onDone = { onSelectTab("ClipEdit") },
            )
            "Animasi" -> ClipAnimationPanel(
                clip = activeClip,
                onEdit = onEditClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Trim" -> ClipTrimPanel(
                clip = activeClip,
                onTrim = { newIn, newOut ->
                    activeClip?.let { onTrimClip(it.id, newIn, newOut) }
                },
                onDone = { onSelectTab("ClipEdit") },
            )
            "OpacityFade" -> ClipOpacityFadePanel(
                clip = activeClip?.let { ClipMotion.posed(it, position - it.start) },
                onUpdate = onOpacityFadeClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Keyframe" -> KeyframePanel(
                clip = activeClip,
                position = position,
                onEdit = onEditProject,
                onSeek = onSeek,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Latar" -> BackgroundPanel(clip = previewClip, onEdit = onEditProject, onDone = { onSelectTab("Root") })
            "Terjemah" -> TranslatePanel(project = project, onEdit = onEditProject, onDone = { onSelectTab("Teks") })
            "LapisanWarna" -> AdjustLayerPanel(
                item = adjustments.firstOrNull { it.id == selectedElementId },
                onEdit = onEditProject,
                onDone = { onSelectTab("Root") },
            )
            "Crop" -> CropPanel(
                clip = activeClip,
                position = position,
                onEdit = onEditProject,
                onDone = { onSelectTab("ClipEdit") },
            )
            "PengubahSuara" -> VoicePanel(
                clip = activeClip,
                onVoice = { voice ->
                    activeClip?.let { clip -> onEditProject(true) { EditOps.setClipVoice(it, clip.id, voice) } }
                },
                onDone = { onSelectTab("ClipEdit") },
            )
            "TeksSuara" -> TtsPanel(
                engine = engine,
                position = position,
                onChanged = onChangeTransition,
                onDone = { onSelectTab("Audio") },
            )
            "Kroma" -> ChromaPanel(
                clip = activeClip,
                position = position,
                onChange = { record, chroma ->
                    activeClip?.let { clip -> onEditProject(record) { EditOps.setClipChroma(it, clip.id, chroma) } }
                },
                onDone = { onSelectTab("ClipEdit") },
            )
            "Topeng" -> ClipMaskPanel(
                clip = activeClip,
                onSelectMask = onSelectClipMask,
                onDone = { onSelectTab("ClipEdit") },
            )
            "KecepatanNormal" -> ClipSpeedNormalPanel(
                clip = activeClip,
                onSetClipSpeed = onSetClipSpeed,
                onDone = { onSelectTab("KecepatanMenu") },
            )
            "KecepatanKurva" -> {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(StudioSurface)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val curvePresets = listOf(
                        "Tidak Ada" to "Normal",
                        "Flash In" to "Flash In",
                        "Montase" to "Montage",
                        "Pahlawan" to "Hero",
                        "Peluru" to "Bullet",
                        "Potongan Lompat" to "Jump Cut",
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for ((idLabel, enginePreset) in curvePresets) {
                            val selected = selectedSpeedPreset == enginePreset
                            Column(
                                Modifier.clickable { onSelectSpeedPreset(enginePreset) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(StudioElevated)
                                        .border(
                                            width = if (selected) 1.5.dp else 0.dp,
                                            color = if (selected) Color.White else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CapCutIcons.SpeedCurvePresetCardIcon(presetName = idLabel, size = 54.dp)
                                }
                                Text(idLabel, color = if (selected) Color.White else StudioMuted, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                    activeClip?.takeIf { !MediaKind.isPhoto(it.sourcePath) }?.let { clip ->
                        SpeedCurveEditor(clip) { speeds -> onEditProject(true) { EditOps.setCustomSpeed(it, clip.id, speeds) } }
                    }
                    EditorPanelHeader("Efek Kecepatan", onDone = { onSelectTab("KecepatanMenu") })
                }
            }
            "Transisi" -> key(tappedCut) {
                ClipTransitionPanel(
                    project = project,
                    position = tappedCut ?: position,
                    onEdit = onEditProject,
                    onSeek = onSeek,
                    onDone = { onSelectTab("Root") },
                )
            }
            "Overlay" -> OverlayPanel(onAdd = onAddOverlay, onDone = { onSelectTab("Root") })
            "SubtitleLokal" -> LocalCaptionPanel(
                clip = activeClip,
                engine = engine,
                onChanged = onChangeTransition,
                onDone = { onSelectTab("Teks") },
            )
            "Lirik" -> LyricsPanel(
                audios = audios,
                engine = engine,
                onChanged = onChangeTransition,
                onDone = { onSelectTab("Audio") },
            )
            "SubtitleSrt" -> SubtitleFilePanel(
                engine = engine,
                onChanged = onChangeTransition,
                onDone = { onSelectTab("Teks") },
            )
            "EfekGrid" -> EffectPanel(
                frame = frames.firstOrNull(),
                effects = activeEffects,
                position = position,
                duration = duration,
                onToggle = onToggleEffect,
                onWindow = { name, start, end -> onEditProject(true) { TimelineOps.setEffectWindow(it, name, start, end) } },
                onIntensity = { name, percent -> onEditProject(true) { TimelineOps.setEffectIntensity(it, name, percent) } },
                onParam = { name, param, value -> onEditProject(true) { TimelineOps.setEffectParam(it, name, param, value) } },
                onDone = { onSelectTab("Root") },
            )
            "SudutKamera" -> CameraAnglePanel(
                cameras = SoundSync.cameraLanes(clips),
                live = SoundSync.liveCamera(clips, position),
                onPick = { lane ->
                    onEditProject(true) { project ->
                        runCatching { SoundSync.switchTo(project, lane, position) }.getOrElse {
                            Toast.makeText(freezeContext, it.message ?: "Tidak bisa ganti kamera di sini.", Toast.LENGTH_LONG).show()
                            project
                        }
                    }
                },
                onDone = { onSelectTab("ClipEdit") },
            )
            "RetouchWajah" -> HonestRetouchPanel(
                faceRetouchStrength = faceRetouchStrength,
                onChangeFaceSmooth = onChangeFaceSmooth,
                retouch = TimelineOps.retouchTag(activeEffects),
                onRetouch = { param, value -> onEditProject(true) { TimelineOps.setRetouch(it, param, value) } },
                face = FaceShape.of(activeEffects) ?: FaceShape(),
                faceNote = faceNote,
                onFace = { shape -> onEditProject(true) { FaceShape.set(it, shape) } },
                onFindFace = {
                    val at = position
                    val shape = FaceShape.of(activeEffects) ?: FaceShape()
                    faceNote = "Mencari wajah..."
                    freezeScope.launch {
                        // Looked for on the frame as it is without the retouch itself.
                        val found = withContext(Dispatchers.Default) {
                            runCatching {
                                TimelineExporter.Renderer(FaceShape.set(previewProject, null), 640).use { renderer ->
                                    val picture = renderer.frame(at)
                                    val frame = android.graphics.Bitmap.createBitmap(
                                        OtherExport.pixels(picture), picture.width, picture.height,
                                        android.graphics.Bitmap.Config.ARGB_8888,
                                    )
                                    FaceShape.find(frame, shape)
                                }
                            }.getOrNull()
                        }
                        faceNote = if (found == null) "Wajah tidak ditemukan di bingkai ini." else ""
                        if (found != null) onEditProject(true) { FaceShape.set(it, found) }
                    }
                },
                onDone = { onSelectTab("ClipEdit") },
            )
            "RekamAudio" -> RecordAudioPanel(
                onPausePlayback = { engine.pause() },
                onAttachRecording = onAttachAudioFile,
                onDone = { onSelectTab("Audio") },
            )
            "SfxPanel" -> InlineSfxPanel(
                onAddSfx = onAddSfx,
                onDone = { onSelectTab("Audio") },
            )
            "AudioInspector" -> {
                val targetAudio = audios.firstOrNull { it.id == inspectingAudioId }
                if (targetAudio != null) {
                    AudioTrackInspectorPanel(
                        audio = targetAudio,
                        onTune = { v, fIn, fOut, recordUndo -> onTuneAudio(targetAudio.id, v, fIn, fOut, recordUndo) },
                        onDelete = {
                            onDeleteAudio(targetAudio.id)
                            inspectingAudioId = null
                            onSelectTab("Audio")
                        },
                        onSplit = { onEditProject(true) { TimelineOps.splitAudio(it, targetAudio.id, position) } },
                        onDone = { onSelectTab("Audio") },
                        markerCount = project.markers.size,
                        onFindBeats = {
                            freezeScope.launch {
                                val beats = withContext(Dispatchers.Default) {
                                    runCatching {
                                        val samples = CaptionAudio.decodeLong(
                                            File(targetAudio.sourcePath),
                                            targetAudio.sourceOffset,
                                            (targetAudio.duration * targetAudio.playbackRate).coerceAtMost(600.0),
                                        )
                                        BeatDetector.detect(samples, LocalWhisper.SAMPLE_RATE)
                                    }.getOrNull()
                                }
                                if (beats.isNullOrEmpty()) {
                                    Toast.makeText(freezeContext, "Ketukan tidak ditemukan pada audio ini.", Toast.LENGTH_LONG).show()
                                } else {
                                    onEditProject(true) { TimelineOps.markBeats(it, targetAudio.id, beats) }
                                }
                            }
                        },
                        onClearMarkers = { onEditProject(true) { it.copy(markers = emptyList()) } },
                        onDuck = { level ->
                            if (level == null) {
                                onEditProject(true) { TimelineOps.updateAudio(it, targetAudio.id) { a -> a.copy(volumeKeys = emptyList()) } }
                            } else {
                                freezeScope.launch {
                                    val spans = withContext(Dispatchers.Default) { speechUnder(project, targetAudio) }
                                    val keys = Ducking.keys(spans, targetAudio.duration, targetAudio.volume, level)
                                    if (keys.isEmpty()) {
                                        Toast.makeText(freezeContext, "Tidak ada ucapan di bawah audio ini.", Toast.LENGTH_LONG).show()
                                    } else {
                                        onEditProject(true) { TimelineOps.updateAudio(it, targetAudio.id) { a -> a.copy(volumeKeys = keys) } }
                                    }
                                }
                            }
                        },
                    )
                } else {
                    LaunchedEffect(inspectingAudioId, audios.size) { onSelectTab("Audio") }
                    Column(
                        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Track audio tidak lagi tersedia.", color = StudioMuted, fontSize = 12.sp)
                        EditorPanelHeader("Audio", onDone = { onSelectTab("Audio") })
                    }
                }
            }
            "Rasio" -> {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(StudioSurface)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val ratios = listOf(
                        Triple("Asli", "Asli", 48.dp to 48.dp),
                        Triple("9:16", "9:16", 38.dp to 60.dp),
                        Triple("16:9", "16:9", 64.dp to 36.dp),
                        Triple("1:1", "1:1", 46.dp to 46.dp),
                        Triple("4:3", "4:3", 54.dp to 40.dp),
                        Triple("3:4", "3:4", 42.dp to 54.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        for ((label, ratioArg, dims) in ratios) {
                            val active = ratioChoiceLabel == label
                            Column(
                                Modifier.clickable {
                                    ratioChoiceLabel = label
                                    onSelectAspect(ratioArg)
                                },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(width = dims.first, height = dims.second)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(StudioElevated)
                                        .border(
                                            width = if (active) 1.5.dp else 0.dp,
                                            color = if (active) Color.White else Color.Transparent,
                                            shape = RoundedCornerShape(8.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when (label) {
                                        "Asli" -> CapCutIcons.AspectRatioBoxIcon(size = 18.dp, color = Color.White)
                                        else -> Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(label, color = if (active) Color.White else StudioMuted, fontSize = 11.sp)
                            }
                        }
                    }
                    EditorPanelHeader("Rasio Kanvas", onDone = { onSelectTab("Root") })
                }
            }
            else -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .background(StudioBlack)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (activeTab != "Root") {
                        val parentTab = when (activeTab) {
                            "KecepatanMenu" -> "ClipEdit"
                            else -> "Root"
                        }
                        Box(
                            Modifier
                                .width(38.dp)
                                .height(52.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(StudioElevated)
                                .clickable { onSelectTab(parentTab) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (activeTab == "KecepatanMenu") {
                                CapCutIcons.DoubleChevronLeftIcon(size = 18.dp, color = Color.White)
                            } else {
                                Text("‹", color = Color.White, fontSize = 24.sp)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                    }

                    // Each toolbar opens at its start: one shared position would carry a long clip
                    // toolbar's offset back to the root toolbar and hide its first tools.
                    val toolScroll = key(activeTab) { rememberScrollState() }
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(toolScroll),
                        horizontalArrangement = if (activeTab == "KecepatanMenu") Arrangement.SpaceAround else Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (activeTab) {
                            "ClipEdit" -> {
                                EditorBarIconItem("Bagi", { CapCutIcons.SplitClipIcon() }) { onSplitClip() }
                                listOf("Hapus\nkiri" to true, "Hapus\nkanan" to false).forEach { (label, left) ->
                                    EditorBarIconItem(label, { CapCutIcons.ScissorsNav(color = Color.White) }) {
                                        activeClip?.let { clip ->
                                            onEditProject(true) { TimelineOps.deleteSide(it, clip.id, position, left) }
                                        }
                                    }
                                }
                                EditorBarIconItem("Pangkas", { CapCutIcons.ScissorsNav(color = Color.White) }) { onSelectTab("Trim") }
                                if (activeClip?.let { MediaKind.isPhoto(it.sourcePath) } != true) {
                                    EditorBarIconItem("Kecepatan", { CapCutIcons.SpeedometerIcon() }) { onSelectTab("KecepatanMenu") }
                                }
                                EditorBarIconItem("Volume", { CapCutIcons.EditorActionIcon("volume") }) { onSelectTab("Volume") }
                                EditorBarIconItem("Filter", { CapCutIcons.EditorActionIcon("filter") }) { onSelectTab("Filter") }
                                EditorBarIconItem("Sesuaikan", { CapCutIcons.EditorActionIcon("adjust") }) { onSelectTab("Sesuaikan") }
                                EditorBarIconItem("Kurva &\nHSL", { CapCutIcons.EditorActionIcon("adjust") }) { onSelectTab("Warna") }
                                activeClip?.takeIf { !MediaKind.isPhoto(it.sourcePath) && !it.frozen }?.let { clip ->
                                    EditorBarIconItem(if (clip.stabilize) "Lepas\nstabil" else "Stabilkan", { CapCutIcons.EditorActionIcon("transform") }) {
                                        if (clip.stabilize) {
                                            onEditClip(clip.id, true) { unstabilised(it) }
                                        } else if (clip.motionX.isNotEmpty() || clip.motionY.isNotEmpty() || clip.motionScale.isNotEmpty()) {
                                            Toast.makeText(freezeContext, "Hapus dulu keyframe posisi dan skala klip ini.", Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(freezeContext, "Menganalisis gerak…", Toast.LENGTH_SHORT).show()
                                            freezeScope.launch {
                                                val still = withContext(Dispatchers.Default) { runCatching { stabilised(clip, canvasAspect) } }
                                                val result = still.getOrNull()
                                                if (result != null) {
                                                    onEditClip(clip.id, true) {
                                                        it.copy(stabilize = true, motionX = result.motionX, motionY = result.motionY, motionScale = result.motionScale)
                                                    }
                                                } else {
                                                    val message = if (still.isSuccess) "Klip ini sudah stabil." else "Gerak klip tidak bisa dibaca."
                                                    Toast.makeText(freezeContext, message, Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        }
                                    }
                                }
                                activeClip?.takeIf { !it.frozen }?.let { clip ->
                                    val framed = clip.focusX.isNotEmpty()
                                    EditorBarIconItem(if (framed) "Lepas\nbingkai" else "Bingkai\notomatis", { CapCutIcons.AspectRatioBoxIcon() }) {
                                        if (framed) {
                                            onEditClip(clip.id, true) { it.copy(focusX = emptyList(), focusY = emptyList(), reframeW = 1.0, reframeH = 1.0) }
                                        } else {
                                            Toast.makeText(freezeContext, "Mencari subjek…", Toast.LENGTH_SHORT).show()
                                            freezeScope.launch {
                                                val found = withContext(Dispatchers.Default) { runCatching { reframed(clip, canvasAspect) } }
                                                val result = found.getOrNull()
                                                if (result != null) {
                                                    onEditClip(clip.id, true) {
                                                        it.copy(focusX = result.focusX, focusY = result.focusY, reframeW = result.reframeW, reframeH = result.reframeH)
                                                    }
                                                } else {
                                                    val message = if (found.isSuccess) "Ubah Rasio aspek dulu: bentuk klip sudah sama dengan kanvas." else "Klip tidak bisa dibaca."
                                                    Toast.makeText(freezeContext, message, Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        }
                                    }
                                }
                                activeClip?.let { clip ->
                                    EditorBarIconItem(if (clip.cutout.isEmpty()) "Buang\nlatar" else "Kembalikan\nlatar", { CapCutIcons.RetouchFace(color = Color.White) }) {
                                        onEditClip(clip.id, true) { it.copy(cutout = if (it.cutout.isEmpty()) PersonCutout.KEY else "", bodyFx = "") }
                                    }
                                }
                                if (activeClip != null && activeClip.lane != 0u) {
                                    EditorBarIconItem("Campur", { CapCutIcons.EditorActionIcon("opacity") }) { onSelectTab("Campur") }
                                }
                                EditorBarIconItem("Putar/Cermin", { CapCutIcons.EditorActionIcon("transform") }) { onSelectTab("Transform") }
                                EditorBarIconItem("Potong\nbingkai", { CapCutIcons.EditorActionIcon("transform") }) { onSelectTab("Crop") }
                                EditorBarIconItem("Animasi", { ClipAnimationIcon() }) { onSelectTab("Animasi") }
                                EditorBarIconItem("Keyframe", { CapCutIcons.EditorActionIcon("transform") }) { onSelectTab("Keyframe") }
                                EditorBarIconItem("Opasitas", { CapCutIcons.EditorActionIcon("opacity") }) { onSelectTab("OpacityFade") }
                                EditorBarIconItem("Balik", { CapCutIcons.EditorActionIcon("reverse") }) { onToggleBalik() }
                                EditorBarIconItem("Bekukan", { CapCutIcons.EditorActionIcon("freeze") }) { onToggleFreeze() }
                                EditorBarIconItem("Topeng", { CapCutIcons.EditorActionIcon("mask") }) { onSelectTab("Topeng") }
                                EditorBarIconItem("Efek\ntubuh", { CapCutIcons.RetouchFace(color = Color.White) }) { onSelectTab("Tubuh") }
                                EditorBarIconItem("Cahaya", { CapCutIcons.EditorActionIcon("opacity") }) { onSelectTab("Cahaya") }
                                EditorBarIconItem("Kroma", { CapCutIcons.EditorActionIcon("mask") }) { onSelectTab("Kroma") }
                                EditorBarIconItem("Ubah\nsuara", { CapCutIcons.EditorActionIcon("record") }) { onSelectTab("PengubahSuara") }
                                EditorBarIconItem("Retouch", { CapCutIcons.RetouchFace(color = Color.White) }) { onSelectTab("RetouchWajah") }
                                EditorBarIconItem("Klip\npendek", { CapCutIcons.ScissorsNav(color = Color.White) }) { onSelectTab("Pendek") }
                                EditorBarIconItem("Duplikat", { CapCutIcons.EditorActionIcon("duplicate") }) { onDuplicateClip() }
                                EditorBarIconItem("Ganti", { CapCutIcons.EditorActionIcon("extract") }) {
                                    activeClip?.let { onReplaceClip(it.id) }
                                }
                                val layered = activeClip != null && activeClip.lane != 0u
                                EditorBarIconItem(if (layered) "Ke utama" else "Jadikan\noverlay", { CapCutIcons.EditorActionIcon("duplicate") }) {
                                    activeClip?.let { clip ->
                                        onSelectClip(clip.id)
                                        onEditProject(true) { TimelineOps.setOverlay(it, clip.id, !layered, clip.start) }
                                    }
                                }
                                activeClip?.takeIf { layered && SoundSync.canSync(it) }?.let { clip ->
                                    EditorBarIconItem("Sinkronkan\nsuara", { CapCutIcons.AudioNote() }) {
                                        val reference = SoundSync.reference(clips, clip)
                                        if (reference == null) {
                                            Toast.makeText(freezeContext, "Butuh klip utama dengan suara sebagai acuan.", Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(freezeContext, "Mendengarkan kedua rekaman...", Toast.LENGTH_SHORT).show()
                                            freezeScope.launch {
                                                val heard = withContext(Dispatchers.IO) { runCatching { soundLag(reference, clip) } }
                                                val lag = heard.getOrNull()
                                                val message = when {
                                                    heard.isFailure -> "Suara salah satu klip tidak bisa dibaca."
                                                    lag == null -> "Suara keduanya tidak cukup mirip untuk disejajarkan."
                                                    else -> {
                                                        var moved = false
                                                        onEditProject(true) { project ->
                                                            runCatching { SoundSync.place(project, reference.id, clip.id, lag.seconds) }
                                                                .onSuccess { moved = true }.getOrDefault(project)
                                                        }
                                                        if (moved) "Disejajarkan. Suara kamera kedua dimatikan." else "Rekaman kedua tidak bisa dipindahkan ke sana."
                                                    }
                                                }
                                                Toast.makeText(freezeContext, message, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                }
                                if (SoundSync.cameraLanes(clips).isNotEmpty()) {
                                    EditorBarIconItem("Sudut\nkamera", { CapCutIcons.EditorActionIcon("extract") }) {
                                        onSelectTab("SudutKamera")
                                    }
                                }
                                activeClip?.takeIf { layered }?.let { clip ->
                                    EditorBarIconItem("Ganti\nkamera", { CapCutIcons.EditorActionIcon("extract") }) {
                                        onEditProject(true) { project ->
                                            runCatching { SoundSync.switchAt(project, clip.id, position) }.getOrElse {
                                                Toast.makeText(freezeContext, it.message ?: "Tidak bisa ganti kamera di sini.", Toast.LENGTH_LONG).show()
                                                project
                                            }
                                        }
                                    }
                                }
                                EditorBarIconItem("Bingkai\nbeku", { CapCutIcons.EditorActionIcon("freeze") }) {
                                    activeClip?.let { clip ->
                                        val at = position
                                        freezeScope.launch {
                                            val still = withContext(Dispatchers.IO) { FreezeFrame.grab(freezeContext, clip, at) }
                                            if (still == null) {
                                                Toast.makeText(freezeContext, "Bingkai tidak bisa diambil dari klip ini.", Toast.LENGTH_LONG).show()
                                            } else {
                                                onEditProject(true) { TimelineOps.insertFreeze(it, clip.id, at, still) }
                                            }
                                        }
                                    }
                                }
                                EditorBarIconItem("Salin", { CapCutIcons.EditorActionIcon("duplicate") }) {
                                    copiedClip = activeClip?.copy()
                                }
                                copiedClip?.let { copied ->
                                    EditorBarIconItem("Tempel", { CapCutIcons.EditorActionIcon("duplicate") }) {
                                        onEditProject(true) { TimelineOps.pasteClip(it, copied, position) }
                                    }
                                    EditorBarIconItem("Tempel\ngaya", { CapCutIcons.EditorActionIcon("filter") }) {
                                        activeClip?.let { clip -> onEditProject(true) { TimelineOps.pasteAttributes(it, copied, clip.id) } }
                                    }
                                }
                                EditorBarIconItem("Warna ke\nsemua", { CapCutIcons.EditorActionIcon("filter") }) {
                                    activeClip?.let { clip -> onEditProject(true) { TimelineOps.applyGradeToAll(it, clip.id) } }
                                }
                                activeClip?.let { clip ->
                                    EditorBarIconItem(if (clip.off) "Aktifkan" else "Nonaktifkan", { CapCutIcons.EditorActionIcon("opacity") }) {
                                        onEditClip(clip.id, true) { it.copy(off = !it.off) }
                                    }
                                }
                                activeClip?.let { clip ->
                                    if (Timelines.compoundOf(project, clip) != null) {
                                        EditorBarIconItem("Buka\nmajemuk", { CapCutIcons.EditorActionIcon("extract") }) {
                                            onEditProject(true) { Timelines.openCompound(it, clip.id) }
                                            onSeek(0.0)
                                        }
                                        EditorBarIconItem("Urai\nmajemuk", { CapCutIcons.EditorActionIcon("extract") }) {
                                            onEditProject(true) { Timelines.uncompound(it, clip.id) }
                                        }
                                    } else if (clip.lane == 0u) {
                                        EditorBarIconItem("Klip\nmajemuk", { CapCutIcons.EditorActionIcon("duplicate") }) {
                                            compound.group(setOf(clip.id))
                                        }
                                    }
                                }
                                EditorBarIconItem("Pilih\nbanyak", { CapCutIcons.EditorActionIcon("duplicate") }) {
                                    picked = setOfNotNull(activeClip?.id)
                                }
                                EditorBarIconItem("Hapus", { CapCutIcons.TrashBinIcon() }) { onDeleteClip() }
                            }
                            "KecepatanMenu" -> {
                                EditorBarIconItem("Normal", { CapCutIcons.SpeedNormalGraphIcon() }) { onSelectTab("KecepatanNormal") }
                                EditorBarIconItem("Efek\nkecepatan", { CapCutIcons.SpeedometerIcon() }) { onSelectTab("KecepatanKurva") }
                                activeClip?.takeIf { !MediaKind.isPhoto(it.sourcePath) && !it.frozen }?.let { clip ->
                                    EditorBarIconItem("Velocity\nketukan", { CapCutIcons.SpeedCurveGraphIcon(color = Color.White) }) {
                                        rampOnBeats(clip)
                                    }
                                    EditorBarIconItem(if (clip.smooth) "Halus\naktif" else "Gerak\nhalus", { CapCutIcons.SpeedNormalGraphIcon() }) {
                                        onEditClip(clip.id, true) { it.copy(smooth = !it.smooth) }
                                        if (!clip.smooth && !EditOps.isSlowed(clip)) {
                                            Toast.makeText(freezeContext, "Bekerja saat klip diperlambat.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            "Teks" -> {
                                EditorBarIconItem("Tambahkan\nteks", { CapCutIcons.TextAddAIcon() }) {
                                    openText()
                                }
                                TrackItem()
                                if (LocalWhisper.available) {
                                    EditorBarIconItem("Subtitle\notomatis", { CapCutIcons.CaptionsCc() }) {
                                        onSelectTab("SubtitleLokal")
                                    }
                                }
                                EditorBarIconItem("Subtitle\nSRT", { CapCutIcons.CaptionsCc() }) { onSelectTab("SubtitleSrt") }
                                EditorBarIconItem("Terjemah\nsubtitle", { CapCutIcons.CaptionsCc() }) { onSelectTab("Terjemah") }
                                Text(
                                    if (texts.isEmpty()) "Ketuk Tambahkan teks untuk menulis" else "${captions.size + stickers.size} teks aktif (ketuk di timeline untuk edit)",
                                    color = StudioMuted,
                                    fontSize = 11.sp,
                                )
                            }
                            "Audio" -> {
                                EditorBarIconItem("Online", { CapCutIcons.AudioNote() }) { onOpenLibrary() }
                                EditorBarIconItem("Teks ke\nsuara", { CapCutIcons.EditorActionIcon("record") }) { onSelectTab("TeksSuara") }
                                EditorBarIconItem("Suara", { CapCutIcons.AudioNote() }) { onPickAudio() }
                                EditorBarIconItem("Rekam", { CapCutIcons.EditorActionIcon("record") }) { onSelectTab("RekamAudio") }
                                EditorBarIconItem("Ekstrak", { CapCutIcons.EditorActionIcon("extract") }) { onExtractAudio() }
                                EditorBarIconItem("Kurangi noise", { AudioDenoiseIcon() }) { onSelectTab("NoiseReduction") }
                                EditorBarIconItem("SFX", { CapCutIcons.MagicStar() }) { onSelectTab("SfxPanel") }
                                if (LocalWhisper.available) {
                                    EditorBarIconItem("Lirik\notomatis", { CapCutIcons.CaptionsCc() }) { onSelectTab("Lirik") }
                                }
                            }
                            else -> {
                                TrackItem()
                                EditorBarIconItem("Edit", { CapCutIcons.ScissorsNav(color = Color.White) }) { onSelectTab("ClipEdit") }
                                EditorBarIconItem("Audio", { CapCutIcons.AudioNote() }) { onSelectTab("Audio") }
                                EditorBarIconItem("Teks", { CapCutIcons.TextT() }) { onSelectTab("Teks") }
                                EditorBarIconItem("Stiker", { CapCutIcons.PeeledStickerIcon() }) { openSticker() }
                                EditorBarIconItem("Efek", { CapCutIcons.MagicStar() }) { onSelectTab("EfekGrid") }
                                EditorBarIconItem("Transisi", { ClipTransitionIcon() }) {
                                    tappedCut = null
                                    onSelectTab("Transisi")
                                }
                                EditorBarIconItem("Penanda", { CapCutIcons.MagicStar() }) {
                                    onEditProject(true) { TimelineOps.toggleMarker(it, position) }
                                }
                                EditorBarIconItem("Overlay", { CapCutIcons.EditorActionIcon("duplicate") }) { onSelectTab("Overlay") }
                                EditorBarIconItem("Filter", { CapCutIcons.EditorActionIcon("filter") }) { onSelectTab("Filter") }
                                EditorBarIconItem("Sesuaikan", { CapCutIcons.EditorActionIcon("adjust") }) { onSelectTab("Sesuaikan") }
                                EditorBarIconItem("Rasio aspek", { CapCutIcons.AspectRatioBoxIcon() }) { onSelectTab("Rasio") }
                                EditorBarIconItem("Latar", { CapCutIcons.AspectRatioBoxIcon() }) { onSelectTab("Latar") }
                                EditorBarIconItem("Rekam\nvideo", { CapCutIcons.EditorActionIcon("record") }) {
                                    engine.pause()
                                    val folder = File(freezeContext.filesDir, "recordings").apply { mkdirs() }
                                    val file = File(folder, "${System.currentTimeMillis()}_Rekaman.mp4")
                                    recordingPath = file.absolutePath
                                    runCatching {
                                        camera.launch(FileProvider.getUriForFile(freezeContext, "${freezeContext.packageName}.files", file))
                                    }.onFailure { Toast.makeText(freezeContext, "Tidak ada aplikasi kamera.", Toast.LENGTH_LONG).show() }
                                }
                                EditorBarIconItem(if (ScreenRecording.running) "Stop\nrekam" else "Rekam\nlayar", { CapCutIcons.EditorActionIcon("record") }) {
                                    engine.pause()
                                    screenRecorder()
                                }
                                EditorBarIconItem("Gambar", { CapCutIcons.EditorActionIcon("mask") }) {
                                    engine.pause()
                                    drawing = true
                                }
                                EditorBarIconItem("Linimasa", { CapCutIcons.EditorActionIcon("duplicate") }) { onSelectTab("Linimasa") }
                                EditorBarIconItem("Trek", { CapCutIcons.EditorActionIcon("mask") }) { onSelectTab("Trek") }
                                EditorBarIconItem("Bin\nmedia", { CapCutIcons.EditorActionIcon("duplicate") }) {
                                    engine.pause()
                                    showBin = true
                                }
                                EditorBarIconItem(guides.label, { CapCutIcons.AspectRatioBoxIcon() }) {
                                    guides = guides.next()
                                    editorPrefs.edit().putInt("guides", guides.ordinal).apply()
                                }
                                EditorBarIconItem(if (showScopes) "Tutup\nskop" else "Skop\nwarna", { CapCutIcons.EditorActionIcon("adjust") }) {
                                    showScopes = !showScopes
                                }
                                EditorBarIconItem("Lapisan\nwarna", { CapCutIcons.EditorActionIcon("adjust") }) {
                                    val start = position.coerceIn(0.0, (duration - 0.3).coerceAtLeast(0.0))
                                    onEditProject(true) {
                                        val added = EditOps.addText(it, AdjustLayer.LABEL, start, 3.0, AdjustLayer().encode())
                                        selectedElementId = added.texts.last().id
                                        added
                                    }
                                    onSelectTab("LapisanWarna")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorBarIconItem(
    label: String,
    icon: @Composable () -> Unit,
    showNewBadge: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(Modifier.padding(top = 2.dp, end = if (showNewBadge) 8.dp else 0.dp)) {
                icon()
            }
            if (showNewBadge) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF00C2D1))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text("New", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            label,
            color = Color.White,
            fontSize = 10.sp,
            textAlign = TextAlign.Center,
            lineHeight = 12.sp,
            maxLines = 2,
        )
    }
}


/** A photo clip's preview with the same colour sliders and filters the export applies (sharpen excluded). */
/** A still cut, mirrored and turned as the exporters do it. */
/** Mask and chroma key, after cropping as in the export: removed pixels are see-through. */
private fun mattedStill(clip: ClipView, picture: android.graphics.Bitmap): android.graphics.Bitmap {
    if (clip.mask.isEmpty() && clip.chroma.isEmpty()) return picture
    val w = picture.width
    val h = picture.height
    val pixels = IntArray(w * h)
    picture.getPixels(pixels, 0, w, 0, 0, w, h)
    val shape = MaskShape.parse(clip.mask)
    for (i in pixels.indices) {
        val color = pixels[i]
        if (!EditOps.keepPixel(clip, i % w, i / w, w, h, color shr 16 and 255, color shr 8 and 255, color and 255)) {
            pixels[i] = 0
        } else if (shape != null) {
            val covered = shape.coverage(i % w + 0.5f, i / w + 0.5f, w, h)
            pixels[i] = (color and 0x00FFFFFF) or (((color ushr 24) * covered).roundToInt() shl 24)
        }
    }
    return android.graphics.Bitmap.createBitmap(pixels, w, h, android.graphics.Bitmap.Config.ARGB_8888)
}

private fun framedStill(clip: ClipView, picture: android.graphics.Bitmap): android.graphics.Bitmap {
    val rect = Framing.sourceCrop(clip) ?: CropRect.FULL
    val w = (picture.width * rect.width).roundToInt().coerceIn(1, picture.width)
    val h = (picture.height * rect.height).roundToInt().coerceIn(1, picture.height)
    val matrix = android.graphics.Matrix().apply {
        postScale(if (Framing.mirrorX(clip)) -1f else 1f, if (Framing.mirrorY(clip)) -1f else 1f)
        postRotate(Framing.degrees(clip).toFloat())
    }
    return android.graphics.Bitmap.createBitmap(
        picture,
        (picture.width * rect.left).roundToInt().coerceIn(0, picture.width - w),
        (picture.height * rect.top).roundToInt().coerceIn(0, picture.height - h),
        w,
        h,
        matrix,
        true,
    )
}

private fun gradedStill(clip: ClipView): android.graphics.Bitmap? {
    val photo = FrameCache.loadPhoto(clip.sourcePath, 720) ?: return null
    val grade = ColorGrade.params(clip)
    val contrast = (1f + clip.contrast) / (1.0001f - clip.contrast)
    val saturation = 1f + clip.saturation / 100f
    val look = PackArt.table(clip.filterName)
    val tool = ColorTools.table(clip.curves, clip.hsl)
    val lamp = Lamp.parse(clip.light)
    if (look == null && tool == null && lamp == null && grade.isIdentity && clip.brightness == 0f && clip.contrast == 0f && clip.saturation == 0f) return photo
    val w = photo.width
    val h = photo.height
    val pixels = IntArray(w * h)
    photo.getPixels(pixels, 0, w, 0, 0, w, h)
    val rgb = FloatArray(3)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val color = pixels[y * w + x]
            for (c in 0..2) {
                val value = (color shr (16 - 8 * c) and 255) / 255f
                rgb[c] = (contrast * (value + clip.brightness - 0.5f) + 0.5f).coerceIn(0f, 1f)
            }
            val grey = 0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2]
            for (c in 0..2) rgb[c] = (grey + (rgb[c] - grey) * saturation).coerceIn(0f, 1f)
            if (look != null) PackArt.apply(look, clip.filterIntensity, rgb)
            if (tool != null) PackArt.apply(tool, 1f, rgb)
            ColorGrade.pixel(rgb, grade, (x + 0.5f) / w, (y + 0.5f) / h)
            lamp?.shade(rgb, x + 0.5f, y + 0.5f, w, h)
            pixels[y * w + x] = (color and 0xFF000000.toInt()) or
                ((rgb[0] * 255f + 0.5f).toInt() shl 16) or
                ((rgb[1] * 255f + 0.5f).toInt() shl 8) or
                (rgb[2] * 255f + 0.5f).toInt()
        }
    }
    return android.graphics.Bitmap.createBitmap(pixels, w, h, android.graphics.Bitmap.Config.ARGB_8888)
}
