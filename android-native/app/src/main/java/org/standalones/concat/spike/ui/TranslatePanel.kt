package org.standalones.concat.spike

import android.widget.Toast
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.Bilingual
import uniffi.concat_mobile.EditProject

/** Adds a second language under every title and caption, translated on the phone. */
@Composable
internal fun TranslatePanel(
    project: EditProject,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var from by remember { mutableStateOf(Bilingual.languages[0].first) }
    var to by remember { mutableStateOf(Bilingual.languages[1].first) }
    var working by remember { mutableStateOf(false) }
    val sources = Bilingual.sources(project)

    @Composable
    fun languages(title: String, picked: String, pick: (String) -> Unit) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = StudioMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Bilingual.languages.forEach { (code, name) -> StudioActionPill(name, picked == code) { pick(code) } }
        }
    }

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        languages("Dari", from) { from = it }
        languages("Ke", to) { to = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill(if (working) "Menerjemahkan…" else "Terjemahkan ${sources.size} teks", false) {
                if (working || sources.isEmpty() || from == to) return@StudioActionPill
                working = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { Bilingual.translate(sources, from, to) } }
                    working = false
                    val translated = result.getOrNull()
                    if (translated == null) {
                        Toast.makeText(context, "Gagal menerjemahkan. Model bahasa butuh internet sekali.", Toast.LENGTH_LONG).show()
                    } else {
                        onEdit(true) { Bilingual.added(it, translated) }
                    }
                }
            }
            if (project.texts.any { it.original.isNotEmpty() }) {
                StudioActionPill("Hapus terjemahan", false) { onEdit(true) { Bilingual.removed(it) } }
            }
        }
        Text("Diterjemahkan di ponsel oleh Google Translate (ML Kit).", color = StudioMuted, fontSize = 11.sp)
        EditorPanelHeader("Terjemahan", onDone)
    }
}
