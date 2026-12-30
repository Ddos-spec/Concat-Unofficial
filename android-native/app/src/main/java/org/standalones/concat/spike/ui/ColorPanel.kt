package org.standalones.concat.spike

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.AutoEnhance
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.ColorGrade
import uniffi.concat_mobile.ColorTools
import uniffi.concat_mobile.PackArt

private val channelNames = listOf("Semua", "Merah", "Hijau", "Biru")
private val channelColors = listOf(Color.White, Color(0xFFFF5A5A), Color(0xFF4BD97C), Color(0xFF5A9BFF))
private val wheelNames = listOf("Bayangan", "Tengah", "Sorotan")
private val bandColors = listOf(
    0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF00ACC1, 0xFF1E88E5, 0xFF8E24AA, 0xFFEC407A,
).map { Color(it) }

/** Curves, colour wheels, HSL and matching the colour of another clip. */
@Composable
internal fun ColorPanel(
    clip: ClipView?,
    others: List<ClipView>,
    onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    var page by remember { mutableStateOf("Kurva") }
    val enhanceScope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (clip == null) {
            Text("Pilih klip di timeline untuk mengatur warna.", color = StudioMuted, fontSize = 12.sp)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("Kurva", "Roda warna", "HSL", "Samakan").forEach { name ->
                        StudioActionPill(name, page == name) { page = name }
                    }
                    StudioActionPill("Perjelas otomatis", false) {
                        enhanceScope.launch {
                            val pixels = withContext(Dispatchers.Default) { middlePixels(clip) } ?: return@launch
                            onEdit(clip.id, true) { AutoEnhance.apply(it, pixels) }
                        }
                    }
                }
                // The way back stays in view however far the tabs are slid.
                StudioActionPill("Reset warna", false) { onEdit(clip.id, true) { it.copy(curves = "", hsl = "") } }
            }
            when (page) {
                "Kurva" -> CurvePage(clip, onEdit)
                "Roda warna" -> WheelPage(clip, onEdit)
                "HSL" -> HslPage(clip, onEdit)
                else -> MatchPage(clip, others, onEdit)
            }
        }
        EditorPanelHeader("Kurva & HSL", onDone)
    }
}

@Composable
private fun CurvePage(clip: ClipView, onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit) {
    var channel by remember { mutableStateOf(0) }
    var held by remember { mutableStateOf(-1) }
    var recorded by remember { mutableStateOf(false) }
    val name = ColorTools.channels[channel]
    val points = ColorTools.curve(clip.curves, name)
    // The gesture loop outlives recompositions, so it reads the newest values through this.
    val move by rememberUpdatedState { index: Int, level: Float ->
        onEdit(clip.id, !recorded) { current ->
            val next = ColorTools.curve(current.curves, name)
            next[index] = level
            current.copy(curves = ColorTools.withCurve(current.curves, name, next))
        }
        recorded = true
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        channelNames.forEachIndexed { index, label -> StudioActionPill(label, channel == index) { channel = index } }
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .background(StudioElevated)
            .semantics { contentDescription = "Grafik kurva" }
            .pointerInput(clip.id, channel) {
                detectDragGestures(
                    onDragStart = { at ->
                        recorded = false
                        held = (at.x / size.width * (ColorTools.POINTS - 1)).roundToInt().coerceIn(0, ColorTools.POINTS - 1)
                    },
                    onDragEnd = { held = -1 },
                    onDragCancel = { held = -1 },
                ) { change, _ ->
                    change.consume()
                    if (held >= 0) move(held, (1f - change.position.y / size.height).coerceIn(0f, 1f))
                }
            },
    ) {
        for (i in 1 until 4) {
            drawLine(Color(0x22FFFFFF), Offset(size.width * i / 4f, 0f), Offset(size.width * i / 4f, size.height))
            drawLine(Color(0x22FFFFFF), Offset(0f, size.height * i / 4f), Offset(size.width, size.height * i / 4f))
        }
        val line = Path()
        for (step in 0..48) {
            val x = step / 48f
            val y = (1f - ColorTools.curveValue(points, x)) * size.height
            if (step == 0) line.moveTo(0f, y) else line.lineTo(x * size.width, y)
        }
        drawPath(line, channelColors[channel], style = Stroke(width = 2.dp.toPx()))
        points.forEachIndexed { index, level ->
            val at = Offset(size.width * index / (ColorTools.POINTS - 1), (1f - level) * size.height)
            drawCircle(channelColors[channel], if (held == index) 9.dp.toPx() else 6.dp.toPx(), at)
        }
    }
}

@Composable
private fun WheelPage(clip: ClipView, onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit) {
    var recorded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        ColorTools.wheels.forEachIndexed { index, name ->
            val (x, y) = ColorTools.wheel(clip.curves, name)
            val move by rememberUpdatedState { px: Float, py: Float ->
                onEdit(clip.id, !recorded) { it.copy(curves = ColorTools.withWheel(it.curves, name, px, py)) }
                recorded = true
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(
                    Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = "Roda ${wheelNames[index]}" }
                        .pointerInput(clip.id) {
                            detectTapGestures(onDoubleTap = {
                                recorded = false
                                move(0f, 0f)
                            })
                        }
                        .pointerInput(clip.id) {
                            detectDragGestures(onDragStart = { recorded = false }) { change, _ ->
                                change.consume()
                                move(change.position.x / size.width * 2f - 1f, change.position.y / size.height * 2f - 1f)
                            }
                        },
                ) {
                    drawCircle(
                        Brush.sweepGradient(
                            listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
                        ),
                    )
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF3A3A3A), Color(0x003A3A3A))))
                    val dot = Offset((x + 1f) / 2f * size.width, (y + 1f) / 2f * size.height)
                    drawCircle(Color.White, 7.dp.toPx(), dot)
                    drawCircle(Color.Black, 7.dp.toPx(), dot, style = Stroke(1.dp.toPx()))
                }
                Text(wheelNames[index], color = Color.White, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun HslPage(clip: ClipView, onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit) {
    var band by remember { mutableStateOf(0) }
    var recorded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ColorTools.bands.forEachIndexed { index, name ->
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(bandColors[index])
                    .border(if (band == index) 3.dp else 0.dp, if (band == index) Color.White else Color.Transparent, CircleShape)
                    .semantics { contentDescription = "Warna $name" }
                    .clickable { band = index },
            )
        }
    }
    val values = ColorTools.band(clip.hsl, band)
    listOf("Rona", "Saturasi", "Terang").forEachIndexed { slot, label ->
        EditorSliderRow(
            label = label,
            valueText = "${(values[slot] * 100).roundToInt()}",
            value = values[slot],
            range = -1f..1f,
            onChange = { next ->
                onEdit(clip.id, !recorded) { current ->
                    val now = ColorTools.band(current.hsl, band)
                    now[slot] = next
                    current.copy(hsl = ColorTools.withBand(current.hsl, band, now[0], now[1], now[2]))
                }
                recorded = true
            },
            onChangeFinished = { recorded = false },
        )
    }
}

@Composable
private fun MatchPage(
    clip: ClipView,
    others: List<ClipView>,
    onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    if (others.isEmpty()) {
        Text("Tambahkan klip lain sebagai acuan warna.", color = StudioMuted, fontSize = 12.sp)
        return
    }
    Text(if (busy) "Membaca gambar…" else "Samakan warna klip ini dengan:", color = StudioMuted, fontSize = 12.sp)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        others.forEachIndexed { index, reference ->
            StudioActionPill("Acuan ${index + 1}: ${reference.name.take(16)}", false) {
                if (!busy) {
                    scope.launch {
                        busy = true
                        val curves = withContext(Dispatchers.Default) {
                            val own = middlePixels(clip)
                            val target = middlePixels(reference)?.also { pixels -> gradePixels(pixels, reference) }
                            if (own == null || target == null) {
                                null
                            } else {
                                // This clip keeps its own sliders, so they are part of what is matched.
                                gradePixels(own, clip.copy(curves = "", hsl = ""))
                                ColorTools.matchCurves(own, target)
                            }
                        }
                        if (curves != null) onEdit(clip.id, true) { it.copy(curves = curves) }
                        busy = false
                    }
                }
            }
        }
    }
}

/** A small copy of the frame in the middle of [clip]. */
private fun middlePixels(clip: ClipView): IntArray? {
    val frame = FreezeFrame.picture(clip, clip.start + clip.duration / 2.0) ?: return null
    val small = Bitmap.createScaledBitmap(frame, 96, 96, true)
    val pixels = IntArray(96 * 96)
    small.getPixels(pixels, 0, 96, 0, 0, 96, 96)
    return pixels
}

/** The colour the clip is shown in: its look, curves and sliders. */
private fun gradePixels(pixels: IntArray, clip: ClipView) {
    val look = PackArt.table(clip.filterName)
    val tool = ColorTools.table(clip.curves, clip.hsl)
    val params = ColorGrade.params(clip)
    val rgb = FloatArray(3)
    for (i in pixels.indices) {
        val color = pixels[i]
        for (c in 0..2) rgb[c] = ((color shr (16 - 8 * c)) and 255) / 255f
        if (look != null) PackArt.apply(look, clip.filterIntensity, rgb)
        if (tool != null) PackArt.apply(tool, 1f, rgb)
        if (!params.isIdentity) ColorGrade.pixel(rgb, params, 0.5f, 0.5f)
        pixels[i] = (0xFF shl 24) or ((rgb[0] * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((rgb[1] * 255f).roundToInt().coerceIn(0, 255) shl 8) or (rgb[2] * 255f).roundToInt().coerceIn(0, 255)
    }
}
