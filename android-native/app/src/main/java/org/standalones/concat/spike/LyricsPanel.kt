package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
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
import java.io.File
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.Engine

/** How much of a song is heard at a time, and the most of it in one go. */
private const val PIECE = 30.0
private const val MOST = 600.0

/** Words of the music on the timeline, heard on the phone and lit one by one as they are sung. */
@Composable
internal fun LyricsPanel(audios: List<AudioItem>, engine: Engine, onChanged: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(audios.maxByOrNull { it.duration }?.id) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var karaoke by remember { mutableStateOf(true) }
    val music = audios.firstOrNull { it.id == chosen } ?: audios.firstOrNull()
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Lirik otomatis", onDone = onDone)
        if (music == null) {
            Text("Tambahkan musik ke timeline lebih dulu.", color = StudioMuted, fontSize = 12.sp)
            return@Column
        }
        Text(
            "Dikenali di ponsel. Lirik yang tertutup musik bisa keliru, jadi periksa dan betulkan hasilnya.",
            color = StudioMuted,
            fontSize = 12.sp,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            audios.forEachIndexed { index, item ->
                StudioActionPill("Musik ${index + 1} · %.0f dtk".format(item.duration), item.id == music.id) { chosen = item.id }
            }
            StudioActionPill("Sorot per kata", karaoke) { karaoke = !karaoke }
        }
        if (status.isNotBlank()) Text(status, color = StudioMuted, fontSize = 12.sp)
        Button(enabled = !busy, onClick = {
            val selected = music
            val lit = karaoke
            scope.launch {
                val profile = LocalWhisper.deviceProfile(context)
                if (profile.lowMemoryNow) {
                    status = "RAM sedang penuh. Tutup aplikasi lain lalu coba lagi."
                    return@launch
                }
                busy = true
                try {
                    status = "Menyiapkan model…"
                    val model = LocalWhisper.prepareModel(context)
                    val length = min(selected.duration * selected.playbackRate, MOST)
                    val words = ArrayList<LocalWhisper.Cue>()
                    var at = 0.0
                    while (length - at >= 0.5) {
                        status = "Mendengarkan %.0f dari %.0f dtk…".format(at, length)
                        val samples = withContext(Dispatchers.IO) {
                            CaptionAudio.decode(File(selected.sourcePath), selected.sourceOffset + at, min(PIECE, length - at))
                        }
                        words += LocalWhisper.transcribe(model, samples, profile, words = true)
                            .map { LocalWhisper.Cue(it.startSeconds + at, it.endSeconds + at, it.text) }
                        at += PIECE
                    }
                    val added = engine.addLyrics(selected, SpeechCuts.lines(words), lit)
                    onChanged()
                    status = "$added baris lirik ditambahkan ke timeline."
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    status = error.message ?: "Lirik gagal dibuat."
                } finally {
                    busy = false
                }
            }
        }) { Text("Buat lirik") }
    }
}
