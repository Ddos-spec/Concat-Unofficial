package org.standalones.concat.spike

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.Flicker
import uniffi.concat_mobile.Lamp
import uniffi.concat_mobile.MediaKind

/** Relight and flicker removal for the picked clip, both worked out on the phone. */
@Composable
internal fun LightPanel(
    clip: ClipView?,
    onEditClip: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var measuring by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 14.dp, vertical = 8.dp)) {
        EditorPanelHeader("Cahaya", onDone)
        if (clip == null) {
            Text("Pilih klip di timeline dulu.", color = StudioMuted, fontSize = 12.sp)
            return@Column
        }
        var lamp by remember(clip.id, clip.light) { mutableStateOf(Lamp.parse(clip.light)) }
        fun place(next: Lamp?) = onEditClip(clip.id, true) { it.copy(light = next?.format().orEmpty()) }

        Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioActionPill("Tanpa lampu", lamp == null) { place(null) }
                for ((label, x, y) in listOf(Triple("Lampu kiri", 0.2f, 0.35f), Triple("Lampu kanan", 0.8f, 0.35f), Triple("Lampu atas", 0.5f, 0.15f))) {
                    StudioActionPill(label, lamp?.x == x && lamp?.y == y) { place((lamp ?: Lamp()).copy(x = x, y = y)) }
                }
            }
            // Above the sliders: below them it sits outside the panel and nothing says to scroll.
            if (!MediaKind.isPhoto(clip.sourcePath)) {
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        measuring -> Text("Mengukur kedip…", color = StudioMuted, fontSize = 12.sp)
                        clip.deflicker.isNotEmpty() -> StudioActionPill("Kembalikan kedip", true) {
                            onEditClip(clip.id, true) { it.copy(deflicker = emptyList()) }
                        }
                        else -> StudioActionPill("Hilangkan kedip", false) {
                            measuring = true
                            scope.launch {
                                val result = withContext(Dispatchers.Default) {
                                    runCatching {
                                        val from = clip.sourceOffset
                                        Flicker.measure(File(clip.sourcePath), from, from + EditOps.sourceSpan(clip)) { !isActive }
                                    }
                                }
                                measuring = false
                                result.onSuccess { gains -> onEditClip(clip.id, true) { it.copy(deflicker = gains) } }
                                    .onFailure { Toast.makeText(context, it.message ?: "Kedip tidak bisa diukur.", Toast.LENGTH_LONG).show() }
                            }
                        }
                    }
                }
            }
            val on = lamp
            if (on != null) {
                @Composable
                fun knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Lamp) {
                    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1, modifier = Modifier.width(84.dp))
                        Slider(
                            value = value,
                            onValueChange = { lamp = change(it) },
                            onValueChangeFinished = { place(lamp) },
                            valueRange = range,
                            colors = SliderDefaults.colors(thumbColor = CapCutActionTeal, activeTrackColor = CapCutActionTeal),
                        )
                    }
                }
                knob("Posisi lampu X", on.x, 0f..1f) { on.copy(x = it) }
                knob("Posisi lampu Y", on.y, 0f..1f) { on.copy(y = it) }
                knob("Jangkauan", on.radius, 0.1f..2f) { on.copy(radius = it) }
                knob("Terang lampu", on.strength, 0f..1f) { on.copy(strength = it) }
                knob("Warna lampu", on.warmth, -1f..1f) { on.copy(warmth = it) }
            }
        }
    }
}
