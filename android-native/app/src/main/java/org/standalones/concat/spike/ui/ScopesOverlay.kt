package org.standalones.concat.spike

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ColorScopes
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.OtherExport
import uniffi.concat_mobile.TimelineExporter

private class Shown(val histogram: ImageBitmap, val waveform: ImageBitmap, val vector: ImageBitmap)

private fun shown(reading: ColorScopes.Reading): Shown {
    fun image(pixels: IntArray, width: Int) =
        Bitmap.createBitmap(pixels, width, pixels.size / width, Bitmap.Config.ARGB_8888).asImageBitmap()
    return Shown(
        image(reading.histogram, ColorScopes.HISTOGRAM_WIDTH),
        image(reading.waveform, ColorScopes.WAVE_WIDTH),
        image(reading.vector, ColorScopes.VECTOR_SIZE),
    )
}

/**
 * Histogram, waveform and vectorscope of the finished frame under the playhead, painted by the
 * same renderer as an export, small. A way of looking: never saved, never exported.
 */
@Composable
internal fun ScopesOverlay(project: EditProject, position: Double, modifier: Modifier = Modifier) {
    var scopes by remember { mutableStateOf<Shown?>(null) }
    var failed by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(position)
    LaunchedEffect(project) {
        // Let a dragged slider settle before the sources are opened again.
        delay(300)
        withContext(Dispatchers.Default) {
            runCatching { TimelineExporter.Renderer(project, 180) }.onFailure { failed = true }.getOrNull()?.use { renderer ->
                failed = false
                snapshotFlow { now }.conflate().collect { time ->
                    runCatching {
                        val picture = renderer.frame(time.coerceAtLeast(0.0))
                        shown(ColorScopes.read(OtherExport.pixels(picture), picture.width))
                    }.onSuccess { scopes = it }.onFailure { failed = true }
                    delay(150)
                }
            }
        }
    }
    val box = modifier.fillMaxWidth().background(Color(0xCC000000)).padding(4.dp)
    val ready = scopes
    if (ready == null) {
        Text(
            if (failed) "Skop tidak bisa dibaca dari klip ini." else "Membaca skop warna...",
            color = Color.White,
            fontSize = 10.sp,
            modifier = box,
        )
        return
    }
    Row(box, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val each = Modifier.weight(1f).aspectRatio(1.3f)
        Image(ready.histogram, "Histogram warna", each, contentScale = ContentScale.FillBounds)
        Image(ready.waveform, "Bentuk gelombang terang", each, contentScale = ContentScale.FillBounds)
        Image(ready.vector, "Vektorskop warna", each, contentScale = ContentScale.Fit)
    }
}
