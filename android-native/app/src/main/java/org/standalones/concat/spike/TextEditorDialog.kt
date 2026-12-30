package org.standalones.concat.spike

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameSource
import uniffi.concat_mobile.KineticPreset
import uniffi.concat_mobile.LayerPainter
import uniffi.concat_mobile.PackArt
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.VideoInfo

private val textColors = listOf(
    "Putih" to 0xFFFFFFFF.toInt(), "Hitam" to 0xFF161823.toInt(), "Kuning" to 0xFFFFD600.toInt(),
    "Toska" to 0xFF00C2CB.toInt(), "Merah" to 0xFFFF4D4F.toInt(), "Merah muda" to 0xFFFF86AC.toInt(),
    "Hijau" to 0xFF4ADE80.toInt(), "Biru" to 0xFF3B82F6.toInt(), "Ungu" to 0xFFA78BFA.toInt(),
)

private fun animationLabel(preset: KineticPreset) = when (preset) {
    KineticPreset.POP -> "Muncul"
    KineticPreset.SPRING -> "Pegas"
    KineticPreset.TYPEWRITER -> "Mesin tik"
    KineticPreset.WAVE -> "Gelombang"
    KineticPreset.KARAOKE -> "Karaoke"
    KineticPreset.HIGHLIGHT -> "Stabilo"
    KineticPreset.NEON -> "Neon"
    KineticPreset.SLIDE -> "Geser"
    KineticPreset.BLUR -> "Buram"
    KineticPreset.GLITCH -> "Glitch"
    KineticPreset.ZOOM -> "Perbesar"
    KineticPreset.FADE -> "Pudar"
}

@Composable
private fun Swatches(name: String, selected: Int, onPick: (Int) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for ((label, argb) in textColors) {
            val on = selected and 0xFFFFFF == argb and 0xFFFFFF && selected != 0
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(if (on) 3.dp else 1.dp, if (on) CapCutActionTeal else StudioMuted, CircleShape)
                    .semantics { contentDescription = "$name $label" }
                    .clickable { onPick(argb) },
            )
        }
    }
}

@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, prefix: String, onPick: (T) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((value, label) in options) {
            FilterChip(
                selected = value == selected,
                onClick = { onPick(value) },
                label = { Text(label) },
                modifier = Modifier.semantics { contentDescription = "$prefix $label" },
            )
        }
    }
}

@Composable
private fun Setting(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onChange: (Float) -> Unit) {
    Column {
        Text("$label: $shown", color = Color(0xFFD0D2D8), fontSize = 12.sp)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            valueRange = range,
            onValueChange = onChange,
            modifier = Modifier.height(32.dp).semantics { contentDescription = label },
        )
    }
}

/** Every text property the renderer draws, with a live preview made by the export painter. */
@Composable
internal fun TextEditorDialog(
    initial: TextOverlayItem,
    isNew: Boolean,
    canvasAspect: Float,
    onDismiss: () -> Unit,
    onSave: (TextOverlayItem) -> Unit,
    onDelete: (() -> Unit)?,
    onSaveAll: ((TextOverlayItem) -> Unit)? = null,
) {
    var draft by remember(initial.id) { mutableStateOf(initial.copy()) }
    var faces by remember { mutableStateOf(PackArt.faces) }
    var fontError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver
                        .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Font"
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Berkas tidak bisa dibaca.")
                    PackArt.importFont(name, bytes)
                }
            }
            result.onSuccess {
                faces = PackArt.faces
                draft = draft.copy(font = it.key)
                fontError = null
            }.onFailure { fontError = it.message ?: "Font tidak bisa dipakai." }
        }
    }
    var clock by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(draft.animation) {
        if (draft.animation.isEmpty()) return@LaunchedEffect
        val origin = withFrameNanos { it }
        while (true) withFrameNanos { clock = (it - origin) / 1e9 }
    }
    val painter = remember {
        LayerPainter(object : FrameSource {
            override fun frame(path: String, sourceSec: Double, maxSide: Int): android.graphics.Bitmap? = null
        })
    }
    val longest = max(15f, initial.durationSec.toFloat())
    val percent = { value: Double -> "${(value * 100).roundToInt()}%" }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Tambahkan Teks" else "Edit Teks") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                    Canvas(
                        Modifier
                            .aspectRatio(canvasAspect.coerceIn(0.4f, 2.4f), matchHeightConstraintsFirst = true)
                            .background(Color(0xFF182533))
                            .clipToBounds()
                            .testTag("text-preview")
                            .semantics { contentDescription = "Pratinjau teks" },
                    ) {
                        val length = draft.durationSec.coerceAtLeast(0.3)
                        val local = if (draft.animation.isEmpty()) length / 2 else clock % min(length, 2.5)
                        val shown = draft.copy(startSec = 0.0, inSec = 0.0, outSec = 0.0, text = draft.text.ifBlank { "Teks" })
                        val project = EditProject(emptyList(), listOf(shown), emptyList(), VideoInfo(2u, 2u, 30.0))
                        drawIntoCanvas {
                            painter.draw(it.nativeCanvas, size.width.roundToInt(), size.height.roundToInt(), project, local, false)
                        }
                    }
                }
                Column(
                    Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = draft.text,
                        onValueChange = { draft = draft.copy(text = it) },
                        placeholder = { Text("Ketik teks...") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Isi teks" },
                    )
                    Text("Gaya", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Choices(TextTemplates.all.map { it to it.name }, TextTemplates.all.firstOrNull { it.styled(draft) == draft }, "Gaya") {
                        if (it != null) draft = it.styled(draft)
                    }
                    Text("Font", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    TextButton(onClick = { fontPicker.launch(arrayOf("*/*")) }) { Text("Impor font (.ttf/.otf)") }
                    fontError?.let { Text(it, color = Color(0xFFFF6B6B), fontSize = 12.sp) }
                    Choices(LayerPainter.fonts.map { it.key to it.label } + faces.map { it.key to it.label }, draft.font, "Font") { draft = draft.copy(font = it) }
                    Text("Warna", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Swatches("Warna", draft.colorArgb) { draft = draft.copy(colorArgb = it) }
                    Text("Garis tepi", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Swatches("Garis tepi", draft.strokeColor) {
                        draft = draft.copy(strokeColor = it, strokeWidth = draft.strokeWidth.takeIf { w -> w > 0f } ?: 0.5f)
                    }
                    Setting("Tebal garis", draft.strokeWidth, 0f..1f, percent(draft.strokeWidth.toDouble())) {
                        draft = draft.copy(strokeWidth = it)
                    }
                    Setting("Bayangan", draft.shadow, 0f..1f, percent(draft.shadow.toDouble())) { draft = draft.copy(shadow = it) }
                    Setting("Cahaya", draft.glow, 0f..1f, percent(draft.glow.toDouble())) { draft = draft.copy(glow = it) }
                    Swatches("Cahaya", draft.glowColor) {
                        draft = draft.copy(glowColor = it, glow = draft.glow.takeIf { g -> g > 0f } ?: 0.6f)
                    }
                    Setting("Lengkung", draft.curve, -1f..1f, percent(draft.curve.toDouble())) {
                        // Near the middle of the slider the line stays straight.
                        draft = draft.copy(curve = if (it > -0.05f && it < 0.05f) 0f else it)
                    }
                    Text("Latar", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Choices(listOf(false to "Tanpa latar"), draft.backgroundColor != 0, "Latar") { draft = draft.copy(backgroundColor = 0) }
                    Swatches("Latar", draft.backgroundColor) {
                        draft = draft.copy(backgroundColor = (it and 0xFFFFFF) or 0xCC000000.toInt())
                    }
                    Text("Lapisan", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Choices(listOf(false to "Di depan", true to "Di belakang orang"), draft.behind, "Lapisan") {
                        draft = draft.copy(behind = it)
                    }
                    Text("Animasi", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Choices(
                        listOf("" to "Tanpa") + KineticPreset.entries.map { it.name to animationLabel(it) },
                        draft.animation,
                        "Animasi",
                    ) { draft = draft.copy(animation = it) }
                    Text("Posisi", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                    Choices(listOf(0.14 to "Atas", 0.5 to "Tengah", 0.86 to "Bawah"), draft.y, "Posisi") {
                        draft = draft.copy(x = 0.5, y = it)
                    }
                    Setting("Posisi X", draft.x.toFloat(), 0f..1f, percent(draft.x)) { draft = draft.copy(x = it.toDouble()) }
                    Setting("Posisi Y", draft.y.toFloat(), 0f..1f, percent(draft.y)) { draft = draft.copy(y = it.toDouble()) }
                    Setting("Ukuran teks", draft.scale.toFloat(), 0.3f..6f, percent(draft.scale)) {
                        draft = draft.copy(scale = it.toDouble())
                    }
                    Setting("Rotasi", draft.rotation.toFloat(), -180f..180f, "${draft.rotation.roundToInt()}°") {
                        draft = draft.copy(rotation = it.toDouble())
                    }
                    Setting("Durasi tampil", draft.durationSec.toFloat(), 0.3f..longest, "%.1f dtk".format(draft.durationSec)) {
                        draft = draft.copy(durationSec = it.toDouble().coerceAtLeast(0.3))
                    }
                    if (onSaveAll != null) {
                        TextButton(enabled = draft.text.isNotBlank(), onClick = {
                            onSaveAll(draft.copy(text = draft.text.trim()))
                            onDismiss()
                        }) { Text("Terapkan gaya ke semua teks") }
                    }
                    if (onDelete != null) {
                        TextButton(onClick = onDelete, modifier = Modifier.padding(top = 4.dp)) {
                            Text("Hapus Teks Ini", color = Color(0xFFFF6B6B))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = draft.text.isNotBlank(), onClick = {
                onSave(draft.copy(text = draft.text.trim()))
                onDismiss()
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
