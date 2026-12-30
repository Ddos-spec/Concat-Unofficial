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
import uniffi.concat_mobile.EditOps
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ClipView
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.TimelineMath
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.VideoInfo

/**
 * One clip on the main track: sized by its real duration and filled with frames sampled from
 * that clip's own source (nothing is drawn if a source cannot be read).
 * Drag a white handle to trim (it snaps to [snapTargets]); long-press the body and drag to reorder.
 */
@Composable
internal fun TimelineClipStrip(
    clip: ClipView,
    dpPerSec: Dp,
    selected: Boolean,
    showTrimHandles: Boolean,
    snapTargets: List<Double>,
    onSelect: () -> Unit,
    onTrimPanel: () -> Unit,
    onTrimEdge: (leftEdge: Boolean, deltaSec: Double) -> Unit,
    onDragReorder: (offsetSec: Double) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val pxPerSec = with(LocalDensity.current) { dpPerSec.toPx() }
    val snapPx = with(LocalDensity.current) { 8.dp.toPx() }
    var dragEdge by remember { mutableStateOf<Boolean?>(null) }
    var dragPx by remember { mutableStateOf(0f) }
    var snappedTo by remember { mutableStateOf<Double?>(null) }
    var liftPx by remember { mutableStateOf<Float?>(null) }

    // Where the drag would land: duration after clamping, plus the snapped edge if any.
    fun trimmed(left: Boolean, rawSec: Double): Triple<Double, Double, Double?> {
        val alone = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(2u, 2u, 30.0))
        fun durationAfter(delta: Double) = TimelineOps.trimEdge(alone, clip.id, left, delta).clips[0].duration
        val length = durationAfter(rawSec)
        val edge = clip.start + if (left) clip.duration - length else length
        val target = TimelineMath.snapTarget(edge, snapTargets, (snapPx / pxPerSec).toDouble())
            ?: return Triple(rawSec, length, null)
        val snapped = rawSec + (target - edge)
        return Triple(snapped, durationAfter(snapped), target)
    }

    val live = dragEdge?.let { trimmed(it, (dragPx / pxPerSec).toDouble()) }
    val shownDuration = live?.second ?: clip.duration
    val shownStart = clip.start + if (dragEdge == true) clip.duration - shownDuration else 0.0
    val width = dpPerSec * shownDuration.toFloat()
    val tiles = kotlin.math.ceil(dpPerSec.value * clip.duration.toFloat() / 40f).toInt().coerceIn(1, 14)
    val thumbs by produceState(emptyList<ImageBitmap>(), clip.id, clip.sourcePath, clip.sourceOffset, clip.duration, clip.playbackRate, tiles) {
        value = withContext(Dispatchers.IO) {
            extractClipThumbs(clip.sourcePath, clip.sourceOffset, clip.duration * clip.playbackRate, tiles)
        }
    }

    val commitTrim by rememberUpdatedState {
        val left = dragEdge
        val delta = left?.let { trimmed(it, (dragPx / pxPerSec).toDouble()).first }
        dragEdge = null
        dragPx = 0f
        snappedTo = null
        if (left != null && delta != null && kotlin.math.abs(delta) > 0.01) onTrimEdge(left, delta)
    }
    val moveTrim by rememberUpdatedState { amount: Float ->
        dragPx += amount
        val target = dragEdge?.let { trimmed(it, (dragPx / pxPerSec).toDouble()).third }
        if (target != null && target != snappedTo) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        snappedTo = target
    }
    val drop by rememberUpdatedState {
        val moved = liftPx
        liftPx = null
        if (moved != null) onDragReorder((moved / pxPerSec).toDouble())
    }

    fun handle(left: Boolean) = Modifier
        .fillMaxHeight()
        .background(Color.White)
        .semantics { contentDescription = if (left) "Pangkas awal klip" else "Pangkas akhir klip" }
        .pointerInput(clip.id, left) {
            detectHorizontalDragGestures(
                onDragStart = {
                    dragPx = 0f
                    dragEdge = left
                },
                onDragEnd = { commitTrim() },
                onDragCancel = { commitTrim() },
            ) { change, amount ->
                change.consume()
                moveTrim(amount)
            }
        }
        .clickable { onTrimPanel() }

    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .zIndex(if (liftPx != null || dragEdge != null) 1f else 0f)
            .offset(x = dpPerSec * shownStart.toFloat())
            .offset { IntOffset((liftPx ?: 0f).roundToInt(), 0) }
            .width(width)
            .fillMaxHeight()
            .padding(horizontal = 0.5.dp)
            .graphicsLayer {
                alpha = if (liftPx != null) 0.8f else if (clip.off) 0.35f else 1f
                scaleY = if (liftPx != null) 1.08f else 1f
            }
            .clip(shape)
            .background(StudioElevated)
            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, shape)
            .clickable { onSelect() },
    ) {
        Row(
            Modifier.fillMaxSize().pointerInput(clip.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        liftPx = 0f
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { drop() },
                    onDragCancel = { liftPx = null },
                ) { change, amount ->
                    change.consume()
                    liftPx = (liftPx ?: 0f) + amount.x
                }
            },
        ) {
            for (i in 0 until tiles) {
                val bmp = thumbs.getOrNull(i)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (bmp != null) {
                        Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        EditOps.keyframeTimes(clip).forEach { time ->
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = dpPerSec * time.toFloat() - 4.dp)
                    .size(8.dp)
                    .rotate(45f)
                    .background(Color.White)
                    .border(1.dp, Color.Black),
            )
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
                    Text("${"%.1f".format(shownDuration.coerceAtLeast(0.0))}s", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            // Keep the handles while dragging: removing one mid-gesture would strand the drag.
            if (showTrimHandles && (width >= 16.dp || dragEdge != null)) {
                val handleWidth = minOf(18.dp, width / 3)
                Box(
                    Modifier.align(Alignment.CenterStart).width(handleWidth).then(handle(true)),
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.width(2.dp).height(16.dp).background(StudioMuted)) }
                Box(
                    Modifier.align(Alignment.CenterEnd).width(handleWidth).then(handle(false)),
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.width(2.dp).height(16.dp).background(StudioMuted)) }
            }
        }
    }
}

/** `count` frames evenly spread across the clip's span of its source. Blocking; call from IO. */
internal fun extractClipThumbs(path: String, sourceOffset: Double, sourceSpanSec: Double, count: Int): List<ImageBitmap> {
    if (path.isBlank() || count <= 0 || !File(path).isFile) return emptyList()
    if (MediaKind.isPhoto(path)) {
        val photo = FrameCache.loadPhoto(path, 160)?.asImageBitmap() ?: return emptyList()
        return List(count) { photo }
    }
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
