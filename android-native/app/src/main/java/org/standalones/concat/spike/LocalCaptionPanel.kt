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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.Engine

@Composable
internal fun LocalCaptionPanel(clip: ClipView?, engine: Engine, onChanged: () -> Unit, onDone: () -> Unit) {
    key(clip?.id) {
        val context = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        val profile = remember(context) { LocalWhisper.deviceProfile(context) }
        var status by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var completed by remember { mutableStateOf(false) }
        var karaoke by remember { mutableStateOf(false) }
        // Sound times are picture times only for a clip that plays as it was recorded.
        val asRecorded = clip != null && !clip.reversed && !clip.frozen && clip.speedCurve.size < 2 && clip.playbackRate == 1.0
        val unsupported = when {
            clip == null -> "Pilih klip di timeline."
            !asRecorded ->
                "Untuk subtitle lokal, pakai klip tanpa reverse, freeze, atau perubahan kecepatan."
            clip.duration > 60.0 -> "Pilih atau bagi klip menjadi bagian maksimal 1 menit."
            else -> null
        }
        Column(
            Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorPanelHeader("Subtitle otomatis", onDone = onDone)
            Text("Model sekitar 31 MB diunduh sekali. Suara diproses di perangkat.", color = StudioMuted, fontSize = 12.sp)
            if (profile.lowEnd) {
                Text("Perangkat ini punya RAM atau CPU terbatas. Subtitle akan dibuat dengan mode hemat dan mungkin lebih lama.", color = StudioMuted, fontSize = 12.sp)
            }
            if (unsupported != null) Text(unsupported, color = StudioMuted, fontSize = 12.sp)
            if (status.isNotBlank()) Text(status, color = StudioMuted, fontSize = 12.sp)
            Button(enabled = clip != null && unsupported == null && !busy && !completed, onClick = {
                val selected = clip?.copy() ?: return@Button
                scope.launch {
                    val currentProfile = LocalWhisper.deviceProfile(context)
                    if (currentProfile.lowMemoryNow) {
                        status = "RAM sedang penuh. Tutup aplikasi lain lalu coba lagi."
                        return@launch
                    }
                    busy = true
                    try {
                        status = "Menyiapkan model subtitle…"
                        val model = LocalWhisper.prepareModel(context)
                        status = "Mengenali suara di perangkat…"
                        val samples = withContext(Dispatchers.IO) {
                            CaptionAudio.decode(File(selected.sourcePath), selected.sourceOffset, selected.duration)
                        }
                        val cues = LocalWhisper.transcribe(model, samples, currentProfile, words = karaoke)
                        if (karaoke) {
                            engine.addKaraokeCaptions(selected, SpeechCuts.lines(cues))
                        } else {
                            engine.addCaptionBatch(selected, cues.map { Triple(it.startSeconds, it.endSeconds, it.text) })
                        }
                        onChanged()
                        status = "Subtitle ditambahkan ke timeline."
                        completed = true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        status = error.message ?: "Subtitle gagal dibuat."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (profile.lowEnd) "Buat subtitle dengan mode hemat" else "Buat subtitle") }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioActionPill("Sorot per kata", karaoke) { karaoke = !karaoke }
                StudioActionPill("Hapus jeda", false) {
                    val selected = clip?.copy()
                    if (selected != null && asRecorded && !busy && !completed) {
                        scope.launch {
                            busy = true
                            try {
                                status = "Mencari jeda…"
                                val found = withContext(Dispatchers.IO) {
                                    check(selected.duration <= 600.0) { "Pilih klip maksimal 10 menit." }
                                    val samples = CaptionAudio.decodeLong(File(selected.sourcePath), selected.sourceOffset, selected.duration)
                                    SpeechCuts.pauses(samples, LocalWhisper.SAMPLE_RATE)
                                }
                                val removed = engine.cutClipRanges(selected, found)
                                onChanged()
                                status = if (removed > 0.0) "Jeda dipotong: ${"%.1f".format(removed)} dtk." else "Tidak ada jeda yang perlu dipotong."
                                completed = removed > 0.0
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = error.message ?: "Jeda gagal dipotong."
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
                StudioActionPill("Hapus kata pengisi", false) {
                    val selected = clip?.copy()
                    if (selected != null && unsupported == null && !busy && !completed) {
                        scope.launch {
                            val currentProfile = LocalWhisper.deviceProfile(context)
                            if (currentProfile.lowMemoryNow) {
                                status = "RAM sedang penuh. Tutup aplikasi lain lalu coba lagi."
                                return@launch
                            }
                            busy = true
                            try {
                                status = "Mencari kata pengisi…"
                                val model = LocalWhisper.prepareModel(context)
                                val samples = withContext(Dispatchers.IO) {
                                    CaptionAudio.decode(File(selected.sourcePath), selected.sourceOffset, selected.duration)
                                }
                                val cues = LocalWhisper.transcribe(model, samples, currentProfile, words = true)
                                val removed = engine.cutClipRanges(selected, SpeechCuts.fillers(cues))
                                onChanged()
                                status = if (removed > 0.0) {
                                    "Kata pengisi dipotong: ${"%.1f".format(removed)} dtk."
                                } else {
                                    "Tidak ada kata pengisi yang terdengar."
                                }
                                completed = removed > 0.0
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = error.message ?: "Kata pengisi gagal dipotong."
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            }
            Text("Potong jeda dan kata pengisi sebelum membuat subtitle.", color = StudioMuted, fontSize = 11.sp)
        }
    }
}
