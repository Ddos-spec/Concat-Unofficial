package org.standalones.concat.spike

import uniffi.concat_mobile.ClipMotion
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import uniffi.concat_mobile.ClipView

@Composable
internal fun ClipAnimationIcon(color: Color = Color.White) {
    Canvas(Modifier.size(22.dp)) {
        val x = size.width
        val y = size.height
        val stroke = 1.6.dp.toPx()
        drawRect(color, Offset(x * .34f, y * .23f), Size(x * .52f, y * .54f), style = Stroke(stroke))
        drawLine(color, Offset(x * .12f, y * .34f), Offset(x * .24f, y * .34f), stroke, StrokeCap.Round)
        drawLine(color, Offset(x * .06f, y * .50f), Offset(x * .24f, y * .50f), stroke, StrokeCap.Round)
        drawLine(color, Offset(x * .12f, y * .66f), Offset(x * .24f, y * .66f), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun ClipAnimationPanel(
    clip: ClipView?,
    onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    var undoRecorded by remember(clip?.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EditorPanelHeader("Animasi klip", onDone)
        if (clip == null) {
            Text("Pilih klip video di timeline.", color = StudioMuted)
            return
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Masuk", "Keluar", "Kombo").forEachIndexed { index, label ->
                FilterChip(selected = tab == index, onClick = { tab = index }, label = { Text(label) })
            }
        }
        val presets = when (tab) {
            0 -> ClipMotion.inPresets
            1 -> ClipMotion.outPresets
            else -> ClipMotion.comboPresets
        }
        val current = when (tab) {
            0 -> clip.animIn
            1 -> clip.animOut
            else -> clip.animCombo
        }
        // Choosing here replaces the single-slot animation older drafts stored.
        fun choose(key: String) = onEdit(clip.id, true) {
            when (tab) {
                0 -> it.copy(animIn = key, animation = "")
                1 -> it.copy(animOut = key, animation = "")
                else -> it.copy(animCombo = key, animation = "")
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = current.isEmpty(), onClick = { choose("") }, label = { Text("Tidak ada") })
            }
            items(presets, key = { it.key }) { preset ->
                FilterChip(selected = current == preset.key, onClick = { choose(preset.key) }, label = { Text(preset.label) })
            }
        }
        if (tab < 2 && current.isNotEmpty()) {
            val seconds = if (tab == 0) clip.animInSec else clip.animOutSec
            val longest = clip.duration.coerceIn(0.2, 3.0).toFloat()
            EditorSliderRow(
                label = "Durasi",
                valueText = "${"%.1f".format(seconds)}s",
                value = seconds.toFloat(),
                range = 0.1f..longest,
                onChange = { value ->
                    onEdit(clip.id, !undoRecorded) {
                        if (tab == 0) it.copy(animInSec = value.toDouble()) else it.copy(animOutSec = value.toDouble())
                    }
                    undoRecorded = true
                },
                onChangeFinished = { undoRecorded = false },
            )
        }
    }
}
