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
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.Shorts
import uniffi.concat_mobile.Spoken
import uniffi.concat_mobile.Timelines

/** The most of a recording that is searched, and how much of it is held in memory at once. */
private const val SEARCHED = 3600.0
private const val WINDOW = 600.0

/** Why [clip] cannot be cut into short clips, or null when it can. */
private fun unfit(project: EditProject, clip: ClipView, count: Int): String? = when {
    project.openRender.isNotEmpty() -> "Selesaikan dulu klip majemuk yang sedang dibuka."
    MediaKind.isPhoto(clip.sourcePath) -> "Pilih klip video, bukan foto."
    clip.reversed || clip.frozen || clip.speedCurve.size >= 2 -> "Matikan dulu balik, beku, atau kurva kecepatan klip ini."
    Timelines.entries(project).size + count > Timelines.MAX -> "Sudah terlalu banyak linimasa. Hapus beberapa di menu Linimasa."
    else -> null
}

/**
 * Cuts a long clip into short ones, each on a timeline of its own, chosen by what the phone hears:
 * whole sentences, how densely they are spoken and how loud.
 */
@Composable
internal fun ShortsPanel(
    clip: ClipView?,
    project: EditProject,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onMade: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf(30) }
    var count by remember { mutableStateOf(3) }
    var upright by remember { mutableStateOf(true) }
    var captions by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Klip pendek", onDone = onDone)
        if (clip == null) {
            Text("Pilih klip video lebih dulu.", color = StudioMuted, fontSize = 12.sp)
            return@Column
        }
        Text(
            "Dipilih di ponsel dari ucapan dan kerasnya suara. Periksa hasilnya di menu Linimasa.",
            color = StudioMuted,
            fontSize = 12.sp,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(15, 30, 60).forEach { seconds ->
                StudioActionPill("$seconds dtk", target == seconds) { target = seconds }
            }
            listOf(3, 5).forEach { many -> StudioActionPill("$many klip", count == many) { count = many } }
            StudioActionPill("Tegak 9:16", upright) { upright = !upright }
            StudioActionPill("Pakai subtitle", captions) { captions = !captions }
        }
        if (status.isNotBlank()) Text(status, color = StudioMuted, fontSize = 12.sp)
        Button(enabled = !busy, onClick = {
            val source = clip
            val seconds = target
            val wanted = count
            val tall = upright
            val words = captions
            // Length first: undoing a speed curve or a freeze does not make a short clip long enough.
            val refused = "Klip terlalu pendek untuk dipotong jadi klip $seconds detik."
                .takeIf { source.duration < seconds * 0.7 }
                ?: unfit(project, source, wanted)
            if (refused != null) {
                status = refused
                return@Button
            }
            scope.launch {
                busy = true
                try {
                    val rate = source.playbackRate.coerceAtLeast(0.01)
                    val span = min(source.duration * rate, SEARCHED)
                    var model: File? = null
                    val profile = LocalWhisper.deviceProfile(context)
                    if (LocalWhisper.available && !profile.lowMemoryNow) {
                        status = "Menyiapkan model…"
                        model = try {
                            LocalWhisper.prepareModel(context)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val cues = ArrayList<Spoken>()
                    val loud = ArrayList<Float>()
                    var at = 0.0
                    while (span - at >= 0.1) {
                        val length = min(WINDOW, span - at)
                        status = "Mendengarkan %.0f dari %.0f dtk…".format(at, span)
                        val samples = withContext(Dispatchers.IO) {
                            CaptionAudio.decodeLong(File(source.sourcePath), source.sourceOffset + at, length)
                        }
                        loud.addAll(Shorts.loudness(samples, LocalWhisper.SAMPLE_RATE).asList())
                        val heard = model?.let { CaptionAudio.heardIn(it, samples, profile, words = false) }.orEmpty()
                        cues.addAll(heard.map { Spoken(it.startSeconds + at, it.endSeconds + at, it.text) })
                        at += length
                    }
                    // Picked in seconds of the recording, then put on the clip's own clock.
                    val found = Shorts.pick(span, cues, loud.toFloatArray(), seconds * rate, wanted)
                    val said = cues.map { Spoken(it.from / rate, it.to / rate, it.text) }
                    val made = found.mapIndexed { index, part ->
                        "Pendek ${index + 1}" to
                            Shorts.cut(project, source, part.from / rate, part.to / rate, said, words, tall)
                    }
                    if (made.isEmpty()) {
                        status = "Tidak ada bagian yang bisa dipotong."
                        return@launch
                    }
                    onEdit(true) { Timelines.append(it, made) }
                    onMade()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    status = error.message ?: "Klip pendek gagal dibuat."
                } finally {
                    busy = false
                }
            }
        }) { Text("Buat klip pendek") }
    }
}
