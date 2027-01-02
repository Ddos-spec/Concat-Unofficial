package org.standalones.concat.spike

import uniffi.concat_mobile.MaskShape
import android.graphics.Bitmap
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.asAndroidBitmap
import uniffi.concat_mobile.PackArt
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.ColorGrade
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.heightIn
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.ConcatCatalog
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EffectStrength
import uniffi.concat_mobile.FaceShape
import uniffi.concat_mobile.TextOverlayItem

@Composable
internal fun EditorPanelHeader(title: String, onDone: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(
            title,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
        Text(
            "✓",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.align(Alignment.CenterEnd).clickable { onDone() }.padding(4.dp),
        )
    }
}

@Composable
private fun EmptyClipFallback(title: String, message: String, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message, color = StudioMuted, fontSize = 12.sp)
        EditorPanelHeader(title, onDone)
    }
}

@Composable
internal fun EditorSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, color = Color(0xFFD0D2D8), fontSize = 12.sp, modifier = Modifier.width(86.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            valueRange = range,
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            colors = SliderDefaults.colors(
                thumbColor = CapCutActionTeal,
                activeTrackColor = CapCutActionTeal,
                inactiveTrackColor = StudioElevated,
            ),
            modifier = Modifier.weight(1f).height(24.dp),
        )
        Text(valueText, color = Color.White, fontSize = 11.sp, modifier = Modifier.width(46.dp))
    }
}

@Composable
internal fun ClipVolumePanel(
    clip: ClipView?,
    onChangeVolume: (Double, Boolean) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Volume", "Pilih klip di timeline untuk mengatur volume.", onDone)
    var undoRecorded by remember(active.id) { mutableStateOf(false) }
    val curVol = (active.volume.toFloat()).coerceIn(0f, 2f)
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EditorSliderRow(
            label = "Volume klip",
            valueText = "${(curVol * 100f).roundToInt()}%",
            value = curVol,
            range = 0f..2f,
            onChange = { v ->
                onChangeVolume(v.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Bisukan (0%)", curVol <= 0.01f) { onChangeVolume(0.0, true) }
            StudioActionPill("Normal (100%)", kotlin.math.abs(curVol - 1f) < 0.05f) { onChangeVolume(1.0, true) }
            StudioActionPill("Boost (150%)", kotlin.math.abs(curVol - 1.5f) < 0.05f) { onChangeVolume(1.5, true) }
        }
        EditorPanelHeader("Volume", onDone)
    }
}

@Composable
internal fun ClipFilterPanel(
    clip: ClipView?,
    onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Filter Video", "Pilih klip di timeline untuk menerapkan filter.", onDone)
    var undoRecorded by remember(active.id) { mutableStateOf(false) }
    // One frame of this very clip; every tile shows it through that filter's colour matrix.
    val sample by produceState<ImageBitmap?>(null, active.sourcePath, active.sourceOffset) {
        value = withContext(Dispatchers.IO) {
            val frames = FrameCache(1)
            try {
                frames.frame(active.sourcePath, active.sourceOffset, 128)?.asImageBitmap()
            } finally {
                frames.close()
            }
        }
    }
    // The built-in looks, then one shelf for each category of the asset pack's.
    val basics = "Dasar"
    val shelves = listOf(basics) + PackArt.looks.map { it.category }.distinct()
    var shelf by remember(active.id) { mutableStateOf(PackArt.look(active.filterName)?.category ?: basics) }
    val importContext = LocalContext.current
    val importScope = rememberCoroutineScope()
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = importContext.contentResolver
                        .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "LUT"
                    val text = importContext.contentResolver.openInputStream(uri)
                        ?.use { it.reader().readText() } ?: error("Berkas tidak bisa dibaca.")
                    PackArt.importLut(name, text)
                }
            }
            result.onSuccess { look ->
                shelf = PackArt.IMPORTED
                onEdit(active.id, true) { it.copy(filterName = look.key, filterIntensity = 1f) }
            }.onFailure {
                Toast.makeText(importContext, it.message ?: "LUT tidak bisa dibaca.", Toast.LENGTH_LONG).show()
            }
        }
    }
    val tiles = listOf("" to "Asli") + if (shelf == basics) {
        ColorGrade.filters.map { it.key to it.label }
    } else {
        PackArt.looks.filter { it.category == shelf }.map { it.key to it.label }
    }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (ColorGrade.hasFilter(active.filterName) || PackArt.look(active.filterName) != null) {
            EditorSliderRow(
                label = "Intensitas",
                valueText = "${(active.filterIntensity * 100f).roundToInt()}",
                value = active.filterIntensity,
                range = 0f..1f,
                onChange = { value ->
                    onEdit(active.id, !undoRecorded) { it.copy(filterIntensity = value) }
                    undoRecorded = true
                },
                onChangeFinished = { undoRecorded = false },
            )
        }
        StudioActionPill("Impor LUT .cube", false) { importer.launch(arrayOf("*/*")) }
        if (shelves.size > 1) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                for (name in shelves) {
                    Text(
                        name,
                        Modifier.clickable { shelf = name }.padding(vertical = 4.dp),
                        color = if (name == shelf) Color.White else StudioMuted,
                        fontWeight = if (name == shelf) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        LazyRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(tiles, key = { it.first }) { (key, label) ->
                val chosen = active.filterName == key
                Column(
                    Modifier.clickable { onEdit(active.id, true) { it.copy(filterName = key, filterIntensity = 1f) } },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(StudioElevated)
                            .border(if (chosen) 2.dp else 0.dp, if (chosen) CapCutActionTeal else Color.Transparent, RoundedCornerShape(6.dp)),
                    ) {
                        sample?.let { bitmap ->
                            // A pack look is a table, not a matrix: its tile is graded pixel by pixel.
                            val graded by produceState<ImageBitmap?>(null, key, bitmap) {
                                value = withContext(Dispatchers.Default) {
                                    PackArt.table(key)?.let { gradedTile(bitmap, it) }
                                }
                            }
                            val isPack = key.startsWith(PackArt.LOOK_PREFIX)
                            Image(
                                bitmap = graded ?: bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                colorFilter = if (key.isEmpty() || isPack) {
                                    null
                                } else {
                                    ColorFilter.colorMatrix(ColorMatrix(ColorGrade.matrix(key, 1f)))
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Text(label, color = if (chosen) Color.White else StudioMuted, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
        EditorPanelHeader("Filter Video", onDone)
    }
}

/** A small copy of [frame] graded by a pack look's [table], for its tile. */
private fun gradedTile(frame: ImageBitmap, table: ByteArray): ImageBitmap {
    val small = Bitmap.createScaledBitmap(frame.asAndroidBitmap(), 64, 64, true)
    val pixels = IntArray(64 * 64)
    small.getPixels(pixels, 0, 64, 0, 0, 64, 64)
    val rgb = FloatArray(3)
    for (i in pixels.indices) {
        val color = pixels[i]
        rgb[0] = ((color shr 16) and 0xFF) / 255f
        rgb[1] = ((color shr 8) and 0xFF) / 255f
        rgb[2] = (color and 0xFF) / 255f
        PackArt.apply(table, 1f, rgb)
        pixels[i] = (color and 0xFF000000.toInt()) or ((rgb[0] * 255f).roundToInt() shl 16) or
            ((rgb[1] * 255f).roundToInt() shl 8) or (rgb[2] * 255f).roundToInt()
    }
    return Bitmap.createBitmap(pixels, 64, 64, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private class AdjustControl(
    val label: String,
    val range: ClosedFloatingPointRange<Float>,
    val read: (ClipView) -> Float,
    val write: (ClipView, Float) -> ClipView,
    val shown: (Float) -> Int = { (it * 100f).roundToInt() },
)

private val adjustControls = listOf(
    AdjustControl("Kecerahan", -0.5f..0.5f, { it.brightness }, { c, v -> c.copy(brightness = v) }),
    AdjustControl("Kontras", -0.5f..0.5f, { it.contrast }, { c, v -> c.copy(contrast = v) }),
    AdjustControl("Saturasi", -100f..100f, { it.saturation }, { c, v -> c.copy(saturation = v) }, { it.roundToInt() }),
    AdjustControl("Eksposur", -1f..1f, { it.exposure }, { c, v -> c.copy(exposure = v) }),
    AdjustControl("Suhu", -1f..1f, { it.temperature }, { c, v -> c.copy(temperature = v) }),
    AdjustControl("Rona", -1f..1f, { it.tint }, { c, v -> c.copy(tint = v) }),
    AdjustControl("Sorotan", -1f..1f, { it.highlights }, { c, v -> c.copy(highlights = v) }),
    AdjustControl("Bayangan", -1f..1f, { it.shadows }, { c, v -> c.copy(shadows = v) }),
    AdjustControl("Pertajam", 0f..1f, { it.sharpen }, { c, v -> c.copy(sharpen = v) }),
    AdjustControl("Vinyet", 0f..1f, { it.vignette }, { c, v -> c.copy(vignette = v) }),
    AdjustControl("Pudar", 0f..1f, { it.fade }, { c, v -> c.copy(fade = v) }),
)

@Composable
internal fun ClipAdjustPanel(
    clip: ClipView?,
    onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Sesuaikan", "Pilih klip di timeline untuk mengatur pencahayaan & warna.", onDone)
    var undoRecorded by remember(active.id) { mutableStateOf(false) }
    val autoScope = rememberCoroutineScope()
    var reading by remember(active.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val presetContext = LocalContext.current
        var presets by remember { mutableStateOf(GradePreset.load(presetContext)) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Simpan preset", false) { presets = GradePreset.save(presetContext, active) }
            for (preset in presets) {
                val applied = GradePreset.of(preset.name, active) == preset
                StudioActionPill(preset.name, applied) { onEdit(active.id, true) { preset.applyTo(it) } }
                if (applied) {
                    StudioActionPill("Hapus ${preset.name}", false) { presets = GradePreset.remove(presetContext, preset.name) }
                }
            }
        }
        StudioActionPill(if (reading) "Membaca gambar…" else "Warna otomatis", false) {
            if (!reading) {
                autoScope.launch {
                    reading = true
                    val suggestion = withContext(Dispatchers.Default) {
                        // The middle of the clip stands for the whole of it.
                        FreezeFrame.picture(active, active.start + active.duration / 2.0)?.let { frame ->
                            val small = android.graphics.Bitmap.createScaledBitmap(frame, 96, 96, true)
                            val pixels = IntArray(96 * 96)
                            small.getPixels(pixels, 0, 96, 0, 0, 96, 96)
                            AutoColor.suggest(pixels)
                        }
                    }
                    if (suggestion != null) onEdit(active.id, true) { suggestion.applyTo(it) }
                    reading = false
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (control in adjustControls) {
                val value = control.read(active)
                EditorSliderRow(
                    label = control.label,
                    valueText = "${control.shown(value)}",
                    value = value,
                    range = control.range,
                    onChange = { next ->
                        onEdit(active.id, !undoRecorded) { control.write(it, next) }
                        undoRecorded = true
                    },
                    onChangeFinished = { undoRecorded = false },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "↺  Reset",
                color = Color(0xFFD0D2D8),
                fontSize = 12.sp,
                modifier = Modifier.clickable {
                    onEdit(active.id, true) { start -> adjustControls.fold(start) { c, control -> control.write(c, 0f) } }
                }.padding(4.dp),
            )
            Text("Sesuaikan", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("✓", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onDone() }.padding(4.dp))
        }
    }
}

@Composable
internal fun ClipTransformPanel(
    clip: ClipView?,
    onTransform: (String, Int) -> Unit,
    onPlace: (Map<String, Double>) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Cermin & Putar", "Pilih klip di timeline untuk memutar atau mencerminkan.", onDone)
    val curMirror = active.mirror
    val curRot = ((active.rotationDeg % 360) + 360) % 360
    fun toggleH(): String = when (curMirror) {
        "Horizontal" -> ""
        "Both" -> "Vertical"
        "Vertical" -> "Both"
        else -> "Horizontal"
    }
    fun toggleV(): String = when (curMirror) {
        "Vertical" -> ""
        "Both" -> "Horizontal"
        "Horizontal" -> "Both"
        else -> "Vertical"
    }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill(
                "Cermin H",
                curMirror == "Horizontal" || curMirror == "Both",
                modifier = Modifier.weight(1f),
            ) { onTransform(toggleH(), curRot) }
            StudioActionPill(
                "Cermin V",
                curMirror == "Vertical" || curMirror == "Both",
                modifier = Modifier.weight(1f),
            ) { onTransform(toggleV(), curRot) }
            StudioActionPill(
                "Putar 90° (${curRot}°)",
                curRot != 0,
                modifier = Modifier.weight(1f),
            ) { onTransform(curMirror, (curRot + 90) % 360) }
            StudioActionPill("Reset", false) { onTransform("", 0) }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 170.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NumberRow("Posisi X (%)", (active.posX * 100).roundToInt(), -100..100) { onPlace(mapOf("x" to it / 100.0)) }
            NumberRow("Posisi Y (%)", (active.posY * 100).roundToInt(), -100..100) { onPlace(mapOf("y" to it / 100.0)) }
            NumberRow("Skala (%)", (active.zoom * 100).roundToInt(), 10..400) { onPlace(mapOf("scale" to it / 100.0)) }
            NumberRow("Rotasi (°)", active.angle.roundToInt(), -360..360) { onPlace(mapOf("rotation" to it.toDouble())) }
            StudioActionPill("Kembalikan posisi", false) {
                onPlace(mapOf("x" to 0.0, "y" to 0.0, "scale" to 1.0, "rotation" to 0.0))
            }
        }
        EditorPanelHeader("Cermin & Putar", onDone)
    }
}

/** A number that can be typed, or stepped by one. A typed value is taken on the keyboard's done. */
@Composable
private fun NumberRow(label: String, value: Int, range: IntRange, onSet: (Int) -> Unit) {
    var typed by remember(value) { mutableStateOf(value.toString()) }
    fun set(next: Int) {
        val kept = next.coerceIn(range.first, range.last)
        typed = kept.toString()
        if (kept != value) onSet(kept)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
        Text("−", color = Color.White, fontSize = 18.sp, modifier = Modifier.clickable { set(value - 1) }.padding(horizontal = 8.dp))
        BasicTextField(
            value = typed,
            onValueChange = { typed = it.take(5) },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(CapCutActionTeal),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { set(typed.trim().toIntOrNull() ?: value) }),
            modifier = Modifier.width(64.dp).background(StudioElevated).padding(vertical = 5.dp)
                .semantics { contentDescription = label },
        )
        Text("+", color = Color.White, fontSize = 18.sp, modifier = Modifier.clickable { set(value + 1) }.padding(horizontal = 8.dp))
    }
}

@Composable
internal fun ClipTrimPanel(
    clip: ClipView?,
    onTrim: (Double, Double) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Pangkas Durasi Klip", "Pilih klip di timeline untuk memangkas durasi.", onDone)
    val spanEnd = active.sourceOffset + EditOps.sourceSpan(active)
    val maxSource = max(spanEnd, active.sourceDuration)
    val minimumSpan = 0.1

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Durasi klip: ${"%.2f".format(active.duration)} dtk  (Sumber: ${"%.2f".format(active.sourceOffset)}s – ${"%.2f".format(spanEnd)}s / ${"%.1f".format(maxSource)}s)",
            color = Color(0xFFD0D2D8),
            fontSize = 12.sp,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Awal (${"%.2f".format(active.sourceOffset)}s)", color = Color.White, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioActionPill("-0.25s", false) {
                    val nextIn = (active.sourceOffset - 0.25).coerceAtLeast(0.0)
                    if (nextIn < active.sourceOffset - 0.01 && spanEnd > nextIn + 0.1) onTrim(nextIn, spanEnd)
                }
                StudioActionPill("+0.25s", false) {
                    val nextIn = (active.sourceOffset + 0.25).coerceAtMost(spanEnd - minimumSpan)
                    if (nextIn > active.sourceOffset + 0.001) onTrim(nextIn, spanEnd)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Akhir (${"%.2f".format(spanEnd)}s)", color = Color.White, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioActionPill("-0.25s", false) {
                    val nextOut = (spanEnd - 0.25).coerceAtLeast(active.sourceOffset + minimumSpan)
                    if (nextOut < spanEnd - 0.001) onTrim(active.sourceOffset, nextOut)
                }
                StudioActionPill("+0.25s", false) {
                    val nextOut = (spanEnd + 0.25).coerceAtMost(maxSource)
                    if (nextOut > spanEnd + 0.01) onTrim(active.sourceOffset, nextOut)
                }
            }
        }
        EditorPanelHeader("Pangkas Durasi Klip", onDone)
    }
}

@Composable
internal fun ClipOpacityFadePanel(
    clip: ClipView?,
    onUpdate: (Double, Double, Double, Boolean) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Opasitas & Fade", "Pilih klip di timeline untuk mengatur opasitas.", onDone)
    var undoRecorded by remember(active.id) { mutableStateOf(false) }
    val maxFade = (active.duration * 0.5).toFloat().coerceIn(0.2f, 3.0f)
    val curOpacity = active.opacity.toFloat().coerceIn(0.1f, 1.0f)
    val curIn = active.fadeIn.toFloat().coerceIn(0f, maxFade)
    val curOut = active.fadeOut.toFloat().coerceIn(0f, maxFade)

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EditorSliderRow(
            label = "Opasitas",
            valueText = "${(curOpacity * 100f).roundToInt()}%",
            value = curOpacity,
            range = 0.1f..1.0f,
            onChange = { nextOp ->
                onUpdate(nextOp.toDouble(), curIn.toDouble(), curOut.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        EditorSliderRow(
            label = "Fade Masuk",
            valueText = "%.1fs".format(curIn),
            value = curIn,
            range = 0f..maxFade,
            onChange = { nextIn ->
                onUpdate(curOpacity.toDouble(), nextIn.toDouble(), curOut.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        EditorSliderRow(
            label = "Fade Keluar",
            valueText = "%.1fs".format(curOut),
            value = curOut,
            range = 0f..maxFade,
            onChange = { nextOut ->
                onUpdate(curOpacity.toDouble(), curIn.toDouble(), nextOut.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "↺  Reset",
                color = Color(0xFFD0D2D8),
                fontSize = 12.sp,
                modifier = Modifier.clickable { onUpdate(1.0, 0.0, 0.0, true) }.padding(4.dp),
            )
            Text("Opasitas & Fade", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("✓", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onDone() }.padding(4.dp))
        }
    }
}

@Composable
internal fun ClipMaskPanel(
    clip: ClipView?,
    onSelectMask: (String) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Topeng Klip", "Pilih klip di timeline untuk menerapkan topeng.", onDone)
    val cur = active.mask
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = MaskShape.parse(cur)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioActionPill("Tidak Ada", cur.isBlank()) { onSelectMask("") }
            StudioActionPill("Lingkaran", cur == "Lingkaran") { onSelectMask("Lingkaran") }
            StudioActionPill("Split Kiri", cur == "Kiri") { onSelectMask("Kiri") }
            for ((kind, label) in MaskShape.KINDS) {
                // Another shape keeps the place, size and softness already chosen.
                StudioActionPill(label, shape?.kind == kind) { onSelectMask((shape?.copy(kind = kind) ?: MaskShape(kind)).encode()) }
            }
        }
        if (shape != null) {
            Column(Modifier.fillMaxWidth().heightIn(max = 210.dp).verticalScroll(rememberScrollState())) {
                StudioActionPill("Balik topeng", shape.invert) { onSelectMask(shape.copy(invert = !shape.invert).encode()) }
                MaskSlider("Posisi X", shape.x, 0f..1f) { onSelectMask(shape.copy(x = it).encode()) }
                MaskSlider("Posisi Y", shape.y, 0f..1f) { onSelectMask(shape.copy(y = it).encode()) }
                if (shape.kind != "linear") MaskSlider("Ukuran", shape.size, 0.05f..2f) { onSelectMask(shape.copy(size = it).encode()) }
                MaskSlider("Putar", shape.turn, -180f..180f) { onSelectMask(shape.copy(turn = it).encode()) }
                MaskSlider("Lembut tepi", shape.feather, 0f..0.5f) { onSelectMask(shape.copy(feather = it).encode()) }
            }
        }
        EditorPanelHeader("Topeng Klip", onDone)
    }
}

/** Takes its value when the finger lifts, so that one drag is one step to undo. */
@Composable
private fun MaskSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onPick: (Float) -> Unit) {
    var held by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = StudioMuted, fontSize = 12.sp, modifier = Modifier.width(78.dp))
        Slider(
            value = held,
            valueRange = range,
            onValueChange = { held = it },
            onValueChangeFinished = { onPick(held) },
            colors = SliderDefaults.colors(thumbColor = CapCutActionTeal, activeTrackColor = CapCutActionTeal, inactiveTrackColor = StudioElevated),
            modifier = Modifier.weight(1f).height(30.dp),
        )
    }
}

@Composable
internal fun ClipSpeedNormalPanel(
    clip: ClipView?,
    onSetClipSpeed: (Double, Boolean, Boolean) -> Unit,
    onDone: () -> Unit,
) {
    val active = clip ?: return EmptyClipFallback("Kecepatan", "Pilih klip di timeline untuk mengatur kecepatan.", onDone)
    val curRate = active.playbackRate.toFloat().coerceIn(0.25f, 4.0f)
    val pitchPreserve = active.pitchPreserve
    val span = EditOps.sourceSpan(active)
    val projectedDur = if (curRate > 0f) span / curRate else span
    var undoRecorded by remember(active.id) { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Sumber: ${"%.1f".format(span)}s", color = StudioMuted, fontSize = 13.sp)
            Text("➔", color = Color(0xFFEAB308), fontSize = 12.sp)
            Text("${"%.1f".format(projectedDur)}s (${"%.2f".format(curRate)}x)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }

        Slider(
            value = curRate,
            valueRange = 0.25f..4.0f,
            onValueChange = { r ->
                val snapped = (r * 20f).roundToInt() / 20f
                onSetClipSpeed(snapped.toDouble(), pitchPreserve, !undoRecorded)
                undoRecorded = true
            },
            onValueChangeFinished = { undoRecorded = false },
            colors = SliderDefaults.colors(
                thumbColor = CapCutActionTeal,
                activeTrackColor = CapCutActionTeal,
                inactiveTrackColor = StudioElevated,
            ),
            modifier = Modifier.fillMaxWidth().height(26.dp),
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (mult in listOf(0.5f, 1.0f, 1.5f, 2.0f, 3.0f, 4.0f)) {
                val activeChip = kotlin.math.abs(curRate - mult) < 0.04f
                val label = if (mult == mult.toInt().toFloat()) "${mult.toInt()}x" else "${mult}x"
                Text(
                    label,
                    color = if (activeChip) CapCutActionTeal else StudioMuted,
                    fontSize = 12.sp,
                    fontWeight = if (activeChip) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.clickable {
                        onSetClipSpeed(mult.toDouble(), pitchPreserve, true)
                    }.padding(4.dp),
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.clickable { onSetClipSpeed(curRate.toDouble(), !pitchPreserve, true) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(if (pitchPreserve) CapCutActionTeal else Color.Transparent)
                        .border(1.5.dp, if (pitchPreserve) CapCutActionTeal else StudioMuted, CircleShape),
                )
                Text("Pertahankan nada audio", color = Color(0xFFD0D2D8), fontSize = 12.sp)
            }
            Text("Kecepatan", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("✓", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onDone() }.padding(4.dp))
        }
    }
}

/** Cuts between angles: each tap shows that camera from the playhead on. */
@Composable
internal fun CameraAnglePanel(
    cameras: List<UInt>,
    live: UInt,
    onPick: (UInt) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EditorPanelHeader("Sudut kamera", onDone)
        Text("Geser atau putar, lalu ketuk kamera yang tampil mulai titik itu.", color = StudioMuted, fontSize = 11.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Utama", live == 0u) { onPick(0u) }
            cameras.forEachIndexed { index, lane ->
                StudioActionPill("Kamera ${index + 2}", live == lane) { onPick(lane) }
            }
        }
        Text(
            "Tampil sekarang: " + if (live == 0u) "Utama" else "Kamera ${cameras.indexOf(live) + 2}",
            color = Color.White,
            fontSize = 12.sp,
        )
    }
}

@Composable
internal fun HonestRetouchPanel(
    faceRetouchStrength: Float,
    onChangeFaceSmooth: (Float, Boolean) -> Unit,
    retouch: String?,
    onRetouch: (EffectStrength.Param, Int) -> Unit,
    face: FaceShape,
    faceNote: String,
    onFace: (FaceShape?) -> Unit,
    onFindFace: () -> Unit,
    onDone: () -> Unit,
) {
    var undoRecorded by remember { mutableStateOf(false) }
    var shaping by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Kulit", !shaping) { shaping = false }
            StudioActionPill("Bentuk wajah", shaping) { shaping = true }
        }
        if (shaping) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 210.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioActionPill("Cari wajah", false) { onFindFace() }
                Text(
                    faceNote.ifBlank { "Atau atur letak mata dengan slider, lalu bentuk wajahnya." },
                    color = Color(0xFFD0D2D8),
                    fontSize = 11.sp,
                )
                for (knob in FaceShape.Knob.entries) {
                    var moved by remember(knob, face[knob]) { mutableFloatStateOf(face[knob].toFloat()) }
                    Text("${knob.label}: ${moved.roundToInt()}", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = moved,
                        valueRange = knob.min.toFloat()..knob.max.toFloat(),
                        onValueChange = { moved = it },
                        onValueChangeFinished = { onFace(face.with(knob, moved.roundToInt())) },
                        colors = SliderDefaults.colors(
                            thumbColor = CapCutActionTeal,
                            activeTrackColor = CapCutActionTeal,
                            inactiveTrackColor = StudioElevated,
                        ),
                        modifier = Modifier.height(24.dp).semantics { contentDescription = knob.label },
                    )
                }
            }
        } else {
        Text(
            "Haluskan Kulit: ${faceRetouchStrength.roundToInt()}%",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Slider(
            value = faceRetouchStrength.coerceIn(0f, 100f),
            valueRange = 0f..100f,
            onValueChange = { v ->
                onChangeFaceSmooth(v, !undoRecorded)
                undoRecorded = true
            },
            onValueChangeFinished = { undoRecorded = false },
            colors = SliderDefaults.colors(
                thumbColor = CapCutActionTeal,
                activeTrackColor = CapCutActionTeal,
                inactiveTrackColor = StudioElevated,
            ),
            modifier = Modifier.height(24.dp),
        )
        for (param in listOf(EffectStrength.Param.BRIGHT, EffectStrength.Param.TONE)) {
            val stored = EffectStrength.value(retouch.orEmpty(), param)
            var moved by remember(param, stored) { mutableFloatStateOf(stored.toFloat()) }
            Text("${param.label}: ${moved.roundToInt()}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Slider(
                value = moved,
                valueRange = param.min.toFloat()..param.max.toFloat(),
                onValueChange = { moved = it },
                onValueChangeFinished = { onRetouch(param, moved.roundToInt()) },
                colors = SliderDefaults.colors(
                    thumbColor = CapCutActionTeal,
                    activeTrackColor = CapCutActionTeal,
                    inactiveTrackColor = StudioElevated,
                ),
                modifier = Modifier.height(24.dp).semantics { contentDescription = param.label },
            )
        }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "↺  Reset",
                color = Color(0xFFD0D2D8),
                fontSize = 12.sp,
                modifier = Modifier.clickable {
                    if (shaping) {
                        onFace(null)
                    } else {
                        onChangeFaceSmooth(0f, true)
                        onRetouch(EffectStrength.Param.BRIGHT, 0)
                        onRetouch(EffectStrength.Param.TONE, 0)
                    }
                }.padding(4.dp),
            )
            Text("Retouch Halus", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("✓", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onDone() }.padding(4.dp))
        }
    }
}

@Composable
internal fun RecordAudioPanel(
    onPausePlayback: () -> Unit,
    onAttachRecording: (File) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val helper = remember(context) { AudioRecorderHelper(context) }
    var recording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableStateOf(0) }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && helper.isRecording()) {
                recording = false
                helper.cancel()
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose {
            owner?.lifecycle?.removeObserver(obs)
            if (helper.isRecording()) helper.cancel()
        }
    }

    LaunchedEffect(recording) {
        if (recording) {
            elapsedSec = 0
            while (recording) {
                delay(1000)
                elapsedSec++
            }
        }
    }

    fun startRecording() {
        onPausePlayback()
        val dir = File(context.filesDir, "media").apply { mkdirs() }
        val dest = File(dir, "rec_${System.currentTimeMillis()}.m4a")
        val ok = runCatching { helper.start(dest) }
        ok.onSuccess {
            recording = true
        }.onFailure { err ->
            Toast.makeText(context, "Gagal memulai mikrofon: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording()
        else Toast.makeText(context, "Izin mikrofon diperlukan untuk merekam suara.", Toast.LENGTH_LONG).show()
    }

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (recording) "Merekam: ${formatTimecode(elapsedSec.toDouble())}" else "Siap merekam sulih suara pada posisi playhead",
            color = if (recording) Color(0xFFFF6B6B) else Color(0xFFD0D2D8),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Box(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (recording) Color(0xFFD64545) else CapCutActionTeal)
                .clickable {
                    if (!recording) {
                        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (hasPerm) startRecording() else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        recording = false
                        val recorded = helper.stop()
                        if (recorded != null) {
                            onAttachRecording(recorded)
                            Toast.makeText(context, "Rekaman suara ditambahkan ke timeline", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Rekaman terlalu pendek.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .padding(horizontal = 24.dp, vertical = 11.dp),
        ) {
            Text(
                if (recording) "Berhenti & Pasang ke Timeline" else "Mulai Rekam Suara",
                color = if (recording) Color.White else InkBlack,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        EditorPanelHeader("Rekam Audio", onDone)
    }
}

@Composable
internal fun InlineSfxPanel(
    onAddSfx: (String) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        var group by remember { mutableStateOf("Dasar") }
        var query by remember { mutableStateOf("") }
        Text("Ketuk SFX untuk memasang di playhead", color = Color(0xFFD0D2D8), fontSize = 12.sp)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(40) },
            placeholder = { Text("Cari suara di aplikasi", fontSize = 12.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
        )
        if (query.isBlank()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ConcatCatalog.sfxGroups().keys.toList()) { name ->
                    StudioActionPill(if (name == "Music") "Musik" else name, group == name) { group = name }
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(ConcatCatalog.findSfx(group, query)) { name ->
                StudioActionPill(ConcatCatalog.sfxTitle(name), false) { onAddSfx(name) }
            }
        }
        EditorPanelHeader("Efek Suara (SFX)", onDone)
    }
}

@Composable
internal fun AudioTrackInspectorPanel(
    audio: AudioItem,
    onTune: (Double, Double, Double, Boolean) -> Unit,
    onDelete: () -> Unit,
    onSplit: () -> Unit,
    onDone: () -> Unit,
    markerCount: Int = 0,
    onFindBeats: () -> Unit = {},
    onClearMarkers: () -> Unit = {},
    onDuck: (Double?) -> Unit = {},
) {
    var undoRecorded by remember(audio.id) { mutableStateOf(false) }
    val maxAudioFade = (audio.duration * 0.5).toFloat().coerceIn(0.1f, 3.0f)
    val curVol = audio.volume.toFloat().coerceIn(0f, 2f)
    val curIn = audio.fadeIn.toFloat().coerceIn(0f, maxAudioFade)
    val curOut = audio.fadeOut.toFloat().coerceIn(0f, maxAudioFade)
    val title = File(audio.sourcePath).name.substringAfter("_", File(audio.sourcePath).name)

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Audio: $title (${"%.1f".format(audio.duration)}s)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Cari ketukan", false) { onFindBeats() }
            if (markerCount > 0) StudioActionPill("Hapus penanda ($markerCount)", false) { onClearMarkers() }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Duck ringan", false) { onDuck(0.5) }
            StudioActionPill("Duck kuat", false) { onDuck(0.2) }
            if (audio.volumeKeys.isNotEmpty()) StudioActionPill("Hapus duck", true) { onDuck(null) }
        }
        EditorSliderRow(
            label = "Volume",
            valueText = "${(curVol * 100f).roundToInt()}%",
            value = curVol,
            range = 0f..2f,
            onChange = { v ->
                onTune(v.toDouble(), curIn.toDouble(), curOut.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        EditorSliderRow(
            label = "Fade Masuk",
            valueText = "%.1fs".format(curIn),
            value = curIn,
            range = 0f..maxAudioFade,
            onChange = { fIn ->
                onTune(curVol.toDouble(), fIn.toDouble(), curOut.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        EditorSliderRow(
            label = "Fade Keluar",
            valueText = "%.1fs".format(curOut),
            value = curOut,
            range = 0f..maxAudioFade,
            onChange = { fOut ->
                onTune(curVol.toDouble(), curIn.toDouble(), fOut.toDouble(), !undoRecorded)
                undoRecorded = true
            },
            onChangeFinished = { undoRecorded = false },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Hapus Audio",
                color = Color(0xFFFF6B6B),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { onDelete() }.padding(4.dp),
            )
            Text(
                "Bagi di playhead",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { onSplit() }.padding(4.dp),
            )
            Text("✓", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onDone() }.padding(4.dp))
        }
    }
}

@Composable
internal fun StudioActionPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) CapCutActionTeal else StudioElevated)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (active) InkBlack else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
