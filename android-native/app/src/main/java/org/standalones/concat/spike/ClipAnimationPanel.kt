package org.standalones.concat.spike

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uniffi.concat_mobile.ClipAnimationPreset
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
    onSelect: (ClipAnimationPreset) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EditorPanelHeader("Animasi klip", onDone)
        if (clip == null) {
            Text("Pilih klip video di timeline.", color = StudioMuted)
            return
        }
        Text(
            clip.name,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("Animasi diterapkan pada awal atau akhir klip.", color = StudioMuted, style = MaterialTheme.typography.bodySmall)
        val selected = ClipAnimationPreset.fromKey(clip.animation)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ClipAnimationPreset.entries, key = { it.key }) { preset ->
                FilterChip(
                    selected = selected == preset,
                    onClick = { onSelect(preset) },
                    label = { Text(preset.label) },
                )
            }
        }
    }
}
