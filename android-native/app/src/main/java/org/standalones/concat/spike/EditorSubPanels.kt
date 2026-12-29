package org.standalones.concat.spike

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
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.ConcatCatalog
import uniffi.concat_mobile.EditOps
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
    val tiles = listOf("" to "Asli") + ColorGrade.filters.map { it.key to it.label }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (ColorGrade.hasFilter(active.filterName)) {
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
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((key, label) in tiles) {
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
                            Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                colorFilter = if (key.isEmpty()) null else ColorFilter.colorMatrix(ColorMatrix(ColorGrade.matrix(key, 1f))),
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
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
        EditorPanelHeader("Cermin & Putar", onDone)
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Tidak Ada", cur.isBlank(), modifier = Modifier.weight(1f)) { onSelectMask("") }
            StudioActionPill("Lingkaran", cur == "Lingkaran", modifier = Modifier.weight(1f)) { onSelectMask("Lingkaran") }
            StudioActionPill("Split Kiri", cur == "Kiri", modifier = Modifier.weight(1f)) { onSelectMask("Kiri") }
        }
        EditorPanelHeader("Topeng Klip", onDone)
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

@Composable
internal fun HonestEffectGridPanel(
    frames: List<ImageBitmap>,
    activeEffects: List<String>,
    onToggleEffect: (String) -> Unit,
    onDone: () -> Unit,
) {
    val fxItems = listOf(
        "Halo Blur",
        "Bloom Pulse",
        "Retro DV",
        "Neon Glow",
        "Hitam Putih",
        "Skin Smooth",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .height(270.dp)
            .background(StudioSurface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EditorPanelHeader("Efek Video GPU", onDone)
        Text("Gambar efek hanya ilustrasi", color = StudioMuted, fontSize = 10.sp)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in fxItems.chunked(3)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (fx in row) {
                        val on = activeEffects.contains(fx)
                        // Show every option on the same source frame so the treatment,
                        // rather than a different image, is what distinguishes it.
                        val bmp = frames.firstOrNull()
                        val matrix = remember(fx) {
                            ColorMatrix().apply {
                                when (fx) {
                                    "Hitam Putih" -> setToSaturation(0f)
                                    "Retro DV" -> setToSaturation(0.55f)
                                    "Neon Glow" -> setToSaturation(1.8f)
                                    "Skin Smooth" -> setToSaturation(0.8f)
                                }
                            }
                        }
                        Column(
                            Modifier.weight(1f).clickable { onToggleEffect(fx) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier
                                    .aspectRatio(1.25f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StudioElevated)
                                    .border(
                                        width = if (on) 2.dp else 1.dp,
                                        color = if (on) CapCutActionTeal else Color.Transparent,
                                        shape = RoundedCornerShape(10.dp),
                                    ),
                            ) {
                                if (bmp != null) {
                                    Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Crop,
                                        colorFilter = ColorFilter.colorMatrix(matrix), modifier = Modifier.fillMaxSize())
                                    val tint = when (fx) {
                                        "Halo Blur" -> Color(0x338FA8C4)
                                        "Bloom Pulse" -> Color(0x44FFF1CA)
                                        "Retro DV" -> Color(0x44A3683D)
                                        "Neon Glow" -> Color(0x449600CA)
                                        "Skin Smooth" -> Color(0x33FFC4A6)
                                        else -> Color(0x22000000)
                                    }
                                    Box(Modifier.fillMaxSize().background(tint))
                                }
                                if (on) {
                                    Text(
                                        "Aktif",
                                        color = InkBlack,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(CapCutActionTeal)
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            Text(fx, color = if (on) Color.White else StudioMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HonestRetouchPanel(
    faceRetouchStrength: Float,
    onChangeFaceSmooth: (Float, Boolean) -> Unit,
    onDone: () -> Unit,
) {
    var undoRecorded by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "↺  Reset",
                color = Color(0xFFD0D2D8),
                fontSize = 12.sp,
                modifier = Modifier.clickable { onChangeFaceSmooth(0f, true) }.padding(4.dp),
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
        Text("Ketuk SFX untuk memasang di playhead", color = Color(0xFFD0D2D8), fontSize = 12.sp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (name in ConcatCatalog.sfx) {
                StudioActionPill(name, false) { onAddSfx(name) }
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
    onDone: () -> Unit,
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
            Text("✓", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { onDone() }.padding(4.dp))
        }
    }
}

@Composable
internal fun EditorTextDialog(
    initial: TextOverlayItem?,
    onDismiss: () -> Unit,
    onSave: (text: String, colorArgb: Int, durationSec: Double) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var draft by remember(initial?.id) { mutableStateOf(initial?.text.orEmpty()) }
    var color by remember(initial?.id) { mutableStateOf(Color(initial?.colorArgb ?: 0xFFFFFFFF.toInt())) }
    var durationSec by remember(initial?.id) { mutableStateOf((initial?.durationSec ?: 3.0).toFloat().coerceIn(0.5f, 15f)) }
    val swatches = listOf(Color.White, Color(0xFFFFD600), CapCutActionTeal, Color(0xFFFF4D4F), Color(0xFF161823))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Tambahkan Teks" else "Edit Teks") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Ketik teks...") },
                    maxLines = 3,
                )
                Text("Warna", color = Color(0xFFD0D2D8), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    swatches.forEach { sw ->
                        val selected = sw.toArgb() == color.toArgb()
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(sw)
                                .border(if (selected) 2.dp else 1.dp, if (selected) CapCutActionTeal else StudioMuted, CircleShape)
                                .clickable { color = sw },
                        )
                    }
                }
                Text("Durasi tampil: %.1fs".format(durationSec), color = Color(0xFFD0D2D8), fontSize = 12.sp)
                Slider(
                    value = durationSec,
                    valueRange = 0.5f..15f,
                    onValueChange = { durationSec = it },
                    colors = SliderDefaults.colors(thumbColor = CapCutActionTeal, activeTrackColor = CapCutActionTeal),
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Hapus Teks Ini", color = Color(0xFFFF6B6B))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = draft.isNotBlank(), onClick = {
                onSave(draft.trim(), color.toArgb(), durationSec.toDouble())
                onDismiss()
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

@Composable
private fun StudioActionPill(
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
