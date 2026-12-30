package org.standalones.concat.spike

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.Engine

private const val MAX_SRT_BYTES = 2 * 1024 * 1024

/** Bring subtitles in from an SRT file, or write the project's titles and captions out as one. */
@Composable
internal fun SubtitleFilePanel(engine: Engine, onChanged: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val lines = withContext(Dispatchers.IO) {
                    val bytes = ByteArrayOutputStream()
                    checkNotNull(context.contentResolver.openInputStream(uri)) { "Berkas tidak bisa dibuka." }.use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes.write(buffer, 0, count)
                            check(bytes.size() <= MAX_SRT_BYTES) { "Berkas subtitle terlalu besar." }
                        }
                    }
                    Srt.parse(bytes.toString("UTF-8"))
                }
                val added = engine.addSubtitles(lines)
                onChanged()
                "$added subtitle ditambahkan ke timeline."
            } catch (error: Exception) {
                error.message ?: "Subtitle gagal dibaca."
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val content = Srt.write(engine.texts())
                check(content.isNotEmpty()) { "Belum ada teks untuk diekspor." }
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Berkas tidak bisa ditulis." }
                        .use { it.write(content.toByteArray(Charsets.UTF_8)) }
                }
                "Subtitle disimpan."
            } catch (error: Exception) {
                error.message ?: "Subtitle gagal disimpan."
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Berkas subtitle", onDone = onDone)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Impor SRT", false) { importer.launch(arrayOf("*/*")) }
            StudioActionPill("Ekspor SRT", false) { exporter.launch("subtitle.srt") }
        }
        if (status.isNotBlank()) Text(status, color = StudioMuted, fontSize = 12.sp)
    }
}
