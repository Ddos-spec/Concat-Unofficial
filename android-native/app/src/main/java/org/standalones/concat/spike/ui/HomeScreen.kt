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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/**
 * 1:1 Replica of CapCut 20.0.0 Light Home Screen (`capcut_05_edit_home.png`).
 */
@Composable
internal fun CatalogPage(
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
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ConcatCatalog.sfx) { name ->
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
    projects: List<ProjectSummary>,
    onVideoBaru: () -> Unit,
    onEditFoto: () -> Unit,
    onOpenProject: (String) -> Unit,
    onNavigateTab: (String) -> Unit,
    onQuickTool: (String) -> Unit,
    onManageProjects: () -> Unit = {},
    onRenameProject: (String, String) -> Unit = { _, _ -> },
    onDuplicateProject: (String) -> Unit = {},
    onDeleteProject: (String) -> Unit = {},
    templates: List<SavedTemplate> = emptyList(),
    onSaveTemplate: (String, String) -> Unit = { _, _ -> },
    onUseTemplate: (String) -> Unit = {},
    onDeleteTemplate: (String) -> Unit = {},
) {
    ProjectMenu(onRenameProject, onDuplicateProject, onDeleteProject, onSaveTemplate) { openMenu ->
    HomeContent(
        projects, onVideoBaru, onEditFoto, onOpenProject, onNavigateTab, onQuickTool, onManageProjects, openMenu,
        templates, onUseTemplate, onDeleteTemplate,
    )
    }
}

/** One of the user's own templates, to fill with other media. */
@Composable
private fun TemplateRow(template: SavedTemplate, onUse: () -> Unit, onDelete: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(template.name, color = InkBlack, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${template.slots.size} media  |  %.1f dtk".format(template.durationSec), color = MutedGray, fontSize = 12.sp)
        }
        TextButton(onClick = onUse, modifier = Modifier.semantics { contentDescription = "Pakai ${template.name}" }) {
            Text("Pakai")
        }
        if (onDelete != null) {
            TextButton(onClick = onDelete, modifier = Modifier.semantics { contentDescription = "Buang templat ${template.name}" }) {
                Text("Buang", color = Color(0xFFFF6B6B))
            }
        }
    }
}

@Composable
private fun HomeContent(
    projects: List<ProjectSummary>,
    onVideoBaru: () -> Unit,
    onEditFoto: () -> Unit,
    onOpenProject: (String) -> Unit,
    onNavigateTab: (String) -> Unit,
    onQuickTool: (String) -> Unit,
    onManageProjects: () -> Unit,
    onProjectMenu: (ProjectSummary) -> Unit,
    templates: List<SavedTemplate>,
    onUseTemplate: (String) -> Unit,
    onDeleteTemplate: (String) -> Unit,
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

            for (project in projects) {
                key(project.id) {
                    ProjectRow(project, onOpen = { onOpenProject(project.id) }, onMenu = { onProjectMenu(project) })
                }
            }
            if (templates.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Templat saya", color = InkBlack, fontSize = 17.5.sp, fontWeight = FontWeight.Bold)
                for (template in templates) {
                    key(template.id) {
                        TemplateRow(template, onUse = { onUseTemplate(template.id) }, onDelete = { onDeleteTemplate(template.id) })
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Templat siap pakai", color = InkBlack, fontSize = 17.5.sp, fontWeight = FontWeight.Bold)
            for (template in OwnTemplates.all) {
                key(template.id) {
                    TemplateRow(template, onUse = { onUseTemplate(template.id) })
                }
            }
            Spacer(Modifier.height(24.dp))
        }

        // 4. Clean White Bottom Navigation Bar (`Edit` | `Template` | `Kotak Masuk` | `Saya`)
        CapCutLightBottomBar(activeTab = "Edit", onSelectTab = onNavigateTab)
    }
}

/** One saved project: a frame of its first clip, its name, when it was changed and how long it is. */
@Composable
private fun ProjectRow(project: ProjectSummary, onOpen: () -> Unit, onMenu: () -> Unit) {
    val thumbnail by produceState<ImageBitmap?>(null, project.lead?.sourcePath, project.lead?.sourceOffset, project.coverPath) {
        value = withContext(Dispatchers.IO) {
            ProjectDraftStore.loadFirstClipThumbnail(listOfNotNull(project.lead), project.coverPath)
        }
    }
    val stamp = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(project.updatedAt))
    val totalSec = project.durationSec.toInt().coerceAtLeast(0)
    val meta = "${project.clipCount} klip  |  " + "%02d:%02d".format(totalSec / 60, totalSec % 60)
    Row(
        Modifier.fillMaxWidth().clickable { onOpen() }.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(68.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF16161A)),
            contentAlignment = Alignment.Center,
        ) {
            val image = thumbnail
            if (image != null) {
                Image(bitmap = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                CapCutIcons.ScissorsNav(size = 24.dp, color = Color(0xFF8A8B91))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                project.name,
                color = InkBlack,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stamp, color = MutedGray, fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CapCutIcons.ScissorsNav(size = 12.dp, color = MutedGray)
                Text(meta, color = MutedGray, fontSize = 12.sp)
            }
        }
        Box(
            Modifier.clickable { onMenu() }.semantics { contentDescription = "Menu ${project.name}" }.padding(6.dp),
        ) {
            CapCutIcons.ThreeDotsHorizontal(size = 20.dp, color = MutedGray)
        }
    }
}

/** The dialogs behind a project's three dots: rename, duplicate and delete. */
@Composable
private fun ProjectMenu(
    onRename: (String, String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSaveTemplate: (String, String) -> Unit,
    content: @Composable ((ProjectSummary) -> Unit) -> Unit,
) {
    var menu by remember { mutableStateOf<ProjectSummary?>(null) }
    var renaming by remember { mutableStateOf<ProjectSummary?>(null) }
    var deleting by remember { mutableStateOf<ProjectSummary?>(null) }
    content { menu = it }
    menu?.let { project ->
        AlertDialog(
            onDismissRequest = { menu = null },
            title = { Text(project.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(onClick = { menu = null; renaming = project }) { Text("Ganti nama") }
                    TextButton(onClick = { menu = null; onDuplicate(project.id) }) { Text("Gandakan") }
                    TextButton(onClick = { menu = null; onSaveTemplate(project.id, project.name) }) { Text("Simpan sebagai templat") }
                    TextButton(onClick = { menu = null; deleting = project }) { Text("Hapus", color = Color(0xFFFF6B6B)) }
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) { Text("Tutup") } },
        )
    }
    renaming?.let { project ->
        var name by remember(project.id) { mutableStateOf(project.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Ganti nama proyek") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.semantics { contentDescription = "Nama proyek" },
                )
            },
            confirmButton = {
                TextButton(onClick = { renaming = null; onRename(project.id, name) }, enabled = name.isNotBlank()) {
                    Text("Simpan")
                }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Batal") } },
        )
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus proyek ini?") },
            text = { Text("${project.name} dihapus dari daftar. Video asli di galeri tidak ikut terhapus.") },
            confirmButton = {
                TextButton(onClick = { deleting = null; onDelete(project.id) }) { Text("Hapus", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Batal") } },
        )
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
                SemuaAlatWhiteTile(Modifier.weight(1f), "Teleprompter", { CapCutIcons.TextT(color = InkBlack) }) { onSelectTool("Teleprompter") }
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
    var showAiSettings by remember { mutableStateOf(false) }
    if (showAiSettings) org.standalones.concat.spike.ai.AiCreatorSuiteUi { showAiSettings = false }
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
                            contentDescription = "CipCit",
                            modifier = Modifier.size(72.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("CipCit", color = InkBlack, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Editor video yang berjalan di perangkat ini.", color = MutedGray, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(28.dp))
                ProfileRow("Editor desktop", "Kirim proyek ke CipCit desktop", onOpenDesktop)
                ProfileRow("AI Engine & BYOK", "Device capability, provider keys, and cache") { showAiSettings = true }
                if (versionName.isNotBlank()) ProfileRow("Versi", versionName, null)
                ProfileRow("Tentang", "CipCit is based on Concat by Jareer Abdullah, AGPL-3.0", null)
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

