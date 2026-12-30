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
import uniffi.concat_mobile.Blend
import uniffi.concat_mobile.ClipView

/** How an overlay mixes with the picture under it. */
@Composable
internal fun BlendPanel(
    clip: ClipView?,
    onEdit: (String, Boolean, (ClipView) -> ClipView) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (clip == null || clip.lane == 0u) {
            Text("Pilih klip overlay untuk memakai mode campur.", color = StudioMuted, fontSize = 12.sp)
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Blend.modes.forEach { (key, label) ->
                    StudioActionPill(label, clip.blend.equals(key, ignoreCase = true)) {
                        onEdit(clip.id, true) { it.copy(blend = key) }
                    }
                }
            }
        }
        EditorPanelHeader("Mode campur", onDone)
    }
}
