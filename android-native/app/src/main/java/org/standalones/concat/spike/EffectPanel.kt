package org.standalones.concat.spike

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import uniffi.concat_mobile.SoftwareEffects
import uniffi.concat_mobile.TimelineOps

internal val effectNames = listOf(
    "Halo Blur", "Bloom Pulse", "Retro DV", "Neon Glow", "Hitam Putih", "Skin Smooth",
    "Glitch", "Getar", "Zoom Denyut", "Kilat", "Piksel", "Aberasi",
    "Vinyet", "Bintik", "Sepia", "Negatif", "Cermin Ganda", "Kaleidoskop",
)

/** The project frame with one effect applied by the software renderer, at thumbnail size. */
internal fun effectThumbnail(source: Bitmap, name: String, percent: Int): Bitmap {
    val fit = min(1f, 200f / max(source.width, source.height))
    val width = (source.width * fit).roundToInt().coerceAtLeast(2)
    val height = (source.height * fit).roundToInt().coerceAtLeast(2)
    val scaled = Bitmap.createScaledBitmap(source, width, height, true).copy(Bitmap.Config.ARGB_8888, false)
    val pixels = IntArray(width * height)
    scaled.getPixels(pixels, 0, width, 0, 0, width, height)
    fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    if (name == "Hitam Putih") {
        val strength = percent.coerceIn(0, 100) / 100f
        for (i in pixels.indices) {
            val r = pixels[i] shr 16 and 255
            val g = pixels[i] shr 8 and 255
            val b = pixels[i] and 255
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            pixels[i] = rgb((r + (lum - r) * strength).roundToInt(), (g + (lum - g) * strength).roundToInt(),
                (b + (lum - b) * strength).roundToInt())
        }
    } else {
        val picture = Picture.create(width, height, ColorSpace.RGB)
        val data = picture.getPlaneData(0)
        for (i in pixels.indices) {
            data[i * 3] = ((pixels[i] shr 16 and 255) - 128).toByte()
            data[i * 3 + 1] = ((pixels[i] shr 8 and 255) - 128).toByte()
            data[i * 3 + 2] = ((pixels[i] and 255) - 128).toByte()
        }
        // Just after a beat, so that animated effects show in the still.
        SoftwareEffects.apply(picture, listOf(TimelineOps.effectTag(name, percent)), 0.05)
        for (i in pixels.indices) {
            pixels[i] = rgb(data[i * 3] + 128, data[i * 3 + 1] + 128, data[i * 3 + 2] + 128)
        }
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

@Composable
private fun EffectTile(frame: ImageBitmap?, name: String, percent: Int?, modifier: Modifier, onClick: () -> Unit) {
    val on = percent != null
    val strength = percent ?: 100
    val picture by produceState<ImageBitmap?>(null, frame, name, strength) {
        value = frame?.let { source ->
            withContext(Dispatchers.Default) { effectThumbnail(source.asAndroidBitmap(), name, strength).asImageBitmap() }
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.semantics { contentDescription = "Efek $name" }.clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.25f).clip(shape).background(StudioElevated)
                .border(if (on) 2.dp else 1.dp, if (on) CapCutActionTeal else Color.Transparent, shape),
        ) {
            picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            if (on) {
                Text(
                    "Aktif",
                    color = InkBlack,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(4.dp))
                        .background(CapCutActionTeal).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Text(name, color = if (on) Color.White else StudioMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Effects with real thumbnails; each active one has an intensity slider and the time it covers. */
@Composable
internal fun EffectPanel(
    frame: ImageBitmap?,
    effects: List<String>,
    position: Double,
    duration: Double,
    onToggle: (String) -> Unit,
    onIntensity: (String, Int) -> Unit,
    onWindow: (String, Double?, Double?) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().height(290.dp).background(StudioSurface).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Efek Video GPU", onDone)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (name in effectNames) {
                val percent = TimelineOps.effectPercent(effects, name) ?: continue
                var value by remember(name, percent) { mutableFloatStateOf(percent.toFloat()) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$name ${value.roundToInt()}%", color = Color.White, fontSize = 11.sp, maxLines = 1)
                    Slider(
                        value = value,
                        valueRange = 5f..100f,
                        onValueChange = { value = it },
                        onValueChangeFinished = { onIntensity(name, value.roundToInt()) },
                        colors = SliderDefaults.colors(thumbColor = CapCutActionTeal, activeTrackColor = CapCutActionTeal),
                        modifier = Modifier.weight(1f).height(28.dp).semantics { contentDescription = "Intensitas $name" },
                    )
                }
                val window = TimelineOps.effectWindow(effects, name)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (window == null) {
                            "Seluruh video"
                        } else {
                            "${"%.1f".format(window.start)}–${"%.1f".format(window.endInclusive)} dtk"
                        },
                        color = StudioMuted,
                        fontSize = 11.sp,
                    )
                    StudioActionPill("Mulai di sini", false) {
                        val end = window?.endInclusive ?: duration
                        onWindow(name, position, if (end > position + TimelineOps.MIN_EFFECT_SEC) end else position + 3.0)
                    }
                    StudioActionPill("Akhiri di sini", false) { onWindow(name, window?.start ?: 0.0, position) }
                    if (window != null) StudioActionPill("Semua", false) { onWindow(name, null, null) }
                }
            }
            for (row in effectNames.chunked(3)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (name in row) {
                        EffectTile(frame, name, TimelineOps.effectPercent(effects, name), Modifier.weight(1f)) { onToggle(name) }
                    }
                }
            }
        }
    }
}
