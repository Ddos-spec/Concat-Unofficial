package org.standalones.concat.spike

import androidx.compose.foundation.background
import kotlin.math.hypot
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.MediaKind

private data class KeyChannel(
    val key: String,
    val label: String,
    val range: ClosedFloatingPointRange<Float>,
    val text: (Float) -> String,
)

private val percent: (Float) -> String = { "${(it * 100f).roundToInt()}%" }

private val keyChannels = listOf(
    KeyChannel("x", "Posisi X", -1f..1f, percent),
    KeyChannel("y", "Posisi Y", -1f..1f, percent),
    KeyChannel("scale", "Skala", 0.1f..4f, percent),
    KeyChannel("rotation", "Rotasi", -180f..180f, { "${it.roundToInt()}°" }),
    KeyChannel("opacity", "Opasitas", 0f..1f, percent),
    KeyChannel("volume", "Volume", 0f..2f, percent),
)

/**
 * Keyframes of the selected clip at the playhead. A value without keyframes changes for the whole
 * clip; once it has one, changing it elsewhere adds another and the clip moves between them.
 */
@Composable
internal fun KeyframePanel(
    clip: ClipView?,
    position: Double,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onSeek: (Double) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val local = if (clip == null) 0.0 else position - clip.start
        if (clip == null) {
            Text("Pilih klip untuk memberi keyframe.", color = StudioMuted, fontSize = 12.sp)
        } else if (local < -EditOps.KEY_TOLERANCE || local > clip.duration + EditOps.KEY_TOLERANCE) {
            Text("Geser playhead ke klip yang dipilih.", color = StudioMuted, fontSize = 12.sp)
        } else {
            val times = EditOps.keyframeTimes(clip)
            val here = EditOps.keyframeNear(clip, local)
            val handles = EditOps.easeHandles(clip.motionEase)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioActionPill(if (here == null) "Tambah keyframe" else "Hapus keyframe", here != null) {
                    onEdit(true) { EditOps.toggleKeyframe(it, clip.id, local) }
                }
                if (times.isNotEmpty()) {
                    StudioActionPill("Sebelumnya", false) {
                        times.lastOrNull { it < local - EditOps.KEY_TOLERANCE }?.let { onSeek(clip.start + it) }
                    }
                    StudioActionPill("Berikutnya", false) {
                        times.firstOrNull { it > local + EditOps.KEY_TOLERANCE }?.let { onSeek(clip.start + it) }
                    }
                    StudioActionPill("Hapus semua", false) {
                        onEdit(true) { EditOps.clearKeyframes(it, clip.id, local) }
                    }
                }
            }
            if (times.size >= 2) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((key, label) in EditOps.easings) {
                        StudioActionPill(label, clip.motionEase == key) {
                            onEdit(true) { EditOps.setMotionEase(it, clip.id, key) }
                        }
                    }
                    StudioActionPill("Grafik", handles != null) {
                        if (handles == null) {
                            onEdit(true) { EditOps.setMotionEase(it, clip.id, EditOps.curveEase(0.42f, 0f, 0.58f, 1f)) }
                        }
                    }
                }
                if (handles != null) {
                    EaseGraph(handles) { x1, y1, x2, y2 ->
                        onEdit(true) { EditOps.setMotionEase(it, clip.id, EditOps.curveEase(x1, y1, x2, y2)) }
                    }
                }
            }
            Text(
                if (times.isEmpty()) "Tambah keyframe, geser playhead, lalu ubah nilainya." else "${times.size} keyframe",
                color = StudioMuted,
                fontSize = 12.sp,
            )
            Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
                keyChannels.filterNot { it.key == "volume" && MediaKind.isPhoto(clip.sourcePath) }.forEach { channel ->
                    val value = EditOps.motionAt(clip, channel.key, local).toFloat()
                    var recorded by remember(clip.id, channel.key) { mutableStateOf(false) }
                    EditorSliderRow(
                        label = channel.label,
                        valueText = channel.text(value),
                        value = value.coerceIn(channel.range.start, channel.range.endInclusive),
                        range = channel.range,
                        onChange = { next ->
                            // One undo step per drag.
                            onEdit(!recorded) { EditOps.setMotionValue(it, clip.id, channel.key, local, next.toDouble()) }
                            recorded = true
                        },
                        onChangeFinished = { recorded = false },
                    )
                }
            }
        }
        EditorPanelHeader("Keyframe", onDone)
    }
}

/** The curve between two keyframes, shaped by dragging its two handles; taken when the finger lifts. */
@Composable
private fun EaseGraph(handles: FloatArray, onPick: (Float, Float, Float, Float) -> Unit) {
    val current = handles.joinToString()
    var held by remember(current) { mutableStateOf(handles.copyOf()) }
    Canvas(
        Modifier.fillMaxWidth().height(150.dp)
            .background(Color(0xFF1C1C22))
            .semantics { contentDescription = "Grafik gerak" }
            .pointerInput(current) {
                // Values run from -0.5 at the bottom to 1.5 at the top, so that a curve can overshoot.
                fun value(at: Offset) = Offset(at.x / size.width, 1.5f - 2f * at.y / size.height)
                var which = 0
                detectDragGestures(
                    onDragStart = { at ->
                        val v = value(at)
                        val first = hypot(v.x - held[0], (v.y - held[1]) / 2f)
                        val second = hypot(v.x - held[2], (v.y - held[3]) / 2f)
                        which = if (first <= second) 0 else 2
                    },
                    onDragEnd = { onPick(held[0], held[1], held[2], held[3]) },
                ) { change, _ ->
                    change.consume()
                    val v = value(change.position)
                    held = held.copyOf().also {
                        it[which] = v.x.coerceIn(0f, 1f)
                        it[which + 1] = v.y.coerceIn(-0.5f, 1.5f)
                    }
                }
            },
    ) {
        fun point(x: Float, y: Float) = Offset(x * size.width, (1.5f - y) / 2f * size.height)
        val from = point(0f, 0f)
        val to = point(1f, 1f)
        val one = point(held[0], held[1])
        val two = point(held[2], held[3])
        drawLine(Color(0xFF3A3A44), from, point(1f, 0f), 2f)
        drawLine(Color(0xFF3A3A44), point(0f, 1f), to, 2f)
        val path = Path().apply {
            moveTo(from.x, from.y)
            cubicTo(one.x, one.y, two.x, two.y, to.x, to.y)
        }
        drawPath(path, Color.White, style = Stroke(5f))
        drawLine(Color(0xFF00E5D0), from, one, 3f)
        drawLine(Color(0xFF00E5D0), to, two, 3f)
        drawCircle(Color(0xFF00E5D0), 16f, one)
        drawCircle(Color(0xFF00E5D0), 16f, two)
    }
}
