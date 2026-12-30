package org.standalones.concat.spike

import androidx.compose.foundation.background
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
