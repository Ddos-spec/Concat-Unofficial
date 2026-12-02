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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.floor
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.Engine
import uniffi.concat_mobile.TransitionBoundary

@Composable
internal fun ClipTransitionIcon(color: Color = Color.White) {
    Canvas(Modifier.size(22.dp)) {
        val x = size.width
        val y = size.height
        val stroke = 1.6.dp.toPx()
        drawRect(color, Offset(x * .08f, y * .20f), Size(x * .60f, y * .60f), style = Stroke(stroke))
        drawRect(color, Offset(x * .32f, y * .20f), Size(x * .60f, y * .60f), style = Stroke(stroke))
        drawLine(color, Offset(x * .33f, y * .77f), Offset(x * .67f, y * .23f), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun ClipTransitionPanel(
    engine: Engine,
    clips: List<ClipView>,
    position: Double,
    onChanged: () -> Unit,
    onDone: () -> Unit,
) {
    val boundaries = remember(clips) { EditOps.transitionBoundaries(clips) }
    var selected by remember { mutableStateOf(boundaries.minByOrNull { abs(it.atSec - position) }?.ids()) }
    val active = boundaries.firstOrNull { it.ids() == selected } ?: boundaries.firstOrNull()
    var revision by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val applied = remember(engine, active, revision) {
        active?.let { engine.crossfadeDuration(it.outgoing.id, it.incoming.id) }
    }

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EditorPanelHeader("Transisi", onDone)
        if (active == null) {
            Text("Tambahkan dua klip video berdampingan untuk membuat transisi.", color = StudioMuted)
            return
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(boundaries, key = { it.ids() }) { boundary ->
                FilterChip(
                    selected = active.ids() == boundary.ids(),
                    onClick = { selected = boundary.ids(); error = null },
                    label = { Text(formatTimecode(boundary.atSec)) },
                )
            }
        }
        Text(
            "${active.outgoing.name} → ${active.incoming.name}",
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("Larut silang • hasil visual terlihat setelah ekspor", color = StudioMuted, style = MaterialTheme.typography.bodySmall)
        val max = floor((active.maxDuration + .00001) * 10) / 10
        val durations = (listOf(0.3, 0.5, 1.0, 2.0).filter { it <= max }.ifEmpty { listOf(max) } + listOfNotNull(applied))
            .distinct().sorted()
        val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }
        fun apply(duration: Double?) {
            try {
                engine.setCrossfade(active.outgoing.id, active.incoming.id, duration)
                error = null
                revision++
                onChanged()
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "Transisi gagal diubah."
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = applied == null,
                    onClick = { apply(null) },
                    label = { Text("Tanpa transisi") },
                )
            }
            items(durations) { duration ->
                FilterChip(
                    selected = applied != null && abs(applied - duration) < .005,
                    onClick = { apply(duration) },
                    label = { Text("${format.format(duration)} dtk") },
                )
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun TransitionBoundary.ids(): String = "${outgoing.id}:${incoming.id}"
