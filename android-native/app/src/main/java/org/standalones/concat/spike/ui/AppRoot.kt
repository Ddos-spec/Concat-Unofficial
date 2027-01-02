package org.standalones.concat.spike

import org.standalones.concat.spike.TeleprompterScreen
import uniffi.concat_mobile.TimelineOps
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.VideoInfo
import uniffi.concat_mobile.Engine
import uniffi.concat_mobile.TemplateSlot
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.StickerPlacement
import uniffi.concat_mobile.stickerPlacement

@Composable
internal fun CapCutAppRoot(
    engine: Engine,
    initialImportPath: String?,
    sharedCapCutUrl: String?,
    onConsumeSharedUrl: () -> Unit,
    copyIn: (Uri) -> File,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Navigation States: "Home" | "SemuaAlat" | "Photo" | "Desktop" | "Catalog" | "Profile" | "Templates" | "TemplateDetail" | "SlotPicker" | "Editor" | "ExportModal"
    var currentScreen by remember { mutableStateOf("Home") }
    var previousScreenBeforePhoto by remember { mutableStateOf("Home") }
    var previousScreenBeforeSub by remember { mutableStateOf("Home") }
    var clips by remember { mutableStateOf(engine.clips()) }
    var texts by remember { mutableStateOf(engine.texts()) }
    var audios by remember { mutableStateOf(engine.audios()) }
    var selectedClipId by remember { mutableStateOf(clips.firstOrNull()?.id) }
    var activeEffects by remember { mutableStateOf(engine.activeEffectsList()) }
    var duration by remember { mutableStateOf(engine.duration()) }
    var video by remember { mutableStateOf(engine.video()) }
    var position by remember { mutableStateOf(0.0) }
    var playing by remember { mutableStateOf(false) }
    var seekJob by remember { mutableStateOf<Job?>(null) }
    var lastUserTransportMs by remember { mutableStateOf(0L) }
    var canUndo by remember { mutableStateOf(engine.canUndo()) }
    var canRedo by remember { mutableStateOf(engine.canRedo()) }
    var allVideoMuted by remember { mutableStateOf(engine.allVideoMuted()) }
    var isFullscreenPreview by remember { mutableStateOf(false) }
    var engineRevision by remember { mutableStateOf(0) }

    // Editor Workspace State
    var activeEditorTab by remember { mutableStateOf("Root") }
    var selectedAspect by remember { mutableStateOf("9:16") }
    var isOriginalAspectChoice by remember { mutableStateOf(true) }
    var faceRetouchStrength by remember { mutableStateOf(0f) }
    var exportRes by remember { mutableStateOf("1080P") }
    var exportFps by remember { mutableStateOf(60) }
    var exportHevc by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf(0f) }
    var exportedVideo by remember { mutableStateOf<Uri?>(null) }
    var showOpenLibrary by remember { mutableStateOf(false) }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    var replaceTarget by remember { mutableStateOf<String?>(null) }

    // Draft Thumbnail & Persistence
    var draftThumbnail by remember { mutableStateOf<ImageBitmap?>(null) }
    var draftReady by remember { mutableStateOf(false) }
    var showProjectDialog by remember { mutableStateOf(false) }
    // The project library: which one the editor has open, and the list the home screen shows.
    var projectId by rememberSaveable { mutableStateOf(ProjectDraftStore.currentId(context.filesDir)) }
    var relinkId by rememberSaveable { mutableStateOf<String?>(null) }
    var projects by remember { mutableStateOf(emptyList<ProjectSummary>()) }
    var libraryRevision by remember { mutableStateOf(0) }
    var startFresh by remember { mutableStateOf(false) }

    // Real Video Frame Thumbnails extracted from device video
    val extractedFrames = remember { mutableStateListOf<ImageBitmap>() }

    // Template State
    val templateCatalog = remember { mutableStateListOf<CapCutTemplateMeta>() }
    var selectedTemplate by remember { mutableStateOf(Engine.blankTemplate()) }
    val activeSlots = remember { mutableStateListOf<TemplateSlot>() }
    var activeSlotCursor by remember { mutableStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<CapCutFeedItem>?>(null) }
    var searchLoading by remember { mutableStateOf(false) }

    // Real CapCut feed (categories + cards come from capcut.com/template, never hardcoded)
    val feedCategories = remember { mutableStateListOf<CapCutFeedCategory>() }
    val feedItems = remember { mutableStateMapOf<String, List<CapCutFeedItem>>() }
    val feedCursors = remember { mutableMapOf<String, CapCutFeedCursor>() }
    val feedMore = remember { mutableStateMapOf<String, Boolean>() }
    var templateTab by remember { mutableStateOf(TAB_CAPCUT) }
    var analyzingTemplateId by remember { mutableStateOf<String?>(null) }
    var applyingSlots by remember { mutableStateOf(false) }
    var feedConnected by remember { mutableStateOf(false) }
    var feedLoading by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var feedTag by remember { mutableStateOf("") }
    val prefs = remember { context.getSharedPreferences("concat_prefs", Context.MODE_PRIVATE) }

    fun connectFeed() {
        if (feedLoading) return
        feedLoading = true
        feedError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { CapCutFeedClient.fetchHome() } }
            val home = result.getOrNull()
            if (home != null) {
                feedCategories.clear()
                feedCategories.addAll(home.categories)
                feedItems.clear()
                feedCursors.clear()
                feedMore.clear()
                val roots = home.categories.map { "/template/${it.tagId}" }
                for (cat in home.categories) {
                    val first = home.byTag[cat.tagId].orEmpty()
                    feedItems[cat.tagId] = first
                    // Trending continues into every other category once its own pages run out.
                    val extra = if (cat.tagId == "editors-pick") roots.filter { it != "/template/editors-pick" } else emptyList()
                    feedCursors[cat.tagId] = CapCutFeedCursor("/template/${cat.tagId}", first, extra)
                    feedMore[cat.tagId] = true
                }
                feedTag = home.categories.first().tagId
                feedConnected = true
                prefs.edit().putBoolean("capcut_connected", true).apply()
            } else {
                feedConnected = false
                feedError = result.exceptionOrNull()?.message ?: "Gagal terhubung ke CapCut."
            }
            feedLoading = false
        }
    }

    fun loadMoreFeed() {
        val tag = feedTag
        if (tag.isBlank() || feedLoading || feedMore[tag] == false) return
        feedLoading = true
        feedError = null
        val cursor = feedCursors[tag] ?: run { feedLoading = false; return }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var fresh = emptyList<CapCutFeedItem>()
                    var rounds = 0
                    while (fresh.isEmpty() && !cursor.exhausted && rounds < 4) {
                        fresh = cursor.next()
                        rounds++
                    }
                    fresh
                }
            }
            val fresh = result.getOrNull()
            if (fresh != null) {
                if (fresh.isNotEmpty()) feedItems[tag] = feedItems[tag].orEmpty() + fresh
                feedMore[tag] = !cursor.exhausted
            } else {
                feedError = result.exceptionOrNull()?.message ?: "Gagal memuat template."
            }
            feedLoading = false
        }
    }

    var pendingTool by remember { mutableStateOf<String?>(null) }
    var photoFile by remember { mutableStateOf<File?>(null) }
    var photoCoverMode by remember { mutableStateOf(false) }
    var photoIsCoverDraft by remember { mutableStateOf(false) }

    fun syncFromEngine() {
        clips = engine.clips()
        texts = engine.texts()
        audios = engine.audios()
        if (selectedClipId == null || clips.none { it.id == selectedClipId }) {
            selectedClipId = clips.firstOrNull()?.id
        }
        activeEffects = engine.activeEffectsList()
        duration = engine.duration()
        video = engine.video()
        canUndo = engine.canUndo()
        canRedo = engine.canRedo()
        allVideoMuted = engine.allVideoMuted()
        selectedAspect = aspectLabelFor(video)
        faceRetouchStrength = engine.faceSmoothValue().toFloat().coerceIn(0f, 100f)
        engineRevision++
        if (engine.takeLockNotice()) {
            Toast.makeText(context, "Trek terkunci. Buka kuncinya di menu Trek.", Toast.LENGTH_SHORT).show()
        }
    }

    fun useProjectId(id: String) {
        projectId = id
        ProjectDraftStore.setCurrent(context.filesDir, id)
    }

    fun blankProject() = EditProject(emptyList(), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 60.0))

    /** Saves the open project and puts [next] in the editor under [id]. */
    fun switchProject(id: String, next: EditProject) {
        // All on the main thread with nothing suspending, so no autosave can write one project
        // under the other's id.
        val leaving = engine.exportProject()
        if (leaving.clips.isNotEmpty() || leaving.timelines.isNotEmpty()) {
            ProjectDraftStore.save(context.filesDir, leaving, projectId)
        }
        engine.loadProject(next)
        useProjectId(id)
        position = 0.0
        playing = false
        selectedClipId = null
        activeEditorTab = "Root"
        isOriginalAspectChoice = true
        syncFromEngine()
        libraryRevision++
    }

    fun openProject(id: String): Boolean {
        if (id == projectId && engine.clips().isNotEmpty()) return true
        val saved = ProjectDraftStore.load(context.filesDir, id) ?: return false
        switchProject(id, saved)
        return true
    }

    fun openSaved(id: String) {
        if (openProject(id)) {
            selectedAspect = aspectLabelFor(engine.video())
            currentScreen = "Editor"
        } else {
            Toast.makeText(context, "Media proyek ini sudah tidak ada.", Toast.LENGTH_LONG).show()
        }
    }

    relinkId?.let { id ->
        RelinkDialog(
            projectId = id,
            onCopyIn = copyIn,
            onOpen = {
                relinkId = null
                openSaved(id)
            },
            onDismiss = { relinkId = null },
        )
    }

    var launchVideoPick: () -> Unit = {}
    var launchImagePick: () -> Unit = {}

    fun openCoverMaker(fromScreen: String) {
        engine.pause()
        previousScreenBeforePhoto = fromScreen
        photoCoverMode = true
        val targetClip = clips.firstOrNull { it.id == selectedClipId } ?: clips.firstOrNull()
        if (targetClip != null) {
            scope.launch {
                val dest = File(context.cacheDir, "cover_draft_${System.currentTimeMillis()}.png")
                val extracted = withContext(Dispatchers.IO) {
                    ProjectDraftStore.extractFrameToPng(targetClip, position, dest)
                }
                if (extracted != null) {
                    if (photoIsCoverDraft) photoFile?.takeIf { it.parentFile == context.cacheDir }?.delete()
                    photoIsCoverDraft = true
                    photoFile = extracted
                    currentScreen = "Photo"
                } else {
                    launchImagePick()
                }
            }
        } else {
            launchImagePick()
        }
    }

    fun runEditorTool(tool: String) {
        if (engine.clips().isEmpty()) {
            pendingTool = tool
            launchVideoPick()
            return
        }
        when (tool) {
            "AutoCut" -> {
                scope.launch {
                    val job = coroutineContext[Job]
                    val result = withContext(Dispatchers.IO) {
                        runCatching { engine.autoCutScenes { job?.isActive == false } }
                    }
                    result.onSuccess { outcome ->
                        syncFromEngine()
                        activeEditorTab = "ClipEdit"
                        currentScreen = "Editor"
                        val skipped = if (outcome.skippedClips > 0) " (${outcome.skippedClips} klip dilewati)" else ""
                        Toast.makeText(context, "${outcome.cuts} potongan terdeteksi$skipped", Toast.LENGTH_LONG).show()
                    }.onFailure { error ->
                        if (error is java.util.concurrent.CancellationException) throw error
                        Toast.makeText(context, error.message ?: "AutoCut gagal dijalankan", Toast.LENGTH_LONG).show()
                    }
                }
            }
            else -> {
                activeEditorTab = editorPanelForTool(tool) ?: "ClipEdit"
                currentScreen = "Editor"
            }
        }
    }

    fun prepareSlotsForTemplate(tpl: CapCutTemplateMeta) {
        selectedTemplate = tpl
        activeSlots.clear()
        activeSlotCursor = 0
        tpl.slotDurations.forEachIndexed { idx, dur ->
            activeSlots.add(
                TemplateSlot(
                    index = idx + 1,
                    durationSec = dur,
                    assignedFile = null,
                    assignedName = "",
                )
            )
        }
    }

    fun openListedTemplate(rawInput: String) {
        val target = rawInput.trim()
        if (target.isBlank()) return
        val looksLikeCapCut = target.contains("capcut.com", ignoreCase = true) ||
            target.matches(Regex("""\d{15,22}"""))
        if (looksLikeCapCut) {
            Toast.makeText(context, "Membaca template CapCut...", Toast.LENGTH_SHORT).show()
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { engine.resolveCapCutUrl(target) } }
                val meta = result.getOrNull()
                if (meta != null) {
                    if (templateCatalog.none { it.id == meta.id }) templateCatalog.add(0, meta)
                    selectedTemplate = meta
                    currentScreen = "TemplateDetail"
                } else {
                    val reason = result.exceptionOrNull()?.message ?: "Tautan belum dapat dibaca."
                    Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        // Plain keyword search: filter loaded catalog & search CapCut listings online.
        searchQuery = target
        searchLoading = true
        scope.launch {
            if (!feedConnected) {
                val home = withContext(Dispatchers.IO) { runCatching { CapCutFeedClient.fetchHome() }.getOrNull() }
                if (home != null) {
                    feedCategories.clear()
                    feedCategories.addAll(home.categories)
                    feedItems.clear()
                    feedCursors.clear()
                    feedMore.clear()
                    val roots = home.categories.map { "/template/${it.tagId}" }
                    for (cat in home.categories) {
                        val first = home.byTag[cat.tagId].orEmpty()
                        feedItems[cat.tagId] = first
                        val extra = if (cat.tagId == "editors-pick") roots.filter { it != "/template/editors-pick" } else emptyList()
                        feedCursors[cat.tagId] = CapCutFeedCursor("/template/${cat.tagId}", first, extra)
                        feedMore[cat.tagId] = true
                    }
                    feedTag = home.categories.first().tagId
                    feedConnected = true
                    prefs.edit().putBoolean("capcut_connected", true).apply()
                }
            }
            val cats = feedCategories.toList()
            val loaded = feedItems.values.flatten().distinctBy { it.id }
            val found = withContext(Dispatchers.IO) {
                runCatching { CapCutFeedClient.searchCatalog(target, cats, loaded) }
                    .getOrElse { CapCutFeedClient.filterItems(target, loaded) }
            }
            if (searchQuery.trim() == target) {
                searchResults = found
                searchLoading = false
            }
        }
    }

    fun openFeedItem(item: CapCutFeedItem) {
        Toast.makeText(context, "Membaca template CapCut...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val resolved = withContext(Dispatchers.IO) { runCatching { engine.resolveCapCutUrl(item.templateUrl) }.getOrNull() }
            val merged = CapCutTemplateMeta(
                id = resolved?.id?.ifBlank { item.id } ?: item.id,
                title = resolved?.title?.takeIf { it.isNotBlank() && !it.startsWith("Template #") }
                    ?: item.title.ifBlank { "Template #${item.id}" },
                author = resolved?.author.orEmpty(),
                usageText = resolved?.usageText?.ifBlank {
                    if (item.useCount > 0) "${formatCount(item.useCount)} uses" else ""
                } ?: if (item.useCount > 0) "${formatCount(item.useCount)} uses" else "",
                ratio = EditOps.normalizeAspectRatio(resolved?.ratio?.ifBlank { item.ratio } ?: item.ratio),
                totalDurationSec = resolved?.totalDurationSec?.takeIf { it > 0.5 }
                    ?: (item.durationMs / 1000.0).coerceAtLeast(1.0),
                slotDurations = resolved?.slotDurations.orEmpty(),
                speedPreset = resolved?.speedPreset ?: "Normal",
                beatSync = resolved?.beatSync.orEmpty(),
                effects = resolved?.effects.orEmpty(),
                previewVideoUrl = resolved?.previewVideoUrl?.ifBlank { item.videoUrl } ?: item.videoUrl,
                segmentCount = resolved?.segmentCount?.takeIf { it > 0 } ?: item.clips,
                likeCount = resolved?.likeCount?.takeIf { it >= 0 } ?: item.likeCount,
            )
            if (templateCatalog.none { it.id == merged.id }) templateCatalog.add(0, merged)
            selectedTemplate = merged
            currentScreen = "TemplateDetail"
        }
    }

    // Rebuild filmstrip only from the media currently in the timeline.
    // Capture immutable values so changes to source offsets or duration refresh the frames.
    val filmstripSources = clips.map { Triple(it.sourcePath, it.sourceOffset, it.duration) }
    LaunchedEffect(filmstripSources) {
        extractedFrames.clear()
        val frames = withContext(Dispatchers.IO) {
            val result = mutableListOf<ImageBitmap>()
            for ((path, sourceOffset, clipDuration) in filmstripSources.take(8)) {
                if (path.isBlank() || !File(path).isFile) continue
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(path)
                    val sourceDurationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    for (index in 0 until 5) {
                        val seconds = sourceOffset + clipDuration.coerceAtLeast(0.0) * (index + 0.5) / 5.0
                        val requestedMs = (seconds * 1000).toLong().coerceAtLeast(0L)
                        val positionMs = if (sourceDurationMs > 0) requestedMs.coerceAtMost(sourceDurationMs - 1) else requestedMs
                        val bitmap = retriever.getFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (bitmap != null) {
                            val scaled = Bitmap.createScaledBitmap(bitmap, 160, 160, true)
                            if (scaled !== bitmap) bitmap.recycle()
                            result.add(scaled.asImageBitmap())
                        }
                    }
                } catch (_: Exception) {
                    // Leave the strip empty for unreadable sources instead of using another video.
                } finally {
                    runCatching { retriever.release() }
                }
            }
            result
        }
        extractedFrames.addAll(frames)
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            pendingTool = null
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
            if (file == null) {
                pendingTool = null
                Toast.makeText(context, "Video tidak dapat dibaca. Coba pilih ulang.", Toast.LENGTH_LONG).show()
                return@launch
            }
            if (currentScreen == "SlotPicker" && activeSlotCursor in activeSlots.indices) {
                val slot = activeSlots[activeSlotCursor]
                val videoSec = withContext(Dispatchers.IO) {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(file.absolutePath)
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000.0 }
                    } catch (_: Exception) {
                        null
                    } finally {
                        runCatching { r.release() }
                    }
                }
                if (videoSec == null || videoSec <= 0.1) {
                    file.delete()
                    Toast.makeText(context, "Video tidak valid atau terlalu pendek.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val targetSlotDur = selectedTemplate.slotDurations.getOrElse(activeSlotCursor) { slot.durationSec }
                val fittedDur = if (videoSec + 0.05 < targetSlotDur) {
                    Toast.makeText(
                        context,
                        "Klip disesuaikan ke %.1f dtk untuk slot %d".format(videoSec, slot.index),
                        Toast.LENGTH_SHORT,
                    ).show()
                    videoSec
                } else {
                    targetSlotDur
                }
                val replacedFile = slot.assignedFile
                activeSlots[activeSlotCursor] = slot.copy(
                    durationSec = fittedDur,
                    assignedFile = file,
                    assignedName = file.name.substringAfter("_", file.name),
                )
                if (replacedFile != null && activeSlots.none { it.assignedFile?.absolutePath == replacedFile.absolutePath }) {
                    replacedFile.delete()
                }
                if (activeSlotCursor < activeSlots.lastIndex) activeSlotCursor++
            } else {
                val imported = withContext(Dispatchers.IO) { runCatching { engine.importVideo(file.absolutePath) } }
                if (imported.isFailure) {
                    file.delete()
                    pendingTool = null
                    Toast.makeText(context, imported.exceptionOrNull()?.message ?: "Video gagal dimuat.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                isOriginalAspectChoice = true
                syncFromEngine()
                // The canvas follows the real video (CapCut's "Asli"), not a hardcoded 9:16.
                selectedAspect = aspectLabelFor(engine.video())
                val tool = pendingTool
                pendingTool = null
                if (tool != null) runEditorTool(tool) else currentScreen = "Editor"
            }
        }
    }
    // Several videos and photos at once, added to the main track in the order picked.
    val projectPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isEmpty()) {
            pendingTool = null
            startFresh = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val previousId = projectId
            val fresh = startFresh && engine.holdsWork()
            startFresh = false
            if (fresh) switchProject(ProjectDraftStore.newId(), blankProject())
            var added = 0
            var problem: String? = null
            for (uri in uris) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val file = copyIn(uri)
                        runCatching { engine.importVideo(file.absolutePath) }.onFailure { file.delete() }.getOrThrow()
                    }
                }.onSuccess { added++ }.onFailure { problem = it.message ?: "Media gagal dimuat." }
            }
            problem?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            if (added == 0) {
                pendingTool = null
                // Nothing came in: go back to the project that was open.
                if (fresh) openProject(previousId)
                return@launch
            }
            isOriginalAspectChoice = true
            syncFromEngine()
            selectedAspect = aspectLabelFor(engine.video())
            val tool = pendingTool
            pendingTool = null
            if (tool != null) runEditorTool(tool) else currentScreen = "Editor"
        }
    }
    // New media for one of the user's saved templates, taken in the order it was picked.
    var pendingTemplate by rememberSaveable { mutableStateOf<String?>(null) }
    val templateMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        val id = pendingTemplate
        pendingTemplate = null
        if (id == null || uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val filled = withContext(Dispatchers.IO) {
                runCatching {
                    val media = uris.map { uri ->
                        val file = copyIn(uri)
                        val seconds = if (MediaKind.isPhoto(file.absolutePath)) 0.0 else mediaSeconds(file)
                        SlotMedia(file.absolutePath, file.name, seconds)
                    }
                    TemplateStore.fill(context.filesDir, id, media)
                }
            }
            filled.onSuccess {
                switchProject(ProjectDraftStore.newId(), it)
                selectedAspect = aspectLabelFor(engine.video())
                currentScreen = "Editor"
            }.onFailure { Toast.makeText(context, it.message ?: "Templat gagal dipakai.", Toast.LENGTH_LONG).show() }
        }
    }
    // Any video of the user's becomes a template: its cuts are the slots, its sound the music.
    val templateVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Toast.makeText(context, "Menganalisis potongan video...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val made = withContext(Dispatchers.IO) {
                runCatching {
                    val file = copyIn(uri)
                    val found = org.standalones.concat.spike.TemplateCutDetector.detectWithAudio(
                        context.cacheDir, file.absolutePath, 0, 0.0,
                    )
                    val probe = MediaMetadataRetriever()
                    val ratio = try {
                        probe.setDataSource(file.absolutePath)
                        fun read(key: Int) = probe.extractMetadata(key)?.toIntOrNull() ?: 0
                        val width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        val turned = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
                        val wide = if (turned) height else width
                        val tall = if (turned) width else height
                        if (wide > tall) "16:9" else if (wide == tall) "1:1" else "9:16"
                    } finally {
                        probe.release()
                    }
                    CapCutTemplateMeta(
                        id = "local_${file.name}", title = "Template dari videoku", author = "", usageText = "",
                        ratio = ratio, totalDurationSec = found.slots.sum(), slotDurations = found.slots,
                        speedPreset = "Normal", beatSync = "", effects = emptyList(),
                        previewAudioFile = found.previewAudioFile,
                    )
                }
            }
            made.onSuccess {
                prepareSlotsForTemplate(it)
                currentScreen = "SlotPicker"
            }.onFailure {
                Toast.makeText(context, it.message ?: "Potongan video gagal dianalisis.", Toast.LENGTH_LONG).show()
            }
        }
    }
    val overlayPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = copyIn(uri)
                    runCatching { engine.addOverlay(file.absolutePath, engine.position()) }.onFailure { file.delete() }.getOrThrow()
                }
            }
            result.onSuccess {
                selectedClipId = it
                syncFromEngine()
                activeEditorTab = "ClipEdit"
            }.onFailure { Toast.makeText(context, it.message ?: "Overlay gagal ditambahkan.", Toast.LENGTH_LONG).show() }
        }
    }
    val replacePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = replaceTarget
        replaceTarget = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = copyIn(uri)
                    runCatching { engine.replaceClip(target, file.absolutePath) }.onFailure { file.delete() }.getOrThrow()
                }
            }
            result.onSuccess { syncFromEngine() }
                .onFailure { Toast.makeText(context, it.message ?: "Media gagal diganti.", Toast.LENGTH_LONG).show() }
        }
    }
    launchVideoPick = {
        if (currentScreen == "SlotPicker") {
            mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        } else {
            projectPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
                if (copied == null || !copied.isFile) {
                    Toast.makeText(context, "Foto tidak dapat dibaca. Coba pilih ulang.", Toast.LENGTH_LONG).show()
                } else {
                    photoIsCoverDraft = photoCoverMode
                    photoFile = copied
                    currentScreen = "Photo"
                }
            }
        }
    }
    launchImagePick = {
        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val file = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
                if (file == null) {
                    Toast.makeText(context, "Audio tidak dapat dibaca. Coba pilih ulang.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val start = position.coerceAtLeast(0.0)
                val added = withContext(Dispatchers.IO) { runCatching { engine.addAudioFile(file.absolutePath, start) } }
                added.onSuccess {
                    syncFromEngine()
                    activeEditorTab = "Audio"
                    currentScreen = "Editor"
                    val label = file.name.substringAfter("_", file.name)
                    Toast.makeText(context, "Audio ditambahkan: $label", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    file.delete()
                    Toast.makeText(context, err.message ?: "Gagal menambahkan audio.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    LaunchedEffect(sharedCapCutUrl) {
        if (!sharedCapCutUrl.isNullOrBlank()) {
            searchQuery = sharedCapCutUrl
            val resolved = withContext(Dispatchers.IO) {
                runCatching { engine.resolveCapCutUrl(sharedCapCutUrl) }.getOrNull()
            }
            if (resolved != null) {
                if (templateCatalog.none { it.id == resolved.id }) templateCatalog.add(0, resolved)
                selectedTemplate = resolved
                currentScreen = "TemplateDetail"
            } else {
                currentScreen = "Templates"
                Toast.makeText(context, "Tautan belum dapat dibaca. Periksa tautan dan coba lagi.", Toast.LENGTH_LONG).show()
            }
            onConsumeSharedUrl()
        }
    }

    LaunchedEffect(currentScreen) {
        if (currentScreen == "Templates" && !feedConnected && !feedLoading &&
            prefs.getBoolean("capcut_connected", false)
        ) connectFeed()
    }

    LaunchedEffect(initialImportPath) {
        if (!initialImportPath.isNullOrBlank()) {
            val f = File(initialImportPath)
            val kept = withContext(Dispatchers.IO) { ProjectDraftStore.load(context.filesDir, projectId) }
            val opened = if (kept != null && kept.clips.any { it.sourcePath == f.absolutePath }) {
                // The activity was recreated: the import is already in this project.
                engine.loadProject(kept)
                true
            } else {
                // A file from outside starts its own project and leaves the saved one alone.
                if (kept != null) useProjectId(ProjectDraftStore.newId())
                f.exists() &&
                    withContext(Dispatchers.IO) { runCatching { engine.importVideo(f.absolutePath) } }
                        .onFailure { Toast.makeText(context, it.message ?: "Media gagal dimuat.", Toast.LENGTH_LONG).show() }
                        .isSuccess
            }
            if (opened) {
                isOriginalAspectChoice = true
                syncFromEngine()
                selectedAspect = aspectLabelFor(engine.video())
                currentScreen = "Editor"
            }
        } else if (engine.clips().isEmpty()) {
            if (withContext(Dispatchers.IO) { ProjectDraftStore.missing(context.filesDir, projectId) }.isNotEmpty()) {
                // Loading would drop what is missing and the autosave would then forget it: ask first.
                relinkId = projectId
                useProjectId(ProjectDraftStore.newId())
                draftReady = true
                return@LaunchedEffect
            }
            val saved = withContext(Dispatchers.IO) { ProjectDraftStore.load(context.filesDir, projectId) }
            if (saved != null) {
                engine.loadProject(saved)
                isOriginalAspectChoice = true
                syncFromEngine()
                selectedAspect = aspectLabelFor(engine.video())
            } else {
                // Its media are gone or there is none yet; never write over what is on disk.
                useProjectId(ProjectDraftStore.newId())
            }
        }
        draftReady = true
    }

    LaunchedEffect(draftReady, engineRevision) {
        if (draftReady) {
            // Dragging on the preview or timeline changes the project many times a second.
            kotlinx.coroutines.delay(400)
            val snap = engine.exportProject()
            val id = projectId
            withContext(Dispatchers.IO) { ProjectDraftStore.save(context.filesDir, snap, id) }
            libraryRevision++
        }
    }

    LaunchedEffect(currentScreen, libraryRevision) {
        if (currentScreen == "Home") {
            projects = withContext(Dispatchers.IO) { ProjectDraftStore.list(context.filesDir) }
        }
    }

    val leadDraftClip = clips.firstOrNull()
    val draftCoverPath = engine.projectCoverPath()
    LaunchedEffect(leadDraftClip?.sourcePath, leadDraftClip?.sourceOffset, draftCoverPath) {
        draftThumbnail = if (leadDraftClip == null && draftCoverPath.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                ProjectDraftStore.loadFirstClipThumbnail(listOfNotNull(leadDraftClip), draftCoverPath)
            }
        }
    }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> engine.pause()
                Lifecycle.Event.ON_STOP -> {
                    // Before the draft is loaded the engine is empty and must not be written back.
                    if (draftReady) {
                        val snap = engine.exportProject()
                        val id = projectId
                        scope.launch(Dispatchers.IO) { ProjectDraftStore.save(context.filesDir, snap, id) }
                    }
                }
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val activePlayback = playing
            if (activePlayback || currentScreen == "Editor" || currentScreen == "ExportModal") {
                val (posNow, playNow) = withContext(Dispatchers.IO) {
                    engine.position() to engine.isPlaying()
                }
                if (android.os.SystemClock.elapsedRealtime() - lastUserTransportMs > 120L) {
                    position = posNow
                    playing = playNow
                }
            }
            delay(if (activePlayback) 16 else 120)
        }
    }

    BackHandler(enabled = currentScreen != "Home" && currentScreen != "Desktop" && currentScreen != "Photo") {
        when (currentScreen) {
            "ExportModal" -> if (!exporting) currentScreen = "Editor"
            "Editor" -> when {
                isFullscreenPreview -> isFullscreenPreview = false
                activeEditorTab in listOf("KecepatanNormal", "KecepatanKurva") -> activeEditorTab = "KecepatanMenu"
                activeEditorTab in listOf(
                    "KecepatanMenu", "Volume", "Filter", "Sesuaikan",
                    "Transform", "Crop", "Trim", "OpacityFade", "Topeng", "Kroma", "PengubahSuara", "RetouchWajah", "Animasi", "Warna", "Campur", "Cahaya", "Pendek", "Tubuh",
                    "SudutKamera",
                ) -> activeEditorTab = "ClipEdit"
                activeEditorTab in listOf("RekamAudio", "SfxPanel", "AudioInspector", "NoiseReduction", "TeksSuara", "Lirik", "AlihSuara") -> activeEditorTab = "Audio"
                activeEditorTab in listOf(
                    "ClipEdit", "Audio", "Teks", "Rasio", "Latar", "Keyframe", "SubtitleLokal", "SubtitleSrt", "EfekGrid", "EfekMenu", "RetouchMenu", "Transisi", "Overlay", "LapisanWarna", "Terjemah", "Linimasa", "Trek",
                ) -> activeEditorTab = "Root"
                else -> {
                    engine.pause()
                    playing = false
                    currentScreen = "Home"
                }
            }
            "SlotPicker" -> currentScreen = "TemplateDetail"
            "TemplateDetail" -> currentScreen = "Templates"
            "Catalog" -> currentScreen = previousScreenBeforeSub
            "Teleprompter" -> currentScreen = "SemuaAlat"
            else -> currentScreen = "Home"
        }
    }

    if (showProjectDialog) {
        AlertDialog(
            onDismissRequest = { showProjectDialog = false },
            title = { Text("Kelola Proyek") },
            text = {
                Text(
                    if (clips.isEmpty()) "Belum ada proyek video terbuka. Pilih video untuk membuat proyek baru."
                    else "Proyek aktif (${clips.size} klip, %.1f dtk) tersimpan otomatis.".format(duration)
                )
            },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (clips.isNotEmpty()) {
                        TextButton(onClick = { showProjectDialog = false; currentScreen = "Editor" }) {
                            Text("Buka di Editor")
                        }
                        TextButton(onClick = { showProjectDialog = false; openCoverMaker("Home") }) {
                            Text("Buat Sampul dari Video")
                        }
                        TextButton(onClick = { showProjectDialog = false; previousScreenBeforeSub = "Home"; currentScreen = "Desktop" }) {
                            Text("Kirim ke Desktop")
                        }
                        TextButton(onClick = {
                            showProjectDialog = false
                            val gone = projectId
                            switchProject(ProjectDraftStore.newId(), blankProject())
                            ProjectDraftStore.delete(context.filesDir, gone)
                            libraryRevision++
                            Toast.makeText(context, "Proyek dihapus.", Toast.LENGTH_SHORT).show()
                        }) {
                            Text("Hapus Proyek", color = Color(0xFFFF6B6B))
                        }
                    } else {
                        TextButton(onClick = { showProjectDialog = false; launchVideoPick() }) {
                            Text("Pilih Video Baru")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showProjectDialog = false }) { Text("Tutup") }
            },
        )
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        when (currentScreen) {
            "Home" -> CapCutCleanHomeScreen(
                projects = projects,
                onVideoBaru = {
                    startFresh = true
                    launchVideoPick()
                },
                onEditFoto = {
                    previousScreenBeforePhoto = "Home"
                    photoCoverMode = false
                    launchImagePick()
                },
                onOpenProject = { id ->
                    val inUse = id == projectId && engine.clips().isNotEmpty()
                    if (!inUse && ProjectDraftStore.missing(context.filesDir, id).isNotEmpty()) {
                        relinkId = id
                    } else {
                        openSaved(id)
                    }
                },
                onRenameProject = { id, name ->
                    ProjectDraftStore.rename(context.filesDir, id, name)
                    libraryRevision++
                },
                onDuplicateProject = { id ->
                    // The copy must include edits the autosave has not written yet.
                    if (id == projectId) ProjectDraftStore.save(context.filesDir, engine.exportProject(), id)
                    ProjectDraftStore.duplicate(context.filesDir, id)
                    libraryRevision++
                },
                onDeleteProject = { id ->
                    if (id == projectId) switchProject(ProjectDraftStore.newId(), blankProject())
                    ProjectDraftStore.delete(context.filesDir, id)
                    libraryRevision++
                },
                onManageProjects = { showProjectDialog = true },
                templates = remember(libraryRevision) { TemplateStore.list(context.filesDir) },
                onSaveTemplate = { id, name ->
                    runCatching {
                        val kept = if (id == projectId) engine.exportProject() else
                            ProjectDraftStore.load(context.filesDir, id) ?: error("Media proyek ini sudah tidak ada.")
                        TemplateStore.save(context.filesDir, name, kept)
                    }.onSuccess { Toast.makeText(context, "Tersimpan di Templat saya.", Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(context, it.message ?: "Templat gagal disimpan.", Toast.LENGTH_LONG).show() }
                    libraryRevision++
                },
                onUseTemplate = { id ->
                    pendingTemplate = id
                    templateMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onDeleteTemplate = { id ->
                    TemplateStore.delete(context.filesDir, id)
                    libraryRevision++
                },
                onNavigateTab = { tab ->
                    when (tab) {
                        "Edit" -> currentScreen = "Home"
                        "Template" -> currentScreen = "Templates"
                        "Saya" -> currentScreen = "Profile"
                    }
                },
                onQuickTool = { tool ->
                    when (tool) {
                        "AutoCut", "Retouch", "Kecepatan", "Audio" -> runEditorTool(tool)
                        "Editor foto" -> {
                            previousScreenBeforePhoto = "Home"
                            photoCoverMode = false
                            if (photoFile?.isFile == true && !photoIsCoverDraft) currentScreen = "Photo" else launchImagePick()
                        }
                        "Pembuat sampul" -> openCoverMaker("Home")
                        "Editor desktop" -> {
                            previousScreenBeforeSub = "Home"
                            currentScreen = "Desktop"
                        }
                        "Katalog" -> {
                            previousScreenBeforeSub = "Home"
                            currentScreen = "Catalog"
                        }
                        else -> currentScreen = "SemuaAlat"
                    }
                },
            )

            "SemuaAlat" -> CapCutSemuaAlatScreen(
                onClose = { currentScreen = "Home" },
                onSelectTool = { tool ->
                    when (tool) {
                        "Katalog LUT & SFX" -> {
                            previousScreenBeforeSub = "SemuaAlat"
                            currentScreen = "Catalog"
                        }
                        "Editor desktop" -> {
                            previousScreenBeforeSub = "SemuaAlat"
                            currentScreen = "Desktop"
                        }
                        "Editor foto" -> {
                            previousScreenBeforePhoto = "SemuaAlat"
                            photoCoverMode = false
                            if (photoFile?.isFile == true && !photoIsCoverDraft) currentScreen = "Photo" else launchImagePick()
                        }
                        "Pembuat sampul" -> openCoverMaker("SemuaAlat")
                        "Teleprompter" -> currentScreen = "Teleprompter"
                        else -> runEditorTool(tool)
                    }
                },
                onProyekBaru = {
                    startFresh = true
                    launchVideoPick()
                },
            )

            "Teleprompter" -> TeleprompterScreen(onBack = { currentScreen = "SemuaAlat" })

            "Photo" -> PhotoEditorScreen(
                imageFile = photoFile,
                coverMode = photoCoverMode,
                hasProjectClips = clips.isNotEmpty(),
                onPickPhoto = { launchImagePick() },
                onBack = { currentScreen = previousScreenBeforePhoto },
                onSaved = { savedUri ->
                    if (photoCoverMode) {
                        savedUri.path?.let { path ->
                            engine.setProjectCoverPath(path)
                            engineRevision++
                        }
                        currentScreen = previousScreenBeforePhoto
                    }
                },
            )

            "Desktop" -> DesktopScreen(
                engine = engine,
                onBack = { currentScreen = previousScreenBeforeSub },
                onImported = { project, name ->
                    val id = ProjectDraftStore.newId()
                    switchProject(id, project)
                    ProjectDraftStore.save(context.filesDir, project, id)
                    ProjectDraftStore.rename(context.filesDir, id, name)
                    libraryRevision++
                    selectedAspect = aspectLabelFor(engine.video())
                    currentScreen = "Editor"
                },
            )

            "Catalog" -> CatalogPage(
                activeEffects = activeEffects,
                hasClips = clips.isNotEmpty(),
                onBack = { currentScreen = previousScreenBeforeSub },
                onToggleLut = { name ->
                    activeEffects = engine.applyLut(name)
                    engineRevision++
                    val tag = "LUT $name"
                    val on = activeEffects.contains(tag)
                    Toast.makeText(
                        context,
                        if (on) "LUT $name aktif untuk ekspor" else "LUT $name dimatikan",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onAttachSfx = { name ->
                    scope.launch {
                        val start = position.coerceAtLeast(0.0)
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val file = engine.writeSfx(name)
                                engine.addAudioFile(file.absolutePath, start)
                            }
                        }
                        result.onSuccess {
                            syncFromEngine()
                            Toast.makeText(context, "SFX $name dipasang ke timeline Audio", Toast.LENGTH_SHORT).show()
                        }.onFailure { error ->
                            Toast.makeText(context, error.message ?: "SFX gagal ditambahkan", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onOpenEditor = {
                    if (clips.isNotEmpty()) {
                        activeEditorTab = "Audio"
                        currentScreen = "Editor"
                    } else {
                        launchVideoPick()
                    }
                },
            )

            "Profile" -> CapCutAccountScreen(
                onOpenDesktop = {
                    previousScreenBeforeSub = "Profile"
                    currentScreen = "Desktop"
                },
                onNavigateTab = { tab ->
                    when (tab) {
                        "Edit" -> currentScreen = "Home"
                        "Template" -> currentScreen = "Templates"
                        "Saya" -> currentScreen = "Profile"
                    }
                },
            )

            "Templates" -> Column(Modifier.fillMaxSize()) {
                TemplateTabs(templateTab) { templateTab = it }
                Box(Modifier.weight(1f)) {
                    if (templateTab == TAB_CAPCUT) {
                        val q = searchQuery.trim()
                        val isLink = q.contains("capcut.com", ignoreCase = true) || q.matches(Regex("""\d{15,22}"""))
                        val searchActive = q.isNotEmpty() && !isLink
                        val shownItems = if (searchActive) {
                            searchResults ?: CapCutFeedClient.filterItems(q, feedItems.values.flatten())
                        } else {
                            feedItems[feedTag].orEmpty()
                        }
                        CapCutCleanTemplateFeedScreen(
                            categories = feedCategories,
                            items = shownItems,
                            selectedTag = feedTag,
                            onSelectTag = { feedTag = it },
                            connected = feedConnected,
                            loading = feedLoading,
                            errorText = feedError,
                            hasMore = feedMore[feedTag] != false,
                            searchQuery = searchQuery,
                            searching = searchLoading,
                            searchActive = searchActive,
                            onSearchChange = { next ->
                                searchQuery = next
                                searchResults = null
                                if (next.isBlank()) searchLoading = false
                            },
                            onResolveLinkOrSearch = { openListedTemplate(it) },
                            onConnect = { connectFeed() },
                            onLoadMore = { loadMoreFeed() },
                            onOpenAutoCut = { runEditorTool("AutoCut") },
                            onTemplateFromVideo = {
                                templateVideoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            onSelectItem = { openFeedItem(it) },
                            onNavigateTab = { tab ->
                                when (tab) {
                                    "Edit" -> currentScreen = "Home"
                                    "Template" -> currentScreen = "Templates"
                                    "Saya" -> currentScreen = "Profile"
                                }
                            },
                        )
                    } else {
                        TemplateGalleryScreen(
                            saved = remember(libraryRevision) { TemplateStore.list(context.filesDir) },
                            onUse = { id ->
                                pendingTemplate = id
                                templateMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            },
                            onDelete = { id ->
                                TemplateStore.delete(context.filesDir, id)
                                libraryRevision++
                            },
                            onOpenAutoCut = { runEditorTool("AutoCut") },
                            onTemplateFromVideo = {
                                templateVideoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            onNavigateTab = { tab ->
                                when (tab) {
                                    "Edit" -> currentScreen = "Home"
                                    "Template" -> currentScreen = "Templates"
                                    "Saya" -> currentScreen = "Profile"
                                }
                            },
                        )
                    }
                }
            }

            "TemplateDetail" -> CapCutTemplateDetailPlayerScreen(
                template = selectedTemplate,
                analyzing = analyzingTemplateId == selectedTemplate.id,
                onBack = { currentScreen = "Templates" },
                onUseTemplate = {
                    val tpl = selectedTemplate
                    if (tpl.slotDurations.isNotEmpty()) {
                        prepareSlotsForTemplate(tpl)
                        currentScreen = "SlotPicker"
                    } else if (analyzingTemplateId == tpl.id) {
                        // already analyzing this template
                    } else {
                        analyzingTemplateId = tpl.id
                        Toast.makeText(context, "Menganalisis potongan template...", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            val detected = withContext(Dispatchers.IO) {
                                runCatching {
                                    TemplateCutDetector.detectWithAudio(
                                        context.cacheDir, tpl.previewVideoUrl, tpl.segmentCount, tpl.totalDurationSec,
                                    )
                                }
                            }
                            if (analyzingTemplateId == tpl.id) analyzingTemplateId = null
                            val res = detected.getOrNull()
                            val slots = res?.slots
                            if (!slots.isNullOrEmpty()) {
                                val withSlots = tpl.copy(
                                    slotDurations = slots,
                                    segmentCount = slots.size,
                                    totalDurationSec = slots.sum(),
                                    previewAudioFile = res.previewAudioFile ?: tpl.previewAudioFile,
                                )
                                if (currentScreen == "TemplateDetail" && selectedTemplate.id == tpl.id) {
                                    selectedTemplate = withSlots
                                    prepareSlotsForTemplate(withSlots)
                                    currentScreen = "SlotPicker"
                                }
                            } else if (currentScreen == "TemplateDetail" && selectedTemplate.id == tpl.id) {
                                Toast.makeText(
                                    context,
                                    detected.exceptionOrNull()?.message ?: "Potongan template gagal dianalisis.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    }
                },
            )

            "SlotPicker" -> CapCutCleanSlotPickerScreen(
                template = selectedTemplate,
                slots = activeSlots,
                activeSlotCursor = activeSlotCursor,
                applying = applyingSlots,
                onSelectSlotCursor = { if (!applyingSlots) activeSlotCursor = it },
                onClose = {
                    if (!applyingSlots) {
                        currentScreen = if (selectedTemplate.id.startsWith("local_")) "Templates" else "TemplateDetail"
                    }
                },
                onPickVideo = {
                    if (!applyingSlots) {
                        engine.pause()
                        launchVideoPick()
                    }
                },
                onClearSlot = { idx ->
                    if (!applyingSlots) {
                        val s = activeSlots[idx]
                        val orphan = s.assignedFile
                        val restoredDur = selectedTemplate.slotDurations.getOrElse(idx) { s.durationSec }
                        activeSlots[idx] = s.copy(durationSec = restoredDur, assignedFile = null, assignedName = "")
                        activeSlotCursor = idx
                        if (orphan != null && activeSlots.none { it.assignedFile?.absolutePath == orphan.absolutePath }) {
                            orphan.delete()
                        }
                    }
                },
                onNextStep = {
                    if (applyingSlots) return@CapCutCleanSlotPickerScreen
                    if (activeSlots.isEmpty() || activeSlots.any { it.assignedFile == null }) {
                        Toast.makeText(context, "Pilih video untuk setiap slot", Toast.LENGTH_SHORT).show()
                    } else {
                        val slotsSnapshot = activeSlots.toList()
                        applyingSlots = true
                        scope.launch {
                            // A template starts its own project; the one on the timeline is kept.
                            val previousId = projectId
                            val previous = engine.exportProject()
                            val fresh = previous.clips.isNotEmpty() || previous.timelines.isNotEmpty()
                            if (fresh) {
                                ProjectDraftStore.save(context.filesDir, previous, previousId)
                                useProjectId(ProjectDraftStore.newId())
                            }
                            val result = withContext(Dispatchers.IO) {
                                runCatching { engine.applyTemplateSlots(selectedTemplate, slotsSnapshot) }
                            }
                            applyingSlots = false
                            val failed = result.isFailure || result.getOrNull().isNullOrEmpty()
                            if (failed && fresh) {
                                ProjectDraftStore.delete(context.filesDir, projectId)
                                useProjectId(previousId)
                            } else if (!failed) {
                                // Undo must not reach back into the previous project.
                                engine.loadProject(engine.exportProject())
                            }
                            if (failed) {
                                Toast.makeText(context, result.exceptionOrNull()?.message ?: "Video tidak dapat diterapkan. Periksa klip yang dipilih.", Toast.LENGTH_LONG).show()
                            } else if (currentScreen == "SlotPicker") {
                                isOriginalAspectChoice = false
                                syncFromEngine()
                                selectedAspect = selectedTemplate.ratio
                                activeEditorTab = "Root"
                                currentScreen = "Editor"
                            }
                        }
                    }
                },
            )

            "Editor", "ExportModal" -> Box(Modifier.fillMaxSize()) {
                CapCutStudioEditorScreen(
                    engine = engine,
                    clips = clips,
                    audios = audios,
                    texts = texts,
                    activeEffects = activeEffects,
                    selectedClipId = selectedClipId,
                    frames = extractedFrames,
                    coverThumbnail = draftThumbnail,
                    duration = duration,
                    position = position,
                    playing = playing,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    allVideoMuted = allVideoMuted,
                    isFullscreenPreview = isFullscreenPreview,
                    exportRes = exportRes,
                    selectedAspect = selectedAspect,
                    canvasAspect = video.width.toFloat() / video.height.toFloat().coerceAtLeast(1f),
                    videoWidth = video.width.toInt(),
                    videoHeight = video.height.toInt(),
                    selectedRatioOption = if (isOriginalAspectChoice) "Asli" else selectedAspect,
                    selectedSpeedPreset = clips.firstOrNull { it.id == selectedClipId }?.speedPreset?.ifBlank { "Normal" } ?: "Normal",
                    faceRetouchStrength = faceRetouchStrength,
                    activeTab = activeEditorTab,
                    onBack = {
                        engine.pause()
                        isFullscreenPreview = false
                        activeEditorTab = "Root"
                        currentScreen = "Home"
                    },
                    onOpenExport = {
                        engine.pause()
                        currentScreen = "ExportModal"
                    },
                    onSelectAspect = { ratio ->
                        scope.launch {
                            isOriginalAspectChoice = (ratio == "Asli")
                            val updatedVideo = withContext(Dispatchers.IO) {
                                if (ratio == "Asli") engine.resetAspectToOriginal() else engine.setAspectRatio(ratio)
                            }
                            video = updatedVideo
                            selectedAspect = if (ratio == "Asli") aspectLabelFor(updatedVideo) else ratio
                            syncFromEngine()
                        }
                    },
                    onAddMedia = {
                        engine.pause()
                        launchVideoPick()
                    },
                    onCopyIn = copyIn,
                    onTogglePlay = {
                        val wantPlay = !playing
                        lastUserTransportMs = android.os.SystemClock.elapsedRealtime()
                        playing = wantPlay
                        scope.launch {
                            val isNow = withContext(Dispatchers.IO) {
                                if (wantPlay) engine.play() else engine.pause()
                                engine.isPlaying()
                            }
                            playing = isNow
                        }
                    },
                    onSeek = { sec ->
                        lastUserTransportMs = android.os.SystemClock.elapsedRealtime()
                        position = sec
                        seekJob?.cancel()
                        seekJob = scope.launch(Dispatchers.IO) {
                            engine.seek(sec)
                        }
                    },
                    onSelectTab = { activeEditorTab = it },
                    onChangeTransition = { syncFromEngine() },
                    onUndo = {
                        if (engine.undo()) syncFromEngine()
                    },
                    onRedo = {
                        if (engine.redo()) syncFromEngine()
                    },
                    onToggleFullscreen = { isFullscreenPreview = !isFullscreenPreview },
                    onToggleMuteAll = {
                        engine.toggleMuteAllVideo()
                        syncFromEngine()
                    },
                    onEditCover = { openCoverMaker("Editor") },
                    onSplitClip = {
                        val prevCount = clips.size
                        runCatching { engine.splitClipAtPlayhead(selectedClipId) }
                            .onSuccess { after ->
                                if (after.size > prevCount) {
                                    selectedClipId = after.firstOrNull { position >= it.start && position < it.start + it.duration }?.id
                                        ?: after.lastOrNull()?.id
                                    syncFromEngine()
                                } else {
                                    Toast.makeText(context, "Geser playhead ke tengah klip untuk membagi", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .onFailure { error ->
                                Toast.makeText(context, error.message ?: "Klip tidak dapat dibagi", Toast.LENGTH_LONG).show()
                            }
                    },
                    onDeleteClip = {
                        engine.deleteClipAtPlayhead(selectedClipId)
                        syncFromEngine()
                    },
                    onDuplicateClip = {
                        engine.duplicateClipAtPlayhead(selectedClipId)
                        syncFromEngine()
                    },
                    onToggleBalik = {
                        engine.editTool("Balik", selectedClipId)
                        syncFromEngine()
                    },
                    onToggleFreeze = {
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.toggleFreeze(id)
                        syncFromEngine()
                    },
                    onChangeClipVolume = { vol, recordUndo ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipVolume(id, vol, recordUndo)
                        syncFromEngine()
                    },
                    onEditClip = { id, recordUndo, change ->
                        engine.edit(recordUndo) { TimelineOps.updateClip(it, id, change) }
                        syncFromEngine()
                    },
                    onTrimEdge = { id, leftEdge, delta ->
                        engine.edit { TimelineOps.trimEdge(it, id, leftEdge, delta) }
                        syncFromEngine()
                    },
                    onReorderClip = { id, offset ->
                        engine.edit { TimelineOps.dragReorder(it, id, offset) }
                        syncFromEngine()
                    },
                    onReplaceClip = { id ->
                        engine.pause()
                        replaceTarget = id
                        replacePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    onTransformClip = { mirror, rotDeg ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipTransform(id, mirror, rotDeg)
                        syncFromEngine()
                    },
                    onOpacityFadeClip = { op, fIn, fOut, recordUndo ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipOpacityFade(id, op, fIn, fOut, recordUndo)
                        syncFromEngine()
                    },
                    onSelectClipMask = { mask ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipMask(id, mask)
                        syncFromEngine()
                    },
                    onSetClipSpeed = { rate, pitchPreserve, recordUndo ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipSpeed(id, rate, pitchPreserve, "%.2fx".format(rate), recordUndo)
                        syncFromEngine()
                    },
                    onSelectSpeedPreset = { preset ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipSpeedPreset(id, preset)
                        syncFromEngine()
                    },
                    project = remember(engineRevision) { engine.exportProject() },
                    onEditProject = { recordUndo, change ->
                        runCatching { engine.edit(recordUndo, change) }
                            .onFailure { Toast.makeText(context, it.message ?: "Perubahan gagal.", Toast.LENGTH_LONG).show() }
                        syncFromEngine()
                    },
                    onAddOverlay = {
                        engine.pause()
                        overlayPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    onDeleteTextOverlay = { id ->
                        engine.deleteTextOverlay(id)
                        syncFromEngine()
                    },
                    onSetSticker = { id, placement, start, length, animation ->
                        runCatching { engine.setSticker(id, placement, start, length, animation) }
                            .onSuccess { syncFromEngine() }
                            .onFailure { Toast.makeText(context, it.message ?: "Stiker tidak bisa disimpan.", Toast.LENGTH_LONG).show() }
                            .isSuccess
                    },
                    onInstallDenoisedAudio = { spec, file ->
                        engine.installDenoisedAudio(spec, file)
                        syncFromEngine()
                    },
                    onTuneAudio = { id, vol, fIn, fOut, recordUndo ->
                        engine.tuneAudio(id, vol, fIn, fOut, recordUndo)
                        syncFromEngine()
                    },
                    onDeleteAudio = { id ->
                        engine.deleteAudio(id)
                        syncFromEngine()
                    },
                    onExtractAudio = {
                        scope.launch {
                            val hasAudio = withContext(Dispatchers.IO) { engine.clipHasAudio(selectedClipId) }
                            if (!hasAudio) {
                                Toast.makeText(context, "Klip terpilih tidak memiliki trek audio", Toast.LENGTH_SHORT).show()
                            } else {
                                val prevAudios = audios.size
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { engine.editTool("Ekstrak", selectedClipId) }
                                }
                                syncFromEngine()
                                val msg = if (result.isFailure) {
                                    result.exceptionOrNull()?.message ?: "Audio klip gagal diekstrak"
                                } else if (engine.audios().size > prevAudios) {
                                    "Audio diekstrak ke track Audio"
                                } else {
                                    "Audio klip gagal diekstrak"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onAttachAudioFile = { file ->
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { engine.addAudioFile(file.absolutePath, position.coerceAtLeast(0.0)) }
                            }
                            res.onSuccess { syncFromEngine() }
                                .onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Gagal menambahkan audio", Toast.LENGTH_LONG).show()
                                }
                        }
                    },
                    onAddSfx = { sfxName ->
                        scope.launch {
                            val start = position.coerceAtLeast(0.0)
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val file = engine.writeSfx(sfxName)
                                    engine.addAudioFile(file.absolutePath, start)
                                }
                            }
                            result.onSuccess {
                                syncFromEngine()
                                Toast.makeText(context, "SFX $sfxName dipasang di ${formatTimecode(start)}", Toast.LENGTH_SHORT).show()
                            }.onFailure { error ->
                                Toast.makeText(context, error.message ?: "SFX gagal ditambahkan", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onToggleEffect = { fx ->
                        engine.toggleVisualEffect(fx)
                        syncFromEngine()
                    },
                    onChangeFaceSmooth = { value, recordUndo ->
                        faceRetouchStrength = value
                        engine.setFaceRetouch(value.toDouble(), 18.0, recordUndo)
                        syncFromEngine()
                    },
                    onSelectClip = { id ->
                        selectedClipId = id
                        val clip = clips.firstOrNull { it.id == id }
                        if (clip != null && (position < clip.start || position >= clip.start + clip.duration)) {
                            val target = clip.start
                            position = target
                            lastUserTransportMs = android.os.SystemClock.elapsedRealtime()
                            seekJob?.cancel()
                            seekJob = scope.launch(Dispatchers.IO) { engine.seek(target) }
                        }
                    },
                    onPickAudio = {
                        engine.pause()
                        audioPicker.launch("audio/*")
                    },
                    onOpenLibrary = {
                        engine.pause()
                        showOpenLibrary = true
                    },
                    onTrimClip = { clipId, sourceIn, sourceOut ->
                        runCatching { engine.trimClip(clipId, sourceIn, sourceOut) }
                            .onSuccess { syncFromEngine() }
                            .onFailure { err ->
                                Toast.makeText(context, err.message ?: "Batas pangkas melebihi durasi klip", Toast.LENGTH_SHORT).show()
                            }
                    },
                )

                if (showOpenLibrary) {
                    org.standalones.concat.spike.OpenLibraryDialog(
                        folder = File(context.filesDir, "online-audio"),
                        onDismiss = { showOpenLibrary = false },
                        onAdd = { file ->
                            showOpenLibrary = false
                            val start = position.coerceAtLeast(0.0)
                            scope.launch {
                                val added = withContext(Dispatchers.IO) { runCatching { engine.addAudioFile(file.absolutePath, start) } }
                                added.onSuccess {
                                    syncFromEngine()
                                    activeEditorTab = "Audio"
                                    Toast.makeText(context, "Audio ditambahkan", Toast.LENGTH_SHORT).show()
                                }.onFailure {
                                    Toast.makeText(context, it.message ?: "Gagal menambahkan audio.", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    )
                }

                exportedVideo?.let { video ->
                    val credits = remember(video) {
                        org.standalones.concat.spike.OpenLibrary.credits(engine.exportProject().audios.map { it.sourcePath })
                    }
                    AlertDialog(
                        onDismissRequest = { exportedVideo = null },
                        title = { Text("Video tersimpan di galeri") },
                        text = if (credits.isEmpty()) null else {
                            {
                                TextButton(onClick = {
                                    val board = context.getSystemService(android.content.ClipboardManager::class.java)
                                    board.setPrimaryClip(android.content.ClipData.newPlainText("kredit", credits.joinToString("\n")))
                                }) { Text("Salin kredit musik (${credits.size})") }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                exportedVideo = null
                                org.standalones.concat.spike.ShareVideo.toCapCut(context, video)
                            }) { Text("Lanjut di CapCut") }
                        },
                        dismissButton = {
                            Row {
                                TextButton(onClick = {
                                    exportedVideo = null
                                    org.standalones.concat.spike.ShareVideo.toApps(context, video)
                                }) { Text("Bagikan") }
                                TextButton(onClick = { exportedVideo = null }) { Text("Selesai") }
                            }
                        },
                    )
                }

                if (currentScreen == "ExportModal") {
                    val startExport = {
                        if (!exporting) {
                            exporting = true
                            exportProgress = 0f
                            exportJob = scope.launch {
                                val exported = runCatching {
                                    engine.exportTimelineMp4(context, exportRes, exportFps, exportHevc) { exportProgress = it }
                                }
                                exporting = false
                                exported.onSuccess { uri ->
                                    // Another app can only be given a gallery entry, not a file path.
                                    if (uri.scheme == "content") {
                                        exportedVideo = uri
                                    } else {
                                        Toast.makeText(context, "Video tersimpan di file lokal", Toast.LENGTH_LONG).show()
                                    }
                                    currentScreen = "Editor"
                                }.onFailure { err ->
                                    val reason = if (err is java.util.concurrent.CancellationException) "Ekspor dibatalkan" else err.message ?: "Ekspor gagal"
                                    Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                                    currentScreen = "Editor"
                                }
                            }
                        }
                    }
                    val requestAndExport = rememberPublicStorageAction(
                        context = context,
                        onDeniedFallback = startExport,
                        onGranted = startExport,
                    )
                    CapCutCleanExportSheet(
                        resolution = exportRes,
                        fps = exportFps,
                        exporting = exporting,
                        onSelectRes = { exportRes = it },
                        onSelectFps = { exportFps = it },
                        onDismiss = { if (!exporting) currentScreen = "Editor" },
                        onConfirmExport = requestAndExport,
                        progress = exportProgress,
                        onCancelExport = { exportJob?.cancel() },
                        hevc = exportHevc,
                        onSelectHevc = { exportHevc = it },
                        onOther = { kind ->
                            if (!exporting) {
                                exporting = true
                                exportProgress = 0f
                                exportJob = scope.launch {
                                    val made = runCatching { engine.exportOther(context, kind) { exportProgress = it } }
                                    exporting = false
                                    val message = made.fold(
                                        onSuccess = { uri ->
                                            if (uri.scheme == "content") "${kind.label} tersimpan di galeri" else "${kind.label} tersimpan di file lokal"
                                        },
                                        onFailure = { err ->
                                            if (err is java.util.concurrent.CancellationException) "Ekspor dibatalkan" else err.message ?: "Ekspor gagal"
                                        },
                                    )
                                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                    currentScreen = "Editor"
                                }
                            }
                        },
                    )
                }
            }
        }

    }
}

