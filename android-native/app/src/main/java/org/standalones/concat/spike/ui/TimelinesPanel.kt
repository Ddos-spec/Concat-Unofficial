package org.standalones.concat.spike

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.Engine
import uniffi.concat_mobile.Timelines

/** The project's timelines: switch between them, add, copy, rename and delete. */
@Composable
internal fun TimelinesPanel(
    project: EditProject,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onSwitched: () -> Unit,
    onDone: () -> Unit,
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    val entries = remember(project) { Timelines.entries(project) }
    fun change(edit: (EditProject) -> EditProject) {
        onEdit(true, edit)
        onSwitched()
    }
    renaming?.let { name ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Nama linimasa") },
            text = { OutlinedTextField(value = name, onValueChange = { renaming = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    onEdit(true) { Timelines.rename(it, name) }
                    renaming = null
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Batal") } },
        )
    }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Linimasa", onDone)
        if (project.openRender.isNotEmpty()) {
            Text("Ketuk “Selesai majemuk” di atas pratinjau untuk kembali.", color = StudioMuted, fontSize = 11.sp)
            return@Column
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (entry in entries) {
                StudioActionPill("${entry.name} · ${"%.1f".format(entry.durationSec)} dtk", entry.open) {
                    if (!entry.open) change { Timelines.open(it, entry.id) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Linimasa baru", false) { change { Timelines.add(it) } }
            StudioActionPill("Duplikat linimasa", false) { change { Timelines.duplicate(it) } }
            StudioActionPill("Ganti nama", false) {
                renaming = Timelines.nameOf(project.timelineId, project.timelineName)
            }
            if (entries.size > 1) {
                StudioActionPill("Hapus linimasa", false) { change { Timelines.removeOpen(it) } }
            }
        }
    }
}

/**
 * Making and leaving compound clips: both render the contents to a video first, which takes a
 * while, so they run behind a dialog that can be cancelled.
 */
internal class CompoundJob(
    private val context: Context,
    private val scope: CoroutineScope,
    private val engine: Engine,
) {
    var progress by mutableStateOf<Float?>(null)
        private set
    private var job: Job? = null
    var onEdit: (Boolean, (EditProject) -> EditProject) -> Unit = { _, _ -> }
    var onApplied: () -> Unit = {}

    fun group(ids: Set<String>) = render(
        contents = { Timelines.contents(it, ids) },
        apply = { project, file -> Timelines.compound(project, ids, file) },
    )

    fun finish() = render(
        contents = { project ->
            require(project.openRender.isNotEmpty() && project.clips.isNotEmpty()) { "Klip majemuk tidak boleh kosong." }
            project.copy(timelines = emptyList(), openRender = "")
        },
        apply = { project, file -> Timelines.closeCompound(project, file) },
    )

    fun cancel() {
        job?.cancel()
    }

    private fun say(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    private fun render(
        contents: (EditProject) -> EditProject,
        apply: (EditProject, String) -> EditProject,
    ) {
        if (progress != null) return
        engine.pause()
        val before = runCatching { contents(engine.exportProject()) }
            .getOrElse { return say(it.message ?: "Klip majemuk tidak bisa dibuat.") }
        progress = 0f
        job = scope.launch {
            try {
                val file = engine.renderCompound(context, before) { progress = it }
                // Nothing should have changed behind the dialog; if it did, the render is stale.
                check(contents(engine.exportProject()) == before) { "Linimasa berubah. Coba lagi." }
                onEdit(true) { apply(it, file.absolutePath) }
                onApplied()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                say("Dibatalkan.")
                throw cancelled
            } catch (error: Throwable) {
                say(error.message ?: "Klip majemuk gagal dirender.")
            } finally {
                progress = null
            }
        }
    }
}

@Composable
internal fun rememberCompoundJob(
    engine: Engine,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onApplied: () -> Unit,
): CompoundJob {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val job = remember(engine) { CompoundJob(context, scope, engine) }
    job.onEdit = onEdit
    job.onApplied = onApplied
    job.progress?.let { done ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Merender klip majemuk") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { done.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text("${(done * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = job::cancel) { Text("Batal") } },
        )
    }
    return job
}
