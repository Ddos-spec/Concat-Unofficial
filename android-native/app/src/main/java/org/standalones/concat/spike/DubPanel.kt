package org.standalones.concat.spike

import android.content.Context
import android.speech.tts.TextToSpeech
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
import androidx.compose.runtime.DisposableEffect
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
import com.google.mlkit.nl.translate.TranslateLanguage
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import uniffi.concat_mobile.Bilingual
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.Engine

/**
 * The speech of one clip, said again in English by the phone's own voice: heard on the phone,
 * translated on the phone, and laid under the picture while the original is turned down.
 */
@Composable
internal fun DubPanel(clip: ClipView?, engine: Engine, onChanged: () -> Unit, onDone: () -> Unit) {
    key(clip?.id) {
        val context = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        var from by remember { mutableStateOf(TranslateLanguage.INDONESIAN) }
        var quiet by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val tts = remember { arrayOfNulls<TextToSpeech>(1) }
        var ready by remember { mutableStateOf<Boolean?>(null) }
        DisposableEffect(Unit) {
            tts[0] = TextToSpeech(context) { result -> ready = result == TextToSpeech.SUCCESS }
            onDispose {
                tts[0]?.shutdown()
                tts[0] = null
            }
        }
        // The speech is timed against the picture only for a clip that plays as it was recorded.
        val unsupported = when {
            clip == null -> "Pilih klip di timeline."
            clip.reversed || clip.frozen || clip.speedCurve.size >= 2 || clip.playbackRate != 1.0 ->
                "Pakai klip tanpa reverse, freeze, atau perubahan kecepatan."
            clip.duration > 600.0 -> "Pilih atau bagi klip menjadi bagian maksimal 10 menit."
            else -> null
        }
        Column(
            Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorPanelHeader("Alih suara ke Inggris", onDone = onDone)
            Text(
                "Memakai suara mesin ponsel, bukan suara pembicara. Gerak bibir tidak diubah.",
                color = StudioMuted, fontSize = 12.sp,
            )
            Text("Bahasa asli klip:", color = StudioMuted, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Bilingual.languages.filter { it.first != TranslateLanguage.ENGLISH }.forEach { (code, name) ->
                    StudioActionPill(name, from == code) { from = code }
                }
            }
            StudioActionPill("Suara asli tetap terdengar pelan", quiet) { quiet = !quiet }
            if (unsupported != null) Text(unsupported, color = StudioMuted, fontSize = 12.sp)
            if (status.isNotBlank()) Text(status, color = StudioMuted, fontSize = 12.sp)
            StudioActionPill(if (busy) "Mengalihkan…" else "Alihkan suara", false) {
                val speaker = tts[0]
                val selected = clip?.copy()
                when {
                    busy || selected == null || unsupported != null -> Unit
                    speaker == null || ready != true -> status = "Mesin suara ponsel belum siap."
                    else -> scope.launch {
                        busy = true
                        status = try {
                            val dub = dubbed(context, speaker, selected, from) { status = it }
                            engine.addDub(selected, dub.file.absolutePath, dub.seconds, if (quiet) 0.15 else 0.0)
                            onChanged()
                            if (dub.late == 0) {
                                "Alih suara ditambahkan."
                            } else {
                                "Ditambahkan. ${dub.late} kalimat terlambat karena terjemahannya lebih panjang."
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            error.message ?: "Alih suara gagal."
                        } finally {
                            busy = false
                        }
                    }
                }
                Unit
            }
        }
    }
}

private class Dub(val file: File, val seconds: Double, val late: Int)

private suspend fun dubbed(
    context: Context,
    speaker: TextToSpeech,
    clip: ClipView,
    from: String,
    status: (String) -> Unit,
): Dub {
    check(speaker.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE) {
        "Suara bahasa Inggris belum terpasang di ponsel ini."
    }
    val profile = LocalWhisper.deviceProfile(context)
    check(!profile.lowMemoryNow) { "RAM sedang penuh. Tutup aplikasi lain lalu coba lagi." }
    status("Menyiapkan model suara…")
    val model = LocalWhisper.prepareModel(context)
    status("Mengenali ucapan…")
    val cues = CaptionAudio.transcribeLong(
        model, File(clip.sourcePath), clip.sourceOffset, clip.duration, profile, words = false,
    ) { at -> status("Mengenali ucapan… %.0f dtk".format(at)) }
    val heard = Dubbing.sentences(cues).filter { it.start < clip.duration - 0.1 }
    check(heard.isNotEmpty()) { "Ucapan tidak terdeteksi pada klip ini." }
    status("Menerjemahkan di perangkat…")
    val english = withContext(Dispatchers.IO) {
        Bilingual.translate(
            heard.indices.associate { it.toString() to heard[it].text }, from, TranslateLanguage.ENGLISH,
        )
    }
    val folder = File(context.filesDir, "tts")
    check(folder.isDirectory || folder.mkdirs()) { "Folder suara tidak bisa dibuat." }
    val piece = File(folder, "potongan-${System.currentTimeMillis()}.wav")
    val lines = ArrayList<Pair<Double, Dubbing.Pcm>>()
    try {
        heard.forEachIndexed { i, sentence ->
            val words = english[i.toString()]?.trim().orEmpty()
            if (words.isEmpty()) return@forEachIndexed
            status("Membuat suara ${i + 1} dari ${heard.size}…")
            val slot = (heard.getOrNull(i + 1)?.start ?: clip.duration) - sentence.start
            var sound = spoken(speaker, words, piece, 1f)
            val rate = Dubbing.rate(sound.seconds, slot)
            if (rate > 1.05f) sound = spoken(speaker, words, piece, rate)
            lines.add(sentence.start to sound)
        }
    } finally {
        speaker.setSpeechRate(1f)
        piece.delete()
    }
    val track = Dubbing.track(lines)
    val out = File(folder, "alih-suara-${System.currentTimeMillis()}.wav")
    withContext(Dispatchers.IO) { Dubbing.writeWav(out, track.sound) }
    return Dub(out, track.sound.seconds, track.late)
}

private suspend fun spoken(speaker: TextToSpeech, words: String, into: File, rate: Float): Dubbing.Pcm {
    into.delete()
    speaker.setSpeechRate(rate)
    check(withTimeout(60_000L) { synthesize(speaker, words, into) }) { "Suara gagal dibuat." }
    return withContext(Dispatchers.IO) { Dubbing.readWav(into) }
}
