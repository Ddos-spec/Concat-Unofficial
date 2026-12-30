package org.standalones.concat.spike

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shown before a project with missing files is opened, so nothing is dropped without being asked. */
@Composable
internal fun RelinkDialog(
    projectId: String,
    onCopyIn: (Uri) -> File,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var wanted by remember { mutableStateOf<String?>(null) }
    val missing = remember(projectId, revision) { ProjectDraftStore.missing(context.filesDir, projectId) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val from = wanted
        wanted = null
        if (uri == null || from == null) return@rememberLauncherForActivityResult
        scope.launch {
            val copied = withContext(Dispatchers.IO) { runCatching { onCopyIn(uri) }.getOrNull() }
            if (copied == null) {
                Toast.makeText(context, "Berkas tidak dapat dibaca.", Toast.LENGTH_LONG).show()
            } else {
                ProjectDraftStore.relink(context.filesDir, projectId, from, copied.absolutePath)
                revision++
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (missing.isEmpty()) "Semua media tersambung" else "Media hilang (${missing.size})") },
        text = {
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (missing.isNotEmpty()) Text("Pilih berkas penggantinya. Yang tidak disambungkan akan dibuang saat proyek dibuka.", fontSize = 12.sp)
                missing.forEach { path ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            File(path).name.substringAfter('_'),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            wanted = path
                            picker.launch("*/*")
                        }) { Text("Cari file") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onOpen) { Text("Buka proyek") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
