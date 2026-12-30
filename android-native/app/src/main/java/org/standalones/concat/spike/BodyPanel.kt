package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.concat_mobile.BodyFx
import uniffi.concat_mobile.ClipView

/** Effects that follow the people in the picked clip, found on the phone. */
@Composable
internal fun BodyPanel(
    clip: ClipView?,
    onEditClip: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Efek tubuh", onDone)
        if (clip == null) {
            Text("Pilih klip di timeline dulu.", color = StudioMuted, fontSize = 12.sp)
            return@Column
        }
        Text(
            "Mengikuti orang di gambar. Paling rapi kalau orangnya jelas terlihat.",
            color = StudioMuted,
            fontSize = 12.sp,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioActionPill("Tanpa efek", clip.bodyFx.isEmpty()) {
                onEditClip(clip.id, true) { it.copy(bodyFx = "") }
            }
            BodyFx.styles.forEach { (key, label) ->
                // A body effect draws its own background, so it takes the place of removing it.
                StudioActionPill(label, clip.bodyFx == key) {
                    onEditClip(clip.id, true) { it.copy(bodyFx = key, cutout = "") }
                }
            }
        }
    }
}
