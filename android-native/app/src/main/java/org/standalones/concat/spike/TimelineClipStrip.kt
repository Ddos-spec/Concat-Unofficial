package org.standalones.concat.spike

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ClipView

/**
 * One clip on the main track: sized by its real duration and filled with frames sampled from
 * that clip's own source (nothing is drawn if a source cannot be read).
 */
@Composable
internal fun TimelineClipStrip(
    clip: ClipView,
    dpPerSec: Dp,
    selected: Boolean,
    showTrimHandles: Boolean,
    onSelect: () -> Unit,
    onTrimEdge: (Boolean) -> Unit,
) {
    val width = dpPerSec * clip.duration.toFloat()
    val tiles = kotlin.math.ceil(width.value / 40f).toInt().coerceIn(1, 14)
    val thumbs by produceState(emptyList<ImageBitmap>(), clip.id, clip.sourcePath, clip.sourceOffset, clip.duration, clip.playbackRate, tiles) {
        value = withContext(Dispatchers.IO) {
            extractClipThumbs(clip.sourcePath, clip.sourceOffset, clip.duration * clip.playbackRate, tiles)
        }
    }
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .offset(x = dpPerSec * clip.start.toFloat())
            .width(width)
            .fillMaxHeight()
            .padding(horizontal = 0.5.dp)
            .clip(shape)
            .background(StudioElevated)
            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, shape)
            .clickable { onSelect() },
    ) {
        Row(Modifier.fillMaxSize()) {
            for (i in 0 until tiles) {
                val bmp = thumbs.getOrNull(i)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (bmp != null) {
                        Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        if (selected) {
            if (width > 60.dp) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = if (showTrimHandles) 22.dp else 4.dp, top = 4.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text("${"%.1f".format(clip.duration.coerceAtLeast(0.0))}s", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (showTrimHandles && width >= 16.dp) {
                val handleWidth = minOf(18.dp, width / 3)
                Box(
                    Modifier.align(Alignment.CenterStart).width(handleWidth).fillMaxHeight().background(Color.White).clickable { onTrimEdge(true) },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.width(2.dp).height(16.dp).background(StudioMuted)) }
                Box(
                    Modifier.align(Alignment.CenterEnd).width(handleWidth).fillMaxHeight().background(Color.White).clickable { onTrimEdge(false) },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.width(2.dp).height(16.dp).background(StudioMuted)) }
            }
        }
    }
}

/** `count` frames evenly spread across the clip's span of its source. Blocking; call from IO. */
internal fun extractClipThumbs(path: String, sourceOffset: Double, sourceSpanSec: Double, count: Int): List<ImageBitmap> {
    if (path.isBlank() || count <= 0 || !File(path).isFile) return emptyList()
    val retriever = MediaMetadataRetriever()
    val out = ArrayList<ImageBitmap>(count)
    try {
        retriever.setDataSource(path)
        val srcMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        for (i in 0 until count) {
            val sec = sourceOffset + sourceSpanSec.coerceAtLeast(0.0) * (i + 0.5) / count
            var ms = (sec * 1000).toLong().coerceAtLeast(0L)
            if (srcMs > 0) ms = ms.coerceAtMost(srcMs - 1)
            val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 120, 160)
            } else {
                retriever.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                    val scaled = Bitmap.createScaledBitmap(full, 90, 160, true)
                    if (scaled !== full) full.recycle()
                    scaled
                }
            }
            if (bmp != null) out.add(bmp.asImageBitmap())
        }
    } catch (_: Exception) {
        // unreadable source: leave the strip empty rather than drawing another video
    } finally {
        runCatching { retriever.release() }
    }
    return out
}
