package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.Lanes

/** Row heights of the timeline, smallest first. */
internal val TRACK_HEIGHTS = listOf("Trek rendah" to 0.75f, "Trek normal" to 1f, "Trek tinggi" to 1.5f)

/** The track heads: lock, hide and silence each row of the timeline, and set how tall rows are. */
@Composable
internal fun TrackPanel(
    project: EditProject,
    heightIndex: Int,
    onHeight: (Int) -> Unit,
    onEdit: (recordUndo: Boolean, change: (EditProject) -> EditProject) -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 14.dp, vertical = 8.dp)) {
        EditorPanelHeader("Trek", onDone)
        // The titles say "Trek …" so they do not read as the toolbar's own "Teks" or "Audio".
        Column(Modifier.heightIn(max = 190.dp).verticalScroll(rememberScrollState())) {
            for ((row, name, actions) in Lanes.rows) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = Color.White, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(92.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (action in actions) {
                            val on = Lanes.has(project, row, action)
                            val short = name.substringAfter(' ')
                            StudioActionPill(
                                when (action) {
                                    Lanes.LOCK -> if (on) "Terkunci: $short" else "Kunci $short"
                                    Lanes.HIDE -> if (on) "Tersembunyi: $short" else "Sembunyikan $short"
                                    else -> if (on) "Bisu: $short" else "Bisukan $short"
                                },
                                on,
                            ) { onEdit(true) { Lanes.toggle(it, row, action) } }
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TRACK_HEIGHTS.forEachIndexed { index, (label, _) ->
                StudioActionPill(label, index == heightIndex) { onHeight(index) }
            }
        }
    }
}
