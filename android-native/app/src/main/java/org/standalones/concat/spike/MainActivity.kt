package org.standalones.concat.spike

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
import uniffi.concat_mobile.Engine
import uniffi.concat_mobile.TemplateSlot
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.StickerPlacement
import uniffi.concat_mobile.stickerPlacement

// Exact CapCut 20.0.0 Light & Studio Matte Dark Palette (Zero Cyberpunk, Zero Neon Slop)
internal val LightBg = Color(0xFFFFFFFF)
internal val LightCardGray = Color(0xFFF4F5F7)
internal val InkBlack = Color(0xFF161823)
internal val MutedGray = Color(0xFF8A8B91)
private val DividerLight = Color(0xFFECECEE)

internal val StudioBlack = Color(0xFF141414)
internal val StudioSurface = Color(0xFF1C1C1C)
internal val StudioElevated = Color(0xFF2E2E2E)
internal val StudioMuted = Color(0xFF8E8E93)
internal val CapCutActionTeal = Color(0xFF00C2CB)
private val BeatDotGold = Color(0xFFFFD600)

class MainActivity : ComponentActivity() {
    private lateinit var engine: Engine
    private var sharedTextState by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConcatNative.safeInit(applicationContext)
        if (!::engine.isInitialized) {
            val cache = File(filesDir, "cache").apply { mkdirs() }
            engine = Engine(cache.absolutePath)
        }
        handleIncomingIntent(intent)

        val importPath = intent.getStringExtra("import")

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = CapCutActionTeal,
                    background = StudioBlack,
                    surface = StudioSurface,
                )
            ) {
                CapCutAppRoot(
                    engine = engine,
                    initialImportPath = importPath,
                    sharedCapCutUrl = sharedTextState,
                    onConsumeSharedUrl = { sharedTextState = null },
                    copyIn = ::copyIn,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        if (::engine.isInitialized) {
            runCatching { engine.pause() }
        }
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                sharedTextState = shared
            }
        }
    }

    private fun copyIn(uri: Uri): File {
        val mimeExt = android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(contentResolver.getType(uri))
            ?.takeIf { it.isNotBlank() }
        var name = "media_${System.currentTimeMillis() % 10000}.${mimeExt ?: "mp4"}"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        val media = File(filesDir, "media").apply { mkdirs() }
        val safeName = File(name).name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(100)
            .ifBlank { "media.${mimeExt ?: "mp4"}" }
        val target = File(media, "${java.util.UUID.randomUUID()}_$safeName")
        runCatching {
            val stream = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("File media tidak dapat dibuka")
            stream.use { input ->
                target.outputStream().use { input.copyTo(it, 1 shl 20) }
            }
        }.onFailure {
            target.delete()
        }.getOrThrow()
        return target
    }
}

/** Nearest supported canvas label for a video's real width/height. */
internal fun aspectLabelFor(v: uniffi.concat_mobile.VideoInfo): String {
    val r = v.width.toDouble() / v.height.toDouble().coerceAtLeast(1.0)
    return listOf("9:16" to 9.0 / 16, "3:4" to 0.75, "1:1" to 1.0, "4:3" to 4.0 / 3, "16:9" to 16.0 / 9)
        .minByOrNull { kotlin.math.abs(it.second - r) }!!.first
}

internal fun formatTimecode(sec: Double): String {
    val totalSec = sec.toInt().coerceAtLeast(0)
    val mins = totalSec / 60
    val remSec = totalSec % 60
    return "%02d:%02d".format(mins, remSec)
}

@Composable
private fun CapCutAppRoot(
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
    var exporting by remember { mutableStateOf(false) }

    // Draft Thumbnail & Persistence
    var draftThumbnail by remember { mutableStateOf<ImageBitmap?>(null) }
    var draftReady by remember { mutableStateOf(false) }
    var showProjectDialog by remember { mutableStateOf(false) }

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
    launchVideoPick = {
        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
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
            if (f.exists()) {
                withContext(Dispatchers.IO) { engine.importVideo(f.absolutePath) }
                isOriginalAspectChoice = true
                syncFromEngine()
                selectedAspect = aspectLabelFor(engine.video())
                currentScreen = "Editor"
            }
        } else if (engine.clips().isEmpty()) {
            val saved = withContext(Dispatchers.IO) { ProjectDraftStore.load(context.filesDir) }
            if (saved != null) {
                engine.loadProject(saved)
                isOriginalAspectChoice = true
                syncFromEngine()
                selectedAspect = aspectLabelFor(engine.video())
            }
        }
        draftReady = true
    }

    LaunchedEffect(draftReady, engineRevision) {
        if (draftReady) {
            val snap = engine.exportProject()
            withContext(Dispatchers.IO) { ProjectDraftStore.save(context.filesDir, snap) }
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
                    val snap = engine.exportProject()
                    scope.launch(Dispatchers.IO) { ProjectDraftStore.save(context.filesDir, snap) }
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
                    "Transform", "Trim", "OpacityFade", "Topeng", "RetouchWajah", "Animasi",
                ) -> activeEditorTab = "ClipEdit"
                activeEditorTab in listOf("RekamAudio", "SfxPanel", "AudioInspector", "NoiseReduction") -> activeEditorTab = "Audio"
                activeEditorTab in listOf(
                    "ClipEdit", "Audio", "Teks", "Rasio", "EfekGrid", "EfekMenu", "RetouchMenu", "Transisi",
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
                            engine.clearProject()
                            ProjectDraftStore.clear(context.filesDir)
                            isOriginalAspectChoice = true
                            syncFromEngine()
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
                clips = clips,
                duration = duration,
                thumbnail = draftThumbnail,
                onVideoBaru = { launchVideoPick() },
                onEditFoto = {
                    previousScreenBeforePhoto = "Home"
                    photoCoverMode = false
                    launchImagePick()
                },
                onOpenDraft = {
                    if (clips.isEmpty()) {
                        Toast.makeText(context, "Belum ada proyek terbuka", Toast.LENGTH_SHORT).show()
                    } else {
                        currentScreen = "Editor"
                    }
                },
                onManageProjects = { showProjectDialog = true },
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
                        else -> runEditorTool(tool)
                    }
                },
                onProyekBaru = { launchVideoPick() },
            )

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

            "Desktop" -> DesktopScreen(engine = engine, onBack = { currentScreen = previousScreenBeforeSub })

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

            "Templates" -> {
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
                    onSelectItem = { openFeedItem(it) },
                    onNavigateTab = { tab ->
                        when (tab) {
                            "Edit" -> currentScreen = "Home"
                            "Template" -> currentScreen = "Templates"
                            "Saya" -> currentScreen = "Profile"
                        }
                    },
                )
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
                onClose = { if (!applyingSlots) currentScreen = "TemplateDetail" },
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
                            val result = withContext(Dispatchers.IO) {
                                runCatching { engine.applyTemplateSlots(selectedTemplate, slotsSnapshot) }
                            }
                            applyingSlots = false
                            if (result.isFailure || result.getOrNull().isNullOrEmpty()) {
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
                    onSelectClipFilter = { filterName ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipFilter(id, filterName)
                        syncFromEngine()
                    },
                    onAdjustClipColor = { b, c, s, recordUndo ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipAdjust(id, b, c, s, recordUndo)
                        syncFromEngine()
                    },
                    onTransformClip = { mirror, rotDeg ->
                        val id = selectedClipId ?: clips.firstOrNull()?.id ?: return@CapCutStudioEditorScreen
                        engine.setClipTransform(id, mirror, rotDeg)
                        syncFromEngine()
                    },
                    onSelectClipAnimation = { clipId, preset ->
                        engine.setClipAnimation(clipId, preset)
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
                    onAddTextOverlay = { label, colorArgb, durSec ->
                        engine.addTextOverlay(label, "Bold", colorArgb, durSec)
                        syncFromEngine()
                    },
                    onUpdateTextOverlay = { id, label, colorArgb, durSec ->
                        engine.updateTextOverlay(id, label, "Bold", colorArgb, durSec)
                        syncFromEngine()
                    },
                    onDeleteTextOverlay = { id ->
                        engine.deleteTextOverlay(id)
                        syncFromEngine()
                    },
                    onSetSticker = { id, placement, start, length ->
                        runCatching { engine.setSticker(id, placement, start, length) }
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
                    onTrimClip = { clipId, sourceIn, sourceOut ->
                        runCatching { engine.trimClip(clipId, sourceIn, sourceOut) }
                            .onSuccess { syncFromEngine() }
                            .onFailure { err ->
                                Toast.makeText(context, err.message ?: "Batas pangkas melebihi durasi klip", Toast.LENGTH_SHORT).show()
                            }
                    },
                )

                if (currentScreen == "ExportModal") {
                    val startExport = {
                        if (!exporting) {
                            exporting = true
                            scope.launch {
                                val exported = runCatching { engine.exportTimelineMp4(context, exportRes, exportFps) }
                                exporting = false
                                exported.onSuccess { uri ->
                                    val saved = if (uri.scheme == "content") {
                                        "Video tersimpan di galeri"
                                    } else {
                                        "Video tersimpan di file lokal"
                                    }
                                    Toast.makeText(context, saved, Toast.LENGTH_LONG).show()
                                    currentScreen = "Editor"
                                }.onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Ekspor gagal", Toast.LENGTH_LONG).show()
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
                    )
                }
            }
        }

    }
}

/**
 * 1:1 Replica of CapCut 20.0.0 Light Home Screen (`capcut_05_edit_home.png`).
 */
@Composable
private fun CatalogPage(
    activeEffects: List<String>,
    hasClips: Boolean,
    onBack: () -> Unit,
    onToggleLut: (String) -> Unit,
    onAttachSfx: (String) -> Unit,
    onOpenEditor: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(LightBg).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = InkBlack, fontSize = 22.sp, modifier = Modifier.clickable { onBack() }.padding(4.dp))
            Text(
                if (hasClips) "Buka Editor Audio" else "Pilih Video",
                color = CapCutActionTeal,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { onOpenEditor() }.padding(4.dp),
            )
        }
        Text("Katalog LUT & SFX", color = InkBlack, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("LUT Warna Ekspor (ketuk untuk aktifkan/matikan)", color = InkBlack, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConcatCatalog.luts.forEach { name ->
                val active = activeEffects.contains("LUT $name")
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) InkBlack else LightCardGray)
                        .clickable { onToggleLut(name) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        if (active) "$name ✓" else name,
                        color = if (active) Color.White else InkBlack,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Text("Efek Suara SFX (ketuk untuk pasang ke timeline)", color = InkBlack, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConcatCatalog.sfx.forEach { name ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(LightCardGray)
                        .clickable { onAttachSfx(name) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("+ $name", color = InkBlack, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text("Template CapCut lengkap tersedia langsung di tab Template.", color = MutedGray, fontSize = 13.sp)
    }
}

@Composable
internal fun CapCutCleanHomeScreen(
    clips: List<ClipView>,
    duration: Double,
    thumbnail: ImageBitmap?,
    onVideoBaru: () -> Unit,
    onEditFoto: () -> Unit,
    onOpenDraft: () -> Unit,
    onNavigateTab: (String) -> Unit,
    onQuickTool: (String) -> Unit,
    onManageProjects: () -> Unit = {},
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFFE5F8FC), Color(0xFFFFFFFF), Color(0xFFFFFFFF)),
                    startY = 0f,
                    endY = 650f,
                )
            )
    ) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(50.dp))

            // 1. Two Hero Cards: "Video baru" (left, wider) & "Edit foto" (right) — exact match to capcut_05_edit_home.png
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .weight(1.7f)
                        .height(120.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFFB3F2FD), Color(0xFF67D7F8))
                            )
                        )
                        .clickable { onVideoBaru() },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CapCutIcons.PlusBoxFilled(size = 36.dp)
                        Text(
                            "Video baru",
                            color = InkBlack,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                Box(
                    Modifier
                        .weight(1f)
                        .height(120.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFFB3EEFC), Color(0xFF7ED9FA))
                            )
                        )
                        .clickable { onEditFoto() },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CapCutIcons.PhotoFrameFilled(size = 36.dp)
                        Text(
                            "Edit foto",
                            color = InkBlack,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(17.dp))

            // 2. 8 Vector Tools Grid (All 100% Real Local Features)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeToolTile(Modifier.weight(1f), "AutoCut", { CapCutIcons.AutoCut() }) { onQuickTool("AutoCut") }
                HomeToolTile(Modifier.weight(1f), "Retouch", { CapCutIcons.RetouchFace() }) { onQuickTool("Retouch") }
                HomeToolTile(Modifier.weight(1f), "Kecepatan", { CapCutIcons.SpeedometerIcon(color = InkBlack) }) { onQuickTool("Kecepatan") }
                HomeToolTile(Modifier.weight(1f), "Audio", { CapCutIcons.AudioNote(color = InkBlack) }) { onQuickTool("Audio") }
            }

            Spacer(Modifier.height(3.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeToolTile(Modifier.weight(1f), "Editor foto", { CapCutIcons.PhotoEditor() }) { onQuickTool("Editor foto") }
                HomeToolTile(Modifier.weight(1f), "Pembuat\nsampul", { CapCutIcons.CoverMaker() }) { onQuickTool("Pembuat sampul") }
                HomeToolTile(Modifier.weight(1f), "Editor desktop", { CapCutIcons.DesktopCut() }) { onQuickTool("Editor desktop") }
                HomeToolTile(Modifier.weight(1f), "Semua alat", { CapCutIcons.GridFour() }) { onQuickTool("Semua alat") }
            }

            Spacer(Modifier.height(24.dp))

            // 3. "Proyek" Header + List Manage Icon on the right
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Proyek",
                    color = InkBlack,
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Box(Modifier.clickable { onManageProjects() }.padding(4.dp)) {
                    CapCutIcons.ListManageIcon(size = 24.dp, color = InkBlack)
                }
            }

            Spacer(Modifier.height(16.dp))

            val lead = clips.firstOrNull()
            if (lead != null) {
                val title = lead.name.substringBeforeLast('.').ifBlank { "Proyek" }
                val file = File(lead.sourcePath)
                val stamp = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()))
                val mega = if (file.isFile && file.length() > 0L) "${file.length() / (1024 * 1024)}MB" else ""
                val totalSec = duration.toInt().coerceAtLeast(0)
                val clock = "%02d:%02d".format(totalSec / 60, totalSec % 60)
                val meta = listOf(mega, clock).filter { it.isNotBlank() }.joinToString("  |  ")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDraft() }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF16161A)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumbnail != null) {
                            Image(
                                bitmap = thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CapCutIcons.ScissorsNav(size = 24.dp, color = Color(0xFF8A8B91))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            title,
                            color = InkBlack,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(stamp, color = MutedGray, fontSize = 12.sp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CapCutIcons.ScissorsNav(size = 12.dp, color = MutedGray)
                            Text(meta, color = MutedGray, fontSize = 12.sp)
                        }
                    }
                    Box(Modifier.clickable { onManageProjects() }.padding(6.dp)) {
                        CapCutIcons.ThreeDotsHorizontal(size = 20.dp, color = MutedGray)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }

        // 4. Clean White Bottom Navigation Bar (`Edit` | `Template` | `Kotak Masuk` | `Saya`)
        CapCutLightBottomBar(activeTab = "Edit", onSelectTab = onNavigateTab)
    }
}

internal fun editorPanelForTool(tool: String): String? = when (tool) {
    "Retouch" -> "RetouchWajah"
    "Kecepatan", "Sesuaikan kecepatan" -> "KecepatanNormal"
    "Kurva kecepatan" -> "KecepatanKurva"
    "Audio", "Tambah audio" -> "Audio"
    "Filter & Warna" -> "Filter"
    "Tambah teks" -> "Teks"
    "Subtitle otomatis" -> "SubtitleLokal"
    "Stiker" -> "Stiker"
    "Edit klip" -> "ClipEdit"
    "Pangkas klip" -> "Trim"
    "Putar / cermin" -> "Transform"
    "Animasi klip" -> "Animasi"
    "Opasitas & fade" -> "OpacityFade"
    "Topeng" -> "Topeng"
    "Penyesuaian warna" -> "Sesuaikan"
    "Volume klip" -> "Volume"
    "Rasio kanvas" -> "Rasio"
    "Transisi" -> "Transisi"
    "Efek video" -> "EfekGrid"
    "Rekam suara" -> "RekamAudio"
    "Kurangi noise" -> "NoiseReduction"
    "Efek suara" -> "SfxPanel"
    else -> null
}

/** Quick links to working editor panels and standalone tools. */
@Composable
internal fun CapCutSemuaAlatScreen(
    onClose: () -> Unit,
    onSelectTool: (String) -> Unit,
    onProyekBaru: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFFE5F8FC), Color(0xFFF6F7F9), Color(0xFFF6F7F9)),
                    startY = 0f,
                    endY = 600f,
                )
            )
    ) {
        // Top Header: "Semua alat" on left, "✕" on right
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Semua alat", color = InkBlack, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                "✕",
                color = InkBlack,
                fontSize = 22.sp,
                modifier = Modifier.clickable { onClose() }.padding(4.dp),
            )
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text("Edit Video", color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "AutoCut", { CapCutIcons.AutoCut() }) { onSelectTool("AutoCut") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Sesuaikan\nkecepatan", { CapCutIcons.SpeedometerIcon(color = InkBlack) }) { onSelectTool("Sesuaikan kecepatan") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Retouch", { CapCutIcons.RetouchFace() }) { onSelectTool("Retouch") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Filter & Warna", { CapCutIcons.SparkleRetouch(color = InkBlack) }) { onSelectTool("Filter & Warna") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Tambah teks", { CapCutIcons.TextT(color = InkBlack) }) { onSelectTool("Tambah teks") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Tambah audio", { CapCutIcons.AudioNote(color = InkBlack) }) { onSelectTool("Tambah audio") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Katalog LUT\n& SFX", { CapCutIcons.MagicStar(color = InkBlack) }) { onSelectTool("Katalog LUT & SFX") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Editor desktop", { CapCutIcons.DesktopCut() }) { onSelectTool("Editor desktop") }
            }

            // Section 2: Pengeditan foto
            Text("Pengeditan foto", color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Editor foto", { CapCutIcons.PhotoEditor() }) { onSelectTool("Editor foto") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Pembuat\nsampul", { CapCutIcons.CoverMaker() }) { onSelectTool("Pembuat sampul") }
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            Text("Klip & kanvas", color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Edit klip", { CapCutIcons.SplitClipIcon(color = InkBlack) }) { onSelectTool("Edit klip") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Pangkas klip", { CapCutIcons.ScissorsNav(color = InkBlack) }) { onSelectTool("Pangkas klip") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Putar / cermin", { CapCutIcons.EditorActionIcon("transform", color = InkBlack) }) { onSelectTool("Putar / cermin") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Topeng", { CapCutIcons.EditorActionIcon("mask", color = InkBlack) }) { onSelectTool("Topeng") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Opasitas & fade", { CapCutIcons.EditorActionIcon("opacity", color = InkBlack) }) { onSelectTool("Opasitas & fade") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Penyesuaian warna", { CapCutIcons.EditorActionIcon("adjust", color = InkBlack) }) { onSelectTool("Penyesuaian warna") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Kurva kecepatan", { CapCutIcons.SpeedCurveGraphIcon(color = InkBlack) }) { onSelectTool("Kurva kecepatan") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Rasio kanvas", { CapCutIcons.AspectRatioBoxIcon(color = InkBlack) }) { onSelectTool("Rasio kanvas") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Transisi", { ClipTransitionIcon(color = InkBlack) }) { onSelectTool("Transisi") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Animasi klip", { ClipAnimationIcon(color = InkBlack) }) { onSelectTool("Animasi klip") }
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
            Text("Suara & efek", color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Volume klip", { CapCutIcons.EditorActionIcon("volume", color = InkBlack) }) { onSelectTool("Volume klip") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Rekam suara", { CapCutIcons.EditorActionIcon("record", color = InkBlack) }) { onSelectTool("Rekam suara") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Efek suara", { CapCutIcons.AudioNote(color = InkBlack) }) { onSelectTool("Efek suara") }
                SemuaAlatWhiteTile(Modifier.weight(1f), "Efek video", { CapCutIcons.MagicStar(color = InkBlack) }) { onSelectTool("Efek video") }
            }
            if (RnnoiseDenoiser.isAvailable) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SemuaAlatWhiteTile(Modifier.weight(1f), "Kurangi noise", { AudioDenoiseIcon(InkBlack) }) { onSelectTool("Kurangi noise") }
                    Spacer(Modifier.weight(3f))
                }
            }
            Text("Lapisan", color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SemuaAlatWhiteTile(Modifier.weight(1f), "Stiker", { CapCutIcons.PeeledStickerIcon(color = InkBlack) }) { onSelectTool("Stiker") }
                if (LocalWhisper.available) {
                    SemuaAlatWhiteTile(Modifier.weight(1f), "Subtitle otomatis", { CapCutIcons.CaptionsCc(color = InkBlack) }) {
                        onSelectTool("Subtitle otomatis")
                    }
                    Spacer(Modifier.weight(2f))
                } else {
                    Spacer(Modifier.weight(3f))
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // Bottom Full-Width Sky-Blue Gradient Button: [+ Proyek baru]
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color(0xFF47C7F0), Color(0xFF67D7F8))
                    )
                )
                .clickable { onProyekBaru() },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CapCutIcons.PlusBoxFilled(size = 24.dp)
                Text("Proyek baru", color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SemuaAlatWhiteTile(
    modifier: Modifier,
    title: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier.clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Text(
            title,
            color = InkBlack,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Concat's "Saya" screen: device info & desktop pairing shortcut.
 */
@Composable
internal fun CapCutAccountScreen(
    onOpenDesktop: () -> Unit,
    onNavigateTab: (String) -> Unit,
) {
    val context = LocalContext.current
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    Column(Modifier.fillMaxSize().background(LightBg)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(56.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).background(Color(0xFF0D0E15)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = androidx.compose.ui.res.painterResource(R.mipmap.ic_launcher_foreground),
                            contentDescription = "Concat",
                            modifier = Modifier.size(72.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Concat", color = InkBlack, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Editor video yang berjalan di perangkat ini.", color = MutedGray, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(28.dp))
                ProfileRow("Editor desktop", "Kirim proyek ke Concat desktop", onOpenDesktop)
                if (versionName.isNotBlank()) ProfileRow("Versi", versionName, null)
            }
        }
        CapCutLightBottomBar(activeTab = "Saya", onSelectTab = onNavigateTab)
    }
}

@Composable
private fun ProfileRow(title: String, subtitle: String, onClick: (() -> Unit)?) {
    Column(
        Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, color = InkBlack, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = MutedGray, fontSize = 13.sp)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(DividerLight))
}

@Composable
private fun HomeToolTile(
    modifier: Modifier,
    title: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier.clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(LightCardGray),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Text(
            title,
            color = InkBlack,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            lineHeight = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CapCutLightBottomBar(
    activeTab: String,
    onSelectTab: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(LightBg)) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(DividerLight))
        Row(
            Modifier.fillMaxWidth().height(62.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val editColor = if (activeTab == "Edit") InkBlack else MutedGray
            Column(
                Modifier.clickable { onSelectTab("Edit") }.padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CapCutIcons.ScissorsNav(size = 22.dp, color = editColor)
                Text("Edit", color = editColor, fontSize = 11.sp, fontWeight = if (activeTab == "Edit") FontWeight.Bold else FontWeight.Normal)
            }

            val tplColor = if (activeTab == "Template") InkBlack else MutedGray
            Column(
                Modifier.clickable { onSelectTab("Template") }.padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CapCutIcons.TemplateCardsNav(size = 22.dp, color = tplColor, filled = activeTab == "Template")
                Text("Template", color = tplColor, fontSize = 11.sp, fontWeight = if (activeTab == "Template") FontWeight.Bold else FontWeight.Normal)
            }

            val sayaColor = if (activeTab == "Saya") InkBlack else MutedGray
            Column(
                Modifier.clickable { onSelectTab("Saya") }.padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CapCutIcons.UserNav(size = 22.dp, color = sayaColor)
                Text("Saya", color = sayaColor, fontSize = 11.sp, fontWeight = if (activeTab == "Saya") FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

/**
 * 1:1 Replica of CapCut Fullscreen Template Detail Screen (`capcut_03_template_detail.png`).
 */
@Composable
internal fun CapCutTemplateDetailPlayerScreen(
    template: CapCutTemplateMeta,
    analyzing: Boolean = false,
    onBack: () -> Unit,
    onUseTemplate: () -> Unit,
) {
    var previewFailed by remember(template.previewVideoUrl) { mutableStateOf(false) }
    var activeVideoView by remember(template.previewVideoUrl) { mutableStateOf<VideoView?>(null) }
    val lifecycleContext = LocalContext.current

    DisposableEffect(lifecycleContext, activeVideoView) {
        val owner = lifecycleContext as? LifecycleOwner
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> runCatching { activeVideoView?.pause() }
                Lifecycle.Event.ON_RESUME -> if (!previewFailed) runCatching { activeVideoView?.start() }
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    DisposableEffect(template.previewVideoUrl) {
        onDispose {
            runCatching { activeVideoView?.stopPlayback() }
            activeVideoView = null
        }
    }

    Box(Modifier.fillMaxSize().background(StudioBlack)) {
        // Only play the preview supplied by the resolved template.
        if (!previewFailed && (template.previewVideoUrl.startsWith("https://") || template.previewVideoUrl.startsWith("http://"))) {
            key(template.previewVideoUrl) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        VideoView(context).apply {
                            activeVideoView = this
                            setOnErrorListener { _, _, _ ->
                                previewFailed = true
                                true
                            }
                            setVideoURI(Uri.parse(template.previewVideoUrl))
                            setOnPreparedListener { player -> player.isLooping = true; start() }
                        }
                    },
                )
            }
        } else {
            Text(
                "Pratinjau tidak tersedia",
                color = StudioMuted,
                modifier = Modifier.align(Alignment.Center),
                fontSize = 14.sp,
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x55000000), Color.Transparent, Color(0xCC000000))
                    )
                )
        )

        // Top Back Chevron
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(16.dp)
                .size(40.dp)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Text("‹", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Light)
        }

        // Bottom Info & "Gunakan template" Teal Button
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (template.author.isNotBlank()) {
                Text(
                    template.author,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (template.usageText.isNotBlank()) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x66000000))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CapCutIcons.ScissorsNav(size = 11.dp, color = Color.White)
                        Text(template.usageText.replace(" uses", ""), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (template.likeCount >= 0) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x66000000))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CapCutIcons.HeartOutline(size = 11.dp)
                        Text(formatCount(template.likeCount), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x66000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatTimecode(template.totalDurationSec), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x66000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${template.segmentCount} Klip", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (analyzing) StudioElevated else CapCutActionTeal)
                    .clickable(enabled = !analyzing) { onUseTemplate() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (analyzing) "Menganalisis template…" else "Gunakan template",
                    color = if (analyzing) Color.White else InkBlack,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * 1:1 Replica of CapCut Slot Media Picker Screen (`capcut_04_template_clip_slots.png`).
 */
@Composable
internal fun CapCutCleanSlotPickerScreen(
    template: CapCutTemplateMeta,
    slots: List<TemplateSlot>,
    activeSlotCursor: Int,
    applying: Boolean = false,
    onSelectSlotCursor: (Int) -> Unit,
    onClose: () -> Unit,
    onPickVideo: () -> Unit,
    onClearSlot: (Int) -> Unit,
    onNextStep: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(StudioBlack)) {
        // 1. Header: [✕]   [Pilih Media]
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "✕",
                color = if (applying) StudioMuted else Color.White,
                fontSize = 20.sp,
                modifier = Modifier.clickable(enabled = !applying) { onClose() }.padding(8.dp),
            )
            Text(
                "Pilih Media",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(28.dp))
        }

        // Android's photo picker supplies actual videos and handles scoped-storage access.
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Pilih video untuk slot ${activeSlotCursor + 1}", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Video dipilih dari galeri perangkat", color = StudioMuted, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier.clip(RoundedCornerShape(8.dp)).background(if (applying) StudioElevated else CapCutActionTeal)
                    .clickable(enabled = !applying) { onPickVideo() }.padding(horizontal = 24.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Buka galeri", color = if (applying) StudioMuted else InkBlack, fontWeight = FontWeight.Bold)
            }
        }

        // 4. Bottom Slot Tray (`1: 9,2s`, `2: 3,0s`, `3: 2,0s`, `4: 4,0s`, `5: 2,8s` + "Pilih 5 item" + "Berikutnya")
        Column(
            Modifier.fillMaxWidth().background(StudioBlack).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for ((idx, slot) in slots.withIndex()) {
                    val isSelected = activeSlotCursor == idx
                    val filled = slot.assignedFile != null
                    Box(
                        Modifier
                            .size(width = 68.dp, height = 68.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(StudioSurface)
                            .border(
                                width = if (isSelected) 2.dp else 0.dp,
                                color = if (isSelected) Color.White else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = !applying) { onSelectSlotCursor(idx) },
                    ) {
                        if (filled) {
                            Box(Modifier.fillMaxSize().background(StudioElevated))
                            Text(
                                slot.assignedName,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 4.dp, vertical = 5.dp),
                                color = Color.White,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                                    .clip(CircleShape).background(Color(0xAA000000))
                                    .clickable(enabled = !applying) { onClearSlot(idx) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("×", color = Color.White, fontSize = 13.sp)
                            }
                        }

                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(5.dp)
                                .size(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0x88000000)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${slot.index}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }

                        Text(
                            "${"%.1f".format(slot.durationSec).replace('.', ',')}s",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.Center),
                        )


                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val filledCount = slots.count { it.assignedFile != null }
                Text(
                    if (filledCount == 0) "Pilih ${slots.size} item" else "$filledCount item dipilih",
                    color = StudioMuted,
                    fontSize = 13.sp,
                )

                Box(
                    Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (!applying && slots.isNotEmpty() && filledCount == slots.size) CapCutActionTeal else StudioElevated)
                        .clickable(enabled = !applying && slots.isNotEmpty() && filledCount == slots.size) { onNextStep() }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (applying) "Menyiapkan…" else "Berikutnya",
                        color = if (!applying && slots.isNotEmpty() && filledCount == slots.size) InkBlack else Color(0xFFBBBBBF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/**
 * 1:1 Replica of CapCut 20.0.0 Studio Matte Dark Video Editor Workspace
 * (`CAPCUT_10_root_bottom_bar.png` through `CAPCUT_21_rasio_aspek.png`).
 */
@Composable
private fun CapCutStudioEditorScreen(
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
    onSelectClipFilter: (String) -> Unit,
    onAdjustClipColor: (Float, Float, Float, Boolean) -> Unit,
    onTransformClip: (String, Int) -> Unit,
    onSelectClipAnimation: (String, ClipAnimationPreset) -> Unit,
    onOpacityFadeClip: (Double, Double, Double, Boolean) -> Unit,
    onSelectClipMask: (String) -> Unit,
    onSetClipSpeed: (Double, Boolean, Boolean) -> Unit,
    onSelectSpeedPreset: (String) -> Unit,
    onAddTextOverlay: (String, Int, Double) -> Unit,
    onUpdateTextOverlay: (String, String, Int, Double) -> Unit,
    onDeleteTextOverlay: (String) -> Unit,
    onSetSticker: (String?, StickerPlacement, Double, Double) -> Boolean,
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
    onTrimClip: (String, Double, Double) -> Unit,
) {
    val aspect = canvasAspect.coerceIn(0.1f, 10f)
    var ratioChoiceLabel by remember(selectedRatioOption) { mutableStateOf(selectedRatioOption) }
    var showTextDialog by remember { mutableStateOf(false) }
    var editingTextItem by remember { mutableStateOf<TextOverlayItem?>(null) }
    var showStickerDialog by remember { mutableStateOf(false) }
    var editingSticker by remember { mutableStateOf<TextOverlayItem?>(null) }
    var stickerStart by remember { mutableStateOf(0.0) }
    var inspectingAudioId by remember { mutableStateOf<String?>(null) }
    val (stickers, captions) = remember(texts) { texts.partition { it.stickerPlacement != null } }

    fun openSticker(item: TextOverlayItem? = null) {
        engine.pause()
        editingSticker = item
        stickerStart = item?.startSec ?: position.coerceIn(0.0, (duration - 0.2).coerceAtLeast(0.0))
        showStickerDialog = true
    }

    LaunchedEffect(activeTab) {
        if (activeTab == "Stiker") {
            openSticker()
            onSelectTab("Root")
        }
    }

    val sortedClips = remember(clips) { clips.sortedBy { it.start } }
    val clipAtPlayhead = sortedClips.firstOrNull { position >= it.start && position < it.start + it.duration }
    val previewClip = clipAtPlayhead
        ?: if (sortedClips.isNotEmpty() && position >= (sortedClips.last().let { it.start + it.duration } - 0.02)) sortedClips.last() else sortedClips.firstOrNull()
    val activeClip = sortedClips.firstOrNull { it.id == selectedClipId } ?: previewClip
    val hasColorGrade = previewClip?.let {
        it.filterName.isNotBlank() || it.adjust.isNotBlank() ||
            it.brightness != 0f || it.contrast != 0f || it.saturation != 0f
    } == true
    val canPreviewGrade = remember(clips, audios, texts, activeEffects) {
        activeEffects.isEmpty() && runCatching { HardwareExporter.supports(engine.exportProject()) }.getOrDefault(false)
    } && hasColorGrade
    var colorPreviewVisible by remember { mutableStateOf(false) }
    LaunchedEffect(canPreviewGrade, previewClip?.id) { if (!canPreviewGrade) colorPreviewVisible = false }

    if (showTextDialog) {
        EditorTextDialog(
            initial = editingTextItem,
            onDismiss = { showTextDialog = false },
            onSave = { label, colorArgb, durSec ->
                val cur = editingTextItem
                if (cur == null) onAddTextOverlay(label, colorArgb, durSec)
                else onUpdateTextOverlay(cur.id, label, colorArgb, durSec)
            },
            onDelete = editingTextItem?.let { item ->
                {
                    showTextDialog = false
                    onDeleteTextOverlay(item.id)
                }
            },
        )
    }
    if (showStickerDialog) {
        StickerEditorDialog(
            initial = editingSticker,
            canvasAspect = canvasAspect,
            maxDuration = duration - stickerStart,
            onDismiss = { showStickerDialog = false },
            onSave = { placement, length ->
                if (onSetSticker(editingSticker?.id, placement, stickerStart, length)) showStickerDialog = false
            },
            onDelete = editingSticker?.let { item ->
                {
                    showStickerDialog = false
                    onDeleteTextOverlay(item.id)
                }
            },
        )
    }

    Column(Modifier.fillMaxSize().background(StudioBlack)) {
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

        // 2. Video preview. Colour, masks and effects are applied during export.
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val activeMirror = previewClip?.mirror.orEmpty()
            val mirrorX = if (activeMirror == "Horizontal" || activeMirror == "Both") -1f else 1f
            val mirrorY = if (activeMirror == "Vertical" || activeMirror == "Both") -1f else 1f
            val rotDeg = (previewClip?.rotationDeg ?: 0).toFloat()
            val localSec = if (previewClip != null) (position - previewClip.start).coerceAtLeast(0.0) else 0.0
            val animation = ClipAnimation.sample(previewClip?.animation.orEmpty(), previewClip?.duration ?: 0.0, localSec)
            val previewAlpha = if (previewClip != null) {
                EditOps.pictureWeight(previewClip, localSec).toFloat().coerceIn(0f, 1f)
            } else 1f

            Box(
                Modifier
                    .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                    .clipToBounds(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = mirrorX * animation.scale
                            scaleY = mirrorY * animation.scale
                            translationX = size.width * animation.translationX
                            translationY = size.height * animation.translationY
                            rotationZ = rotDeg
                            alpha = previewAlpha * animation.opacity
                        },
                ) {
                    key(aspect) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                TextureView(context).apply {
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        private var boundSurface: AndroidSurface? = null
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                            val s = AndroidSurface(st)
                                            boundSurface = s
                                            runCatching { engine.attachSurface(1UL, w.toUInt(), h.toUInt(), "hardware") }
                                            engine.bindAndroidSurface(s)
                                        }
                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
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

                    if (canPreviewGrade && previewClip != null) {
                        ColorEffectPreview(previewClip, position, playing) { colorPreviewVisible = it }
                    }


                }

                StickerPreviewLayer(stickers, position, Modifier.matchParentSize())
                val visibleTexts = captions.filter { position >= it.startSec && position <= it.startSec + it.durationSec }
                if (visibleTexts.isNotEmpty()) {
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 22.dp, start = 16.dp, end = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (t in visibleTexts) {
                            val textAlpha = EditOps.textOpacity(t, position)
                                .toFloat()
                                .coerceIn(0f, 1f)
                            Text(
                                t.text,
                                color = Color(t.colorArgb),
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .graphicsLayer { alpha = textAlpha }
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x66000000))
                                    .clickable {
                                        editingTextItem = t
                                        showTextDialog = true
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            if (!isFullscreenPreview && activeTab != "Root") {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 2.dp, vertical = 14.dp)
                        .border(1.dp, CapCutActionTeal.copy(alpha = 0.7f)),
                )
            }

            val hasExportOnlyPreview = (hasColorGrade && !colorPreviewVisible) ||
                (previewClip?.mask?.isNotBlank() == true && previewClip.mask != "Tidak Ada") || activeEffects.isNotEmpty()
            if (!isFullscreenPreview && hasExportOnlyPreview) {
                Text(
                    "Warna, efek dan topeng belum ditampilkan di pratinjau. Periksa hasil ekspor.",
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
                if (!previewClip?.filterName.isNullOrBlank()) add(previewClip!!.filterName)
                addAll(activeEffects.take(2))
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
                    .clickable { onTogglePlay() },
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
        val isLargeHalfSheet = activeTab in listOf("EfekGrid", "Trim", "OpacityFade", "Sesuaikan", "RekamAudio", "AudioInspector", "Transisi")
        if (!isLargeHalfSheet) {
            val dpPerSec = 48.dp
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

            Box(Modifier.fillMaxWidth().height(186.dp).background(StudioSurface)) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val half = maxWidth / 2
                    Row(Modifier.fillMaxSize().horizontalScroll(scroll)) {
                        Spacer(Modifier.width(half))
                        Column(Modifier.width(contentW)) {
                            // Ruler
                            Box(Modifier.fillMaxWidth().height(22.dp)) {
                                val ticks = kotlin.math.ceil(trackDur).toInt().coerceAtLeast(1)
                                for (s in 0 until ticks) {
                                    Text(
                                        "•",
                                        color = StudioMuted,
                                        fontSize = 8.sp,
                                        modifier = Modifier.offset(x = dpPerSec * (s + 0.5f)).align(Alignment.CenterStart),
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
                            }
                            // Main video track
                            Box(Modifier.fillMaxWidth().height(54.dp)) {
                                for (clip in sortedClips) {
                                    TimelineClipStrip(
                                        clip = clip,
                                        dpPerSec = dpPerSec,
                                        selected = clipSelected && clip.id == activeClip?.id,
                                        showTrimHandles = clip.id == activeClip?.id,
                                        onSelect = {
                                            onSelectClip(clip.id)
                                            onSelectTab("ClipEdit")
                                        },
                                        onTrimEdge = {
                                            onSelectClip(clip.id)
                                            onSelectTab("Trim")
                                        },
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            // Text and stickers remain separate so one cannot hide the other's edit control.
                            for ((isSticker, items) in listOf(false to captions, true to stickers)) {
                                if (items.isEmpty()) continue
                                Box(Modifier.fillMaxWidth().height(28.dp)) {
                                    for (t in items) {
                                        Box(
                                            Modifier
                                                .offset(x = dpPerSec * t.startSec.toFloat())
                                                .width((dpPerSec * t.durationSec.toFloat()).coerceAtLeast(52.dp))
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isSticker) Color(0xFF466287) else Color(0xFFA86434))
                                                .clickable {
                                                    if (isSticker) openSticker(t)
                                                    else {
                                                        editingTextItem = t
                                                        showTextDialog = true
                                                    }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                        ) {
                                            Text(t.text, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                            // Tappable audio track
                            if (audios.isNotEmpty()) {
                                Box(Modifier.fillMaxWidth().height(26.dp)) {
                                    for (a in audios) {
                                        val audioTitle = File(a.sourcePath).name.substringAfter("_", File(a.sourcePath).name)
                                        Box(
                                            Modifier
                                                .offset(x = dpPerSec * a.start.toFloat())
                                                .width((dpPerSec * a.duration.toFloat()).coerceAtLeast(56.dp))
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color(0xFF0E7490))
                                                .clickable {
                                                    inspectingAudioId = a.id
                                                    onSelectTab("AudioInspector")
                                                }
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        ) {
                                            Text(audioTitle, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        when (activeTab) {
            "Volume" -> ClipVolumePanel(
                clip = activeClip,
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
                onSelectFilter = onSelectClipFilter,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Sesuaikan" -> ClipAdjustPanel(
                clip = activeClip,
                onAdjust = onAdjustClipColor,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Transform" -> ClipTransformPanel(
                clip = activeClip,
                onTransform = onTransformClip,
                onDone = { onSelectTab("ClipEdit") },
            )
            "Animasi" -> ClipAnimationPanel(
                clip = activeClip,
                onSelect = { preset ->
                    activeClip?.let { clip ->
                        onSelectClipAnimation(clip.id, preset)
                        if (!playing && preset != ClipAnimationPreset.NONE) {
                            val offset = minOf(0.18, clip.duration / 4.0)
                            val local = when (preset) {
                                ClipAnimationPreset.FADE_OUT, ClipAnimationPreset.SLIDE_OUT, ClipAnimationPreset.ZOOM_OUT ->
                                    clip.duration - offset
                                else -> offset
                            }
                            onSeek(clip.start + local)
                        }
                    }
                },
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
                clip = activeClip,
                onUpdate = onOpacityFadeClip,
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
                    EditorPanelHeader("Efek Kecepatan", onDone = { onSelectTab("KecepatanMenu") })
                }
            }
            "Transisi" -> ClipTransitionPanel(
                engine = engine,
                clips = clips,
                position = position,
                onChanged = onChangeTransition,
                onDone = { onSelectTab("Root") },
            )
            "SubtitleLokal" -> LocalCaptionPanel(
                clip = activeClip,
                engine = engine,
                onChanged = onChangeTransition,
                onDone = { onSelectTab("Teks") },
            )
            "EfekGrid" -> HonestEffectGridPanel(
                frames = frames,
                activeEffects = activeEffects,
                onToggleEffect = onToggleEffect,
                onDone = { onSelectTab("Root") },
            )
            "RetouchWajah" -> HonestRetouchPanel(
                faceRetouchStrength = faceRetouchStrength,
                onChangeFaceSmooth = onChangeFaceSmooth,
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
                        onDone = { onSelectTab("Audio") },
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

                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = if (activeTab == "KecepatanMenu") Arrangement.SpaceAround else Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (activeTab) {
                            "ClipEdit" -> {
                                EditorBarIconItem("Bagi", { CapCutIcons.SplitClipIcon() }) { onSplitClip() }
                                EditorBarIconItem("Pangkas", { CapCutIcons.ScissorsNav(color = Color.White) }) { onSelectTab("Trim") }
                                EditorBarIconItem("Kecepatan", { CapCutIcons.SpeedometerIcon() }) { onSelectTab("KecepatanMenu") }
                                EditorBarIconItem("Volume", { CapCutIcons.EditorActionIcon("volume") }) { onSelectTab("Volume") }
                                EditorBarIconItem("Filter", { CapCutIcons.EditorActionIcon("filter") }) { onSelectTab("Filter") }
                                EditorBarIconItem("Sesuaikan", { CapCutIcons.EditorActionIcon("adjust") }) { onSelectTab("Sesuaikan") }
                                EditorBarIconItem("Putar/Cermin", { CapCutIcons.EditorActionIcon("transform") }) { onSelectTab("Transform") }
                                EditorBarIconItem("Animasi", { ClipAnimationIcon() }) { onSelectTab("Animasi") }
                                EditorBarIconItem("Opasitas", { CapCutIcons.EditorActionIcon("opacity") }) { onSelectTab("OpacityFade") }
                                EditorBarIconItem("Balik", { CapCutIcons.EditorActionIcon("reverse") }) { onToggleBalik() }
                                EditorBarIconItem("Bekukan", { CapCutIcons.EditorActionIcon("freeze") }) { onToggleFreeze() }
                                EditorBarIconItem("Topeng", { CapCutIcons.EditorActionIcon("mask") }) { onSelectTab("Topeng") }
                                EditorBarIconItem("Retouch", { CapCutIcons.RetouchFace(color = Color.White) }) { onSelectTab("RetouchWajah") }
                                EditorBarIconItem("Duplikat", { CapCutIcons.EditorActionIcon("duplicate") }) { onDuplicateClip() }
                                EditorBarIconItem("Hapus", { CapCutIcons.TrashBinIcon() }) { onDeleteClip() }
                            }
                            "KecepatanMenu" -> {
                                EditorBarIconItem("Normal", { CapCutIcons.SpeedNormalGraphIcon() }) { onSelectTab("KecepatanNormal") }
                                EditorBarIconItem("Efek\nkecepatan", { CapCutIcons.SpeedometerIcon() }) { onSelectTab("KecepatanKurva") }
                            }
                            "Teks" -> {
                                EditorBarIconItem("Tambahkan\nteks", { CapCutIcons.TextAddAIcon() }) {
                                    editingTextItem = null
                                    showTextDialog = true
                                }
                                if (LocalWhisper.available) {
                                    EditorBarIconItem("Subtitle\notomatis", { CapCutIcons.CaptionsCc() }) {
                                        onSelectTab("SubtitleLokal")
                                    }
                                }
                                Text(
                                    if (texts.isEmpty()) "Ketuk Tambahkan teks untuk menulis" else "${texts.size} teks aktif (ketuk di timeline untuk edit)",
                                    color = StudioMuted,
                                    fontSize = 11.sp,
                                )
                            }
                            "Audio" -> {
                                EditorBarIconItem("Suara", { CapCutIcons.AudioNote() }) { onPickAudio() }
                                EditorBarIconItem("Rekam", { CapCutIcons.EditorActionIcon("record") }) { onSelectTab("RekamAudio") }
                                EditorBarIconItem("Ekstrak", { CapCutIcons.EditorActionIcon("extract") }) { onExtractAudio() }
                                if (RnnoiseDenoiser.isAvailable) {
                                    EditorBarIconItem("Kurangi noise", { AudioDenoiseIcon() }) { onSelectTab("NoiseReduction") }
                                }
                                EditorBarIconItem("SFX", { CapCutIcons.MagicStar() }) { onSelectTab("SfxPanel") }
                            }
                            else -> {
                                EditorBarIconItem("Edit", { CapCutIcons.ScissorsNav(color = Color.White) }) { onSelectTab("ClipEdit") }
                                EditorBarIconItem("Audio", { CapCutIcons.AudioNote() }) { onSelectTab("Audio") }
                                EditorBarIconItem("Teks", { CapCutIcons.TextT() }) { onSelectTab("Teks") }
                                EditorBarIconItem("Stiker", { CapCutIcons.PeeledStickerIcon() }) { openSticker() }
                                EditorBarIconItem("Efek", { CapCutIcons.MagicStar() }) { onSelectTab("EfekGrid") }
                                EditorBarIconItem("Transisi", { ClipTransitionIcon() }) { onSelectTab("Transisi") }
                                EditorBarIconItem("Filter", { CapCutIcons.EditorActionIcon("filter") }) { onSelectTab("Filter") }
                                EditorBarIconItem("Sesuaikan", { CapCutIcons.EditorActionIcon("adjust") }) { onSelectTab("Sesuaikan") }
                                EditorBarIconItem("Rasio aspek", { CapCutIcons.AspectRatioBoxIcon() }) { onSelectTab("Rasio") }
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

/**
 * 1:1 Replica of CapCut Export Bottom Sheet (`capcut_14_export_modal.png`).
 */
@Composable
internal fun CapCutCleanExportSheet(
    resolution: String,
    fps: Int,
    exporting: Boolean,
    onSelectRes: (String) -> Unit,
    onSelectFps: (Int) -> Unit,
    onDismiss: () -> Unit,
    onConfirmExport: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(StudioSurface)
                .clickable(enabled = false) {}
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Title Row: centered "Ekspor", right "✕"
            Box(Modifier.fillMaxWidth()) {
                Text(
                    "Ekspor",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    "✕",
                    color = Color.White,
                    fontSize = 18.sp,
                    modifier = Modifier.align(Alignment.CenterEnd).clickable { onDismiss() },
                )
            }

            // Resolution selector (`1080P >`) and FPS selector on two clean rows so neither clips
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Resolusi", color = MutedGray, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                for (res in listOf("720P", "1080P", "2K", "4K")) {
                    val active = resolution == res
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) Color.White else StudioElevated)
                            .clickable(enabled = !exporting) { onSelectRes(res) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            res,
                            color = if (active) InkBlack else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Frame rate", color = MutedGray, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                for (rate in listOf(30, 60)) {
                    val active = fps == rate
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) Color.White else StudioElevated)
                            .clickable(enabled = !exporting) { onSelectFps(rate) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            "maks ${rate}fps",
                            color = if (active) InkBlack else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // Direct watermark-free export to device gallery (no TikTok handoff required)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CapCutActionTeal)
                    .clickable(enabled = !exporting) { onConfirmExport() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (exporting) "Mengekspor…" else "Ekspor ke Galeri (Tanpa Watermark)",
                    color = InkBlack,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Text(
                "Langsung tersimpan bersih tanpa watermark — tidak perlu kirim ke TikTok",
                color = MutedGray,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            )
        }
    }
}
