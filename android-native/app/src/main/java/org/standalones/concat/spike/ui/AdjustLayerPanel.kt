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
import java.util.Locale
import uniffi.concat_mobile.AdjustLayer
import uniffi.concat_mobile.ColorGrade
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.TimelineOps

private class LayerControl(
    val label: String,
    val range: ClosedFloatingPointRange<Float>,
    val read: (AdjustLayer) -> Float,
    val write: (AdjustLayer, Float) -> AdjustLayer,
)

private val layerControls = listOf(
    LayerControl("Kecerahan", -100f..100f, { it.brightness }, { l, v -> l.copy(brightness = v) }),
    LayerControl("Kontras", -100f..100f, { it.contrast }, { l, v -> l.copy(contrast = v) }),
    LayerControl("Saturasi", -100f..100f, { it.saturation }, { l, v -> l.copy(saturation = v) }),
    LayerControl("Eksposur", -1f..1f, { it.exposure }, { l, v -> l.copy(exposure = v) }),
    LayerControl("Suhu", -1f..1f, { it.temperature }, { l, v -> l.copy(temperature = v) }),
    LayerControl("Semburat", -1f..1f, { it.tint }, { l, v -> l.copy(tint = v) }),
    LayerControl("Sorotan", -1f..1f, { it.highlights }, { l, v -> l.copy(highlights = v) }),
    LayerControl("Bayangan", -1f..1f, { it.shadows }, { l, v -> l.copy(shadows = v) }),
    LayerControl("Vinyet", 0f..1f, { it.vignette }, { l, v -> l.copy(vignette = v) }),
    LayerControl("Pudar", 0f..1f, { it.fade }, { l, v -> l.copy(fade = v) }),
)

/** The grade of the adjustment layer picked on the timeline. */
@Composable
internal fun AdjustLayerPanel(
    item: TextOverlayItem?,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onDone: () -> Unit,
) {
    val layer = item?.let { AdjustLayer.decode(it.stylePreset) }
    var undoRecorded by remember(item?.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item == null || layer == null) {
            Text("Ketuk lapisan penyesuaian di timeline untuk mengaturnya.", color = StudioMuted, fontSize = 12.sp)
        } else {
            fun change(record: Boolean, next: (AdjustLayer) -> AdjustLayer) = onEdit(record) { project ->
                TimelineOps.updateText(project, item.id) { text ->
                    text.copy(stylePreset = next(AdjustLayer.decode(text.stylePreset) ?: AdjustLayer()).encode())
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioActionPill("Tanpa filter", layer.filter.isEmpty()) { change(true) { it.copy(filter = "") } }
                ColorGrade.filters.forEach { look ->
                    StudioActionPill(look.label, layer.filter == look.key) { change(true) { it.copy(filter = look.key) } }
                }
            }
            Column(
                Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (control in layerControls) {
                    val value = control.read(layer)
                    EditorSliderRow(
                        label = control.label,
                        valueText = if (control.range.endInclusive > 1f) "${value.toInt()}" else "%.2f".format(Locale.US, value),
                        value = value,
                        range = control.range,
                        onChange = { next ->
                            change(!undoRecorded) { control.write(it, next) }
                            undoRecorded = true
                        },
                        onChangeFinished = { undoRecorded = false },
                    )
                }
            }
            StudioActionPill("Hapus lapisan", false) {
                onEdit(true) { EditOps.deleteText(it, item.id) }
                onDone()
            }
        }
        EditorPanelHeader("Lapisan penyesuaian", onDone)
    }
}
