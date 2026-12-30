package org.standalones.concat.spike

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ChromaKey
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.MediaKind

/** The clip's own picture at [sourceSec], without any edits, at no more than [maxSide] pixels. */
private fun sourceFrame(path: String, sourceSec: Double, maxSide: Int): Bitmap? {
    if (MediaKind.isPhoto(path)) return FrameCache.loadPhoto(path, maxSide)
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        retriever.getFrameAtTime((sourceSec * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)?.let { frame ->
            val fit = maxSide.toFloat() / max(frame.width, frame.height)
            if (fit >= 1f) {
                frame
            } else {
                Bitmap.createScaledBitmap(frame, (frame.width * fit).roundToInt(), (frame.height * fit).roundToInt(), true)
            }
        }
    } catch (error: RuntimeException) {
        null
    } finally {
        retriever.release()
    }
}

/** The average colour of the few pixels around a tap, which evens out sensor noise. */
internal fun colourAround(picture: Bitmap, x: Int, y: Int): Int {
    var r = 0
    var g = 0
    var b = 0
    var count = 0
    for (row in (y - 2)..(y + 2)) {
        for (column in (x - 2)..(x + 2)) {
            if (column < 0 || row < 0 || column >= picture.width || row >= picture.height) continue
            val colour = picture.getPixel(column, row)
            r += colour shr 16 and 255
            g += colour shr 8 and 255
            b += colour and 255
            count++
        }
    }
    if (count == 0) return 0
    return (r / count shl 16) or (g / count shl 8) or (b / count)
}

/** Remove one colour from a clip: a preset screen colour, or one tapped on its picture. */
@Composable
internal fun ChromaPanel(
    clip: ClipView?,
    position: Double,
    onChange: (recordUndo: Boolean, chroma: String) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Kroma", onDone = onDone)
        if (clip == null) {
            Text("Pilih klip di timeline.", color = StudioMuted, fontSize = 12.sp)
            return@Column
        }
        // Half-second steps, so that playback does not decode a new frame on every tick.
        val local = (position - clip.start).coerceIn(0.0, clip.duration)
        val sourceSec = clip.sourceOffset + (local * clip.playbackRate * 2).roundToInt() / 2.0
        val frame by produceState<Bitmap?>(null, clip.sourcePath, sourceSec) {
            value = withContext(Dispatchers.IO) { sourceFrame(clip.sourcePath, sourceSec, 480) }
        }
        val key = ChromaKey.parse(clip.chroma)
        val tolerance = key?.tolerance ?: ChromaKey.DEFAULT_TOLERANCE
        frame?.let { picture ->
            Image(
                picture.asImageBitmap(),
                contentDescription = "Ketuk warna yang mau dibuang",
                modifier = Modifier
                    .height(110.dp)
                    .aspectRatio(picture.width.toFloat() / picture.height)
                    .pointerInput(picture, tolerance) {
                        detectTapGestures { at ->
                            val x = (at.x / size.width * picture.width).toInt().coerceIn(0, picture.width - 1)
                            val y = (at.y / size.height * picture.height).toInt().coerceIn(0, picture.height - 1)
                            onChange(true, ChromaKey(colourAround(picture, x, y), tolerance).encode())
                        }
                    },
            )
            Text("Ketuk gambar untuk memilih warna yang dibuang.", color = StudioMuted, fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Mati", clip.chroma.isEmpty()) { onChange(true, "") }
            StudioActionPill("Layar hijau", clip.chroma == "Hijau") { onChange(true, "Hijau") }
            StudioActionPill("Layar biru", clip.chroma == "Biru") { onChange(true, "Biru") }
        }
        if (key != null) {
            var value by remember(clip.id, clip.chroma) { mutableFloatStateOf(key.tolerance.toFloat()) }
            Text(
                "Warna %06X · toleransi %d".format(key.rgb, value.roundToInt()),
                color = Color.White,
                fontSize = 11.sp,
            )
            Slider(
                value = value,
                onValueChange = { value = it },
                // Applied on release: every step would rebuild the preview's effects.
                onValueChangeFinished = { onChange(true, key.copy(tolerance = value.roundToInt()).encode()) },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(thumbColor = CapCutActionTeal, activeTrackColor = CapCutActionTeal),
                modifier = Modifier.height(28.dp).semantics { contentDescription = "Toleransi kroma" },
            )
        }
    }
}
