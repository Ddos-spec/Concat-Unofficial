package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.DenoiseClipSpec

@Composable
internal fun AudioDenoiseIcon(color: Color = Color.White) {
    Canvas(Modifier.size(23.dp)) {
        val amplitudes = listOf(0.14f, 0.31f, 0.23f, 0.13f, 0.04f)
        for ((index, amplitude) in amplitudes.withIndex()) {
            val x = size.width * (0.1f + index * 0.2f)
            val center = size.height / 2
            val amplitudePx = size.height * amplitude
            drawLine(color, Offset(x, center - amplitudePx), Offset(x, center + amplitudePx), size.width / 13, StrokeCap.Round)
        }
    }
}

@Composable
internal fun DenoisePanel(
    clip: ClipView?,
    onApply: (DenoiseClipSpec, File) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val profile = remember(context) { LocalWhisper.deviceProfile(context) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var processing by remember { mutableStateOf(false) }
    var status by remember(clip?.id) { mutableStateOf<String?>(null) }
    var mode by remember(clip?.id) {
        mutableStateOf(if (RnnoiseDenoiser.isAvailable) CleanMode.DENOISE else CleanMode.CLARIFY)
    }
    val limit = if (profile.lowEnd) DenoiseAudioFile.lowEndMaxSeconds else DenoiseAudioFile.maxSeconds
    val spec = clip?.let { DenoiseClipSpec.fromClip(it) }
    val reason = when {
        clip == null -> "Pilih klip yang berisi suara."
        mode.needsDenoiser && !RnnoiseDenoiser.isAvailable -> "Pengurang noise belum tersedia untuk arsitektur perangkat ini."
        clip.denoise -> "Audio bersih sudah dipasang pada klip ini."
        clip.extracted -> "Audio klip ini sudah berada di jalur audio terpisah."
        clip.reversed || clip.speedCurve.size >= 2 -> "Bersihkan audio sebelum memakai balik atau kurva kecepatan."
        clip.volume <= 0.001 -> "Aktifkan volume klip sebelum membersihkan audio."
        spec != null && spec.span > limit -> "Pangkas klip menjadi paling lama $limit detik audio sumber."
        else -> null
    }

    Column(
        modifier = Modifier.fillMaxWidth().background(StudioSurface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Bersihkan suara", color = Color.White, fontSize = 16.sp)
        Text(
            when (mode) {
                CleanMode.DENOISE -> "Kurangi noise latar pada dialog. Hasilnya dibuat sebagai audio mono yang bisa diedit."
                CleanMode.CLARIFY -> "Buang dengung, ratakan naik turun suara, dan samakan kenyaringannya."
                CleanMode.LEVEL -> "Samakan kenyaringan tanpa mengubah karakter suara."
                CleanMode.VOCALS -> "Pertahankan suara orang dan tekan musik latar. Paling cocok untuk ucapan, bukan nyanyian."
                CleanMode.CENTRE -> "Ambil suara di tengah campuran stereo, seperti vokal pada lagu. Instrumen di tengah bisa ikut."
                CleanMode.BACKING -> "Hapus suara di tengah campuran stereo. Instrumen yang juga di tengah ikut hilang."
            },
            color = Color.LightGray, fontSize = 13.sp,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CleanMode.values().forEach { choice ->
                StudioActionPill(choice.label, mode == choice) { if (!processing) mode = choice }
            }
        }
        if (profile.lowEnd) {
            Text(
                "Perangkat ini mungkin bekerja lebih lambat. Maksimal $limit detik audio sumber per klip.",
                color = Color(0xFFFFCC80), fontSize = 13.sp,
            )
        }
        if (reason != null) Text(reason, color = Color.LightGray, fontSize = 13.sp)
        status?.let { Text(it, color = Color.White, fontSize = 13.sp) }
        if (processing) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = CapCutActionTeal)
            TextButton(onClick = { job?.cancel() }) { Text("Batalkan pemrosesan") }
        } else {
            Button(
                enabled = reason == null && spec != null,
                colors = ButtonDefaults.buttonColors(containerColor = CapCutActionTeal, contentColor = Color.Black),
                onClick = {
                    if (spec != null) {
                        status = null
                        processing = true
                        job = scope.launch {
                            val output = File(File(context.filesDir, "denoised-audio"), "${UUID.randomUUID()}.wav")
                            var adopted = false
                            try {
                                check(!LocalWhisper.deviceProfile(context).lowMemoryNow) {
                                    "RAM sedang penuh. Tutup aplikasi lain sebelum membersihkan audio."
                                }
                                DenoiseAudioFile.render(spec, output, profile.lowEnd, mode)
                                onApply(spec, output)
                                adopted = true
                                status = "Audio bersih sudah dipasang."
                            } catch (cancelled: CancellationException) {
                                status = "Pemrosesan dibatalkan."
                                throw cancelled
                            } catch (error: Exception) {
                                status = error.message ?: "Audio gagal dibersihkan."
                            } finally {
                                if (!adopted) output.delete()
                                processing = false
                            }
                        }
                    }
                },
            ) { Text(if (mode == CleanMode.DENOISE) "Kurangi noise" else "Proses") }
            EditorPanelHeader("Audio dari klip", onDone)
        }
    }
}
