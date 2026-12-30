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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.TimelineOps

/** Edits that act on every picked clip at once. Each is one step of undo. */
@Composable
internal fun MultiSelectBar(
    project: EditProject,
    picked: Set<String>,
    onPick: (Set<String>) -> Unit,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onDone: () -> Unit,
    onCompound: (Set<String>) -> Unit,
) {
    val chosen = project.clips.filter { it.id in picked }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Closing stays in view: the actions below scroll further than a phone is wide.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${chosen.size} klip dipilih. Ketuk klip di timeline.",
                color = StudioMuted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            StudioActionPill("Tutup pilihan", false, onClick = onDone)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Pilih semua", false) { onPick(project.clips.mapTo(HashSet()) { it.id }) }
            StudioActionPill("Gabungkan jadi majemuk", false) {
                if (chosen.isNotEmpty()) onCompound(chosen.mapTo(HashSet()) { it.id })
            }
            StudioActionPill("Hapus terpilih", false) {
                if (chosen.isNotEmpty()) {
                    onEdit(true) { TimelineOps.removeClips(it, picked) }
                    onDone()
                }
            }
            StudioActionPill("Duplikat terpilih", false) {
                if (chosen.isNotEmpty()) onEdit(true) { TimelineOps.duplicateClips(it, picked) }
            }
            val allOff = chosen.isNotEmpty() && chosen.all { it.off }
            StudioActionPill(if (allOff) "Aktifkan terpilih" else "Nonaktifkan terpilih", allOff) {
                if (chosen.isNotEmpty()) onEdit(true) { TimelineOps.updateClips(it, picked) { clip -> clip.copy(off = !allOff) } }
            }
            val allQuiet = chosen.isNotEmpty() && chosen.all { it.volume <= 0.001 }
            StudioActionPill(if (allQuiet) "Bunyikan terpilih" else "Bisukan terpilih", allQuiet) {
                if (chosen.isNotEmpty()) {
                    onEdit(true) {
                        TimelineOps.updateClips(it, picked) { clip ->
                            clip.copy(volume = if (allQuiet) 1.0 else 0.0, motionVolume = emptyList())
                        }
                    }
                }
            }
            StudioActionPill("Samakan warna terpilih", false) {
                if (chosen.size > 1) onEdit(true) { TimelineOps.copyGrade(it, chosen.first().id, picked) }
            }
        }
    }
}
