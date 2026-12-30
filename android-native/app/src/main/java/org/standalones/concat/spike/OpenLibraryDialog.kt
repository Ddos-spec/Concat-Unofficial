// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Search the open libraries and bring one file onto the timeline. */
@Composable
internal fun OpenLibraryDialog(folder: File, onDismiss: () -> Unit, onAdd: (File) -> Unit) {
    var query by remember { mutableStateOf("") }
    var sounds by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<OpenLibrary.Track>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("Gratis. Lisensi dinyatakan oleh pengunggahnya.") }
    val scope = rememberCoroutineScope()

    fun <T> work(job: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { job() } }
            busy = false
            outcome.onSuccess(done).onFailure { note = it.message ?: "Tidak bisa tersambung." }
        }
    }

    fun search() {
        val asked = query
        val wantSounds = sounds
        work({ if (wantSounds) OpenLibrary.searchSounds(asked) else OpenLibrary.searchMusic(asked) }) {
            results = it
            note = if (it.isEmpty()) "Tidak ada hasil. Coba kata bahasa Inggris." else "${it.size} hasil"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pustaka online") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Cari lagu atau suara") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = !sounds, onClick = { sounds = false; results = emptyList() }, label = { Text("Musik") })
                    FilterChip(selected = sounds, onClick = { sounds = true; results = emptyList() }, label = { Text("Efek suara") })
                    TextButton(enabled = !busy, onClick = { search() }) { Text("Cari") }
                }
                if (busy) CircularProgressIndicator() else Text(note, color = Color(0xFF9AA0AA), fontSize = 12.sp)
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(results) { track ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(track.title, maxLines = 1, fontSize = 13.sp)
                                Text(
                                    listOf(track.creator, track.license).filter { it.isNotBlank() }.joinToString(" - "),
                                    maxLines = 1,
                                    color = Color(0xFF9AA0AA),
                                    fontSize = 11.sp,
                                )
                            }
                            TextButton(enabled = !busy, onClick = {
                                note = "Mengunduh..."
                                work({ OpenLibrary.download(track, folder) }, onAdd)
                            }) { Text("Pakai") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}
