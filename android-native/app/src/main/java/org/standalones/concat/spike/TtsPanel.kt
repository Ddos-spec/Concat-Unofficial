package org.standalones.concat.spike

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.Engine

/** Speak [text] into [out] with the phone's speech engine; false when the engine gives up. */
internal suspend fun synthesize(tts: TextToSpeech, text: String, out: File): Boolean =
    suspendCancellableCoroutine { waiting ->
        val id = out.name
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun finish(done: Boolean) {
                if (waiting.isActive) waiting.resume(done)
            }

            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) = finish(utteranceId == id && out.length() > 0)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish(false)
        })
        if (tts.synthesizeToFile(text, null, out, id) != TextToSpeech.SUCCESS && waiting.isActive) waiting.resume(false)
    }

/** Type words and get them as a voice clip at the playhead. */
@Composable
internal fun TtsPanel(engine: Engine, position: Double, onChanged: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf<Boolean?>(null) }
    val tts = remember { arrayOfNulls<TextToSpeech>(1) }
    DisposableEffect(Unit) {
        tts[0] = TextToSpeech(context) { result -> ready = result == TextToSpeech.SUCCESS }
        onDispose {
            tts[0]?.shutdown()
            tts[0] = null
        }
    }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Teks ke suara", onDone = onDone)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(2000) },
            placeholder = { Text("Tulis kalimat yang akan diucapkan", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 3,
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
        )
        StudioActionPill(if (busy) "Membuat suara…" else "Buat suara", false) {
            val speaker = tts[0]
            when {
                busy -> Unit
                text.isBlank() -> status = "Tulis kalimatnya dulu."
                speaker == null || ready != true -> status = "Mesin suara ponsel belum siap."
                else -> scope.launch {
                    busy = true
                    status = try {
                        val indonesian = speaker.setLanguage(Locale("id", "ID")) >= TextToSpeech.LANG_AVAILABLE
                        if (!indonesian) speaker.setLanguage(Locale.getDefault())
                        val folder = File(context.filesDir, "tts")
                        check(folder.isDirectory || folder.mkdirs()) { "Folder suara tidak bisa dibuat." }
                        val out = File(folder, "suara-${System.currentTimeMillis()}.wav")
                        check(synthesize(speaker, text.trim(), out)) { "Suara gagal dibuat." }
                        withContext(Dispatchers.IO) { engine.addAudioFile(out.absolutePath, position) }
                        onChanged()
                        if (indonesian) "Suara ditambahkan di posisi ini." else "Ditambahkan, tetapi suara Indonesia belum terpasang."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: IllegalStateException) {
                        error.message ?: "Suara gagal dibuat."
                    } catch (error: IllegalArgumentException) {
                        error.message ?: "Suara gagal dibuat."
                    } finally {
                        busy = false
                    }
                }
            }
            Unit
        }
        if (status.isNotBlank()) Text(status, color = StudioMuted, fontSize = 12.sp)
    }
}
