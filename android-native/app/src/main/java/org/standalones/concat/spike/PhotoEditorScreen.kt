package org.standalones.concat.spike

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PhotoBg = Color(0xFF141414)
private val PhotoSurface = Color(0xFF1C1C1C)
private val PhotoTeal = Color(0xFF00C2CB)

/**
 * Interactive offline Photo Editor & Cover Maker backed by [PhotoProcessor].
 * Every filter, brightness/contrast/saturation slider, rotation, flip, crop aspect,
 * and text overlay updates the live pixel preview and burns directly into JPEG output.
 */
@Composable
internal fun PhotoEditorScreen(
    imageFile: File?,
    coverMode: Boolean = false,
    hasProjectClips: Boolean = true,
    initialAspect: PhotoAspect = PhotoAspect.ASLI,
    onPickPhoto: () -> Unit,
    onBack: () -> Unit,
    onSaved: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    BackHandler { onBack() }

    val defaultAspect = if (coverMode && initialAspect == PhotoAspect.ASLI) PhotoAspect.STORY_9_16 else initialAspect
    var state by remember(imageFile?.absolutePath, coverMode, initialAspect) {
        mutableStateOf(PhotoEditState(aspect = defaultAspect))
    }
    var activeTool by remember { mutableStateOf("Filter") }
    var basePreviewBitmap by remember(imageFile?.absolutePath) { mutableStateOf<Bitmap?>(null) }
    var renderedPreview by remember(imageFile?.absolutePath) { mutableStateOf<ImageBitmap?>(null) }
    var loadError by remember(imageFile?.absolutePath) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            renderedPreview = null
            basePreviewBitmap = null
        }
    }

    // Text Add/Edit dialog state
    var showTextDialog by remember { mutableStateOf(false) }
    var editingTextId by remember { mutableStateOf<String?>(null) }
    var draftText by remember { mutableStateOf("") }
    var draftColor by remember { mutableStateOf(Color.White) }
    var draftSizeSp by remember { mutableStateOf(26f) }
    var draftPosY by remember { mutableStateOf(0.82f) }

    LaunchedEffect(imageFile?.absolutePath, imageFile?.lastModified()) {
        val file = imageFile ?: run {
            basePreviewBitmap = null
            renderedPreview = null
            loadError = null
            return@LaunchedEffect
        }
        loadError = null
        val loaded = withContext(Dispatchers.IO) {
            runCatching { PhotoProcessor.decodeBitmap(file, maxDim = 960) }
        }
        loaded.onSuccess { bmp ->
            basePreviewBitmap = bmp
        }.onFailure { err ->
            basePreviewBitmap = null
            renderedPreview = null
            loadError = err.message ?: "Foto gagal dibuka."
        }
    }

    LaunchedEffect(basePreviewBitmap, state) {
        val src = basePreviewBitmap ?: return@LaunchedEffect
        // Debounce rapid slider drags so intermediate bitmaps are skipped instead of flooding native memory.
        if (renderedPreview != null) delay(28)
        val out = withContext(Dispatchers.Default) {
            runCatching { PhotoProcessor.render(src, state) }.getOrNull()
        }
        if (out != null) {
            renderedPreview = out.asImageBitmap()
        }
    }

    if (showTextDialog) {
        val swatchColors = listOf(
            Color.White,
            Color(0xFF161823),
            Color(0xFFFFD600),
            Color(0xFF00C2CB),
            Color(0xFFFF4D4F),
        )
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text(if (editingTextId == null) "Tambah Teks Foto" else "Edit Teks Foto") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        placeholder = { Text("Ketik teks sampul atau foto...") },
                        singleLine = false,
                        maxLines = 3,
                    )
                    Text("Warna Teks", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        swatchColors.forEach { color ->
                            val selected = draftColor.toArgb() == color.toArgb()
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) PhotoTeal else Color(0xFF55555C),
                                        shape = CircleShape,
                                    )
                                    .clickable { draftColor = color }
                            )
                        }
                    }
                    Text("Ukuran: ${draftSizeSp.roundToInt()}pt", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Slider(
                        value = draftSizeSp,
                        valueRange = 16f..48f,
                        onValueChange = { draftSizeSp = it },
                        colors = SliderDefaults.colors(thumbColor = PhotoTeal, activeTrackColor = PhotoTeal),
                    )
                    Text("Posisi Vertikal", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Atas" to 0.22f, "Tengah" to 0.52f, "Bawah" to 0.82f).forEach { (label, frac) ->
                            val active = kotlin.math.abs(draftPosY - frac) < 0.05f
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (active) PhotoTeal else StudioElevated)
                                    .clickable { draftPosY = frac }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(label, color = if (active) InkBlack else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draftText.isNotBlank(),
                    onClick = {
                        val clean = draftText.trim()
                        showTextDialog = false
                        val currentId = editingTextId
                        state = if (currentId == null) {
                            val item = PhotoTextOverlay(
                                id = "pt_${System.nanoTime()}",
                                text = clean,
                                colorArgb = draftColor.toArgb(),
                                sizeSp = draftSizeSp,
                                yFraction = draftPosY,
                            )
                            state.copy(texts = state.texts + item)
                        } else {
                            state.copy(
                                texts = state.texts.map {
                                    if (it.id == currentId) {
                                        it.copy(
                                            text = clean,
                                            colorArgb = draftColor.toArgb(),
                                            sizeSp = draftSizeSp,
                                            yFraction = draftPosY,
                                        )
                                    } else {
                                        it
                                    }
                                }
                            )
                        }
                    }
                ) { Text("Terapkan") }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Batal") }
            },
        )
    }

    Column(Modifier.fillMaxSize().background(PhotoBg)) {
        // Top Action Bar
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "←",
                    color = Color.White,
                    fontSize = 22.sp,
                    modifier = Modifier.clickable { onBack() }.padding(4.dp),
                )
                Text(
                    if (coverMode) "Pembuat Sampul" else "Editor Foto",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (imageFile != null) {
                    val performSave: () -> Unit = {
                        val file = imageFile
                        val saveState = state
                        saving = true
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                runCatching {
                                    val fullSrc = PhotoProcessor.decodeBitmap(file, maxDim = 2048)
                                    var rendered: Bitmap? = null
                                    try {
                                        val output = PhotoProcessor.render(fullSrc, saveState)
                                        rendered = output
                                        val savedPhoto = PhotoProcessor.saveToGallery(
                                            context,
                                            output,
                                            prefix = if (coverMode) "Concat_Sampul" else "Concat_Foto",
                                        )
                                        val coverCopy = if (coverMode) {
                                            val dir = File(context.filesDir, "media").apply { mkdirs() }
                                            PhotoProcessor.writeJpeg(output, File(dir, "cover_${System.currentTimeMillis()}.jpg"), 92)
                                        } else null
                                        (coverCopy?.let { Uri.fromFile(it) } ?: savedPhoto.uri) to savedPhoto.inPublicGallery
                                    } finally {
                                        if (rendered != null && rendered !== fullSrc) rendered.recycle()
                                        fullSrc.recycle()
                                    }
                                }
                            }
                            saving = false
                            saved.onSuccess { (resultUri, isPublic) ->
                                val msg = when {
                                    coverMode && hasProjectClips && isPublic -> "Sampul tersimpan di Galeri & diterapkan ke proyek"
                                    coverMode && isPublic -> "Sampul tersimpan di Galeri (Pictures/Concat)"
                                    isPublic -> "Foto tersimpan di Galeri (Pictures/Concat)"
                                    else -> "Foto tersimpan di folder aplikasi"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                onSaved(resultUri)
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "Gagal menyimpan foto.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    val requestAndSave = rememberPublicStorageAction(
                        context = context,
                        onDeniedFallback = performSave,
                        onGranted = performSave,
                    )

                    val isDefault = state.isDefault(defaultAspect)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioElevated)
                            .clickable(enabled = !saving && !isDefault) {
                                state = PhotoEditState(aspect = defaultAspect)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(
                            "Reset",
                            color = if (isDefault) StudioMuted else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(StudioElevated)
                            .clickable(enabled = !saving) { onPickPhoto() }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text("Ganti", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }

                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (saving) StudioElevated else PhotoTeal)
                            .clickable(enabled = !saving && renderedPreview != null) { requestAndSave() }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            if (saving) "Menyimpan..." else "Simpan",
                            color = if (saving) Color.White else InkBlack,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // Canvas Preview Area
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black)
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                imageFile == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CapCutIcons.PhotoEditor(size = 48.dp, color = Color.White)
                        Text(
                            if (coverMode) "Pilih foto atau tangkapan layar untuk membuat sampul"
                            else "Pilih foto dari galeri untuk mulai mengedit",
                            color = Color(0xFFD0D2D8),
                            fontSize = 14.sp,
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PhotoTeal)
                                .clickable { onPickPhoto() }
                                .padding(horizontal = 22.dp, vertical = 12.dp),
                        ) {
                            Text("Pilih Foto dari Galeri", color = InkBlack, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                loadError != null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(loadError ?: "Gagal membuka foto.", color = Color(0xFFFF7A7A), fontSize = 14.sp)
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(PhotoTeal)
                                .clickable { onPickPhoto() }
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                        ) {
                            Text("Pilih Foto Lain", color = InkBlack, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                renderedPreview != null -> {
                    val bmp = renderedPreview!!
                    Image(
                        bitmap = bmp,
                        contentDescription = "Pratinjau foto",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                else -> {
                    CircularProgressIndicator(Modifier.size(32.dp), color = PhotoTeal, strokeWidth = 3.dp)
                }
            }
        }

        // Contextual Tool Controls + Tool Bar (active whenever a valid photo is loaded)
        if (imageFile != null && loadError == null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(PhotoSurface)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTool) {
                    "Filter" -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (filter in PhotoFilter.entries) {
                                val selected = state.filter == filter
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) PhotoTeal else StudioElevated)
                                        .clickable { state = state.copy(filter = filter) }
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        filter.label,
                                        color = if (selected) InkBlack else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }

                    "Sesuaikan" -> {
                        PhotoSliderRow(
                            label = "Kecerahan",
                            valueText = "${state.brightness.roundToInt()}",
                            value = state.brightness,
                            range = -100f..100f,
                            onChange = { state = state.copy(brightness = it) },
                        )
                        PhotoSliderRow(
                            label = "Kontras",
                            valueText = "%.2fx".format(state.contrast),
                            value = state.contrast,
                            range = 0.5f..2.0f,
                            onChange = { state = state.copy(contrast = it) },
                        )
                        PhotoSliderRow(
                            label = "Saturasi",
                            valueText = "${(state.saturation * 100f).roundToInt()}%",
                            value = state.saturation,
                            range = 0f..2.0f,
                            onChange = { state = state.copy(saturation = it) },
                        )
                    }

                    "Pangkas" -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (ratio in PhotoAspect.entries) {
                                val selected = state.aspect == ratio
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) PhotoTeal else StudioElevated)
                                        .clickable { state = state.copy(aspect = ratio) }
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        ratio.label,
                                        color = if (selected) InkBlack else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }

                    "Putar" -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PhotoActionChip(
                                label = "Putar 90°",
                                active = ((state.rotationDeg % 360 + 360) % 360) != 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                state = state.copy(rotationDeg = (state.rotationDeg + 90) % 360)
                            }
                            PhotoActionChip(
                                label = "Cermin H",
                                active = state.flipH,
                                modifier = Modifier.weight(1f),
                            ) {
                                state = state.copy(flipH = !state.flipH)
                            }
                            PhotoActionChip(
                                label = "Cermin V",
                                active = state.flipV,
                                modifier = Modifier.weight(1f),
                            ) {
                                state = state.copy(flipV = !state.flipV)
                            }
                        }
                    }

                    "Teks" -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(PhotoTeal)
                                    .clickable {
                                        editingTextId = null
                                        draftText = ""
                                        draftColor = Color.White
                                        draftSizeSp = 26f
                                        draftPosY = 0.82f
                                        showTextDialog = true
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                            ) {
                                Text("+ Tambah Teks", color = InkBlack, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            for (item in state.texts) {
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(StudioElevated)
                                        .clickable {
                                            editingTextId = item.id
                                            draftText = item.text
                                            draftColor = Color(item.colorArgb)
                                            draftSizeSp = item.sizeSp
                                            draftPosY = item.yFraction
                                            showTextDialog = true
                                        }
                                        .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        item.text,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "✕",
                                        color = StudioMuted,
                                        fontSize = 13.sp,
                                        modifier = Modifier
                                            .clickable {
                                                state = state.copy(texts = state.texts.filterNot { it.id == item.id })
                                            }
                                            .padding(horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Tool Switcher Bar
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (tool in listOf("Filter", "Sesuaikan", "Pangkas", "Putar", "Teks")) {
                        val active = activeTool == tool
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color(0xFF28373A) else PhotoBg)
                                .border(
                                    width = if (active) 1.dp else 0.dp,
                                    color = if (active) PhotoTeal else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable { activeTool = tool }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                tool,
                                color = if (active) PhotoTeal else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(68.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            valueRange = range,
            onValueChange = onChange,
            colors = SliderDefaults.colors(
                thumbColor = PhotoTeal,
                activeTrackColor = PhotoTeal,
                inactiveTrackColor = StudioElevated,
            ),
            modifier = Modifier.weight(1f).height(24.dp),
        )
        Text(valueText, color = Color(0xFFD0D2D8), fontSize = 11.sp, modifier = Modifier.width(44.dp))
    }
}

@Composable
private fun PhotoActionChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) PhotoTeal else StudioElevated)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (active) InkBlack else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
