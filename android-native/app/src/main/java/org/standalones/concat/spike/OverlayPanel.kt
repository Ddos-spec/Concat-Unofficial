package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Picture-in-picture: add a layer; it is then selected and moved on the preview or timeline. */
@Composable
internal fun OverlayPanel(onAdd: () -> Unit, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EditorPanelHeader("Overlay", onDone)
        Text(
            "+ Tambah overlay",
            color = InkBlack,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(CapCutActionTeal)
                .semantics { contentDescription = "Tambah overlay" }
                .clickable { onAdd() }
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
        Text(
            "Video atau foto diletakkan di posisi playhead. Seret atau cubit di pratinjau untuk mengatur; tekan lama bilahnya untuk menggeser waktu.",
            color = StudioMuted,
            fontSize = 11.sp,
        )
    }
}
