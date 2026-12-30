package org.standalones.concat.spike

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.CropRect
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.Framing
import uniffi.concat_mobile.TimelineOps

private val cropShapes = listOf("9:16" to 9f / 16f, "16:9" to 16f / 9f, "1:1" to 1f, "4:3" to 4f / 3f, "3:4" to 3f / 4f, "4:5" to 4f / 5f)

/**
 * Cuts a clip's picture: drag the frame to move it, pick a shape or set its width and height. The
 * picture shown is the clip as the viewer sees it, mirrored and rotated.
 */
@Composable
internal fun CropPanel(
    clip: ClipView?,
    position: Double,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (clip == null) {
            Text("Pilih klip di timeline untuk memotong bingkainya.", color = StudioMuted, fontSize = 12.sp)
        } else {
            CropControls(clip, position, onEdit)
        }
        EditorPanelHeader("Potong bingkai", onDone)
    }
}

@Composable
private fun CropControls(clip: ClipView, position: Double, onEdit: (Boolean, (EditProject) -> EditProject) -> Unit) {
    val sourceSec = EditOps.sampleSourceTime(clip, (position - clip.start).coerceIn(0.0, clip.duration))
    // One frame is enough to place the crop, so it is not decoded again while the clip plays.
    val frame by produceState<Bitmap?>(null, clip.id, clip.sourcePath, clip.mirror, clip.rotationDeg) {
        value = withContext(Dispatchers.Default) {
            val cache = FrameCache(1)
            try {
                cache.frame(clip.sourcePath, sourceSec, 480)?.let { turned(clip, it) }
            } finally {
                cache.close()
            }
        }
    }
    val rect = Framing.crop(clip) ?: CropRect.FULL
    val latest by rememberUpdatedState(rect)
    var recorded by remember(clip.id) { mutableStateOf(false) }

    fun put(next: CropRect, record: Boolean) {
        onEdit(record) { project -> TimelineOps.updateClip(project, clip.id) { it.copy(crop = next.encode()) } }
    }

    fun slide(next: CropRect) {
        put(next, !recorded)
        recorded = true
    }

    val picture = frame
    if (picture != null) {
        val aspect = picture.width.toFloat() / picture.height
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.height(150.dp).aspectRatio(aspect, matchHeightConstraintsFirst = true)) {
                Image(picture.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = "Bingkai potong" }
                        .pointerInput(clip.id) {
                            var held = CropRect.FULL
                            var dx = 0f
                            var dy = 0f
                            var first = true
                            detectDragGestures(
                                onDragStart = {
                                    held = latest
                                    dx = 0f
                                    dy = 0f
                                    first = true
                                },
                            ) { change, amount ->
                                change.consume()
                                dx += amount.x / size.width
                                dy += amount.y / size.height
                                put(CropRect.of(held.left + dx, held.top + dy, held.width, held.height), first)
                                first = false
                            }
                        },
                ) {
                    val left = rect.left * size.width
                    val top = rect.top * size.height
                    val w = rect.width * size.width
                    val h = rect.height * size.height
                    val shade = Color.Black.copy(alpha = 0.6f)
                    drawRect(shade, Offset.Zero, Size(size.width, top))
                    drawRect(shade, Offset(0f, top + h), Size(size.width, (size.height - top - h).coerceAtLeast(0f)))
                    drawRect(shade, Offset(0f, top), Size(left, h))
                    drawRect(shade, Offset(left + w, top), Size((size.width - left - w).coerceAtLeast(0f), h))
                    drawRect(Color.White, Offset(left, top), Size(w, h), style = Stroke(2.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioActionPill("Asli", rect.isFull) { put(CropRect.FULL, true) }
            cropShapes.forEach { (label, shape) ->
                val target = CropRect.centered(shape, aspect)
                val chosen = !rect.isFull && abs(rect.width - target.width) < 0.002f && abs(rect.height - target.height) < 0.002f
                StudioActionPill(label, chosen) { put(target, true) }
            }
        }
    }
    listOf("Lebar" to true, "Tinggi" to false).forEach { (label, isWidth) ->
        val value = if (isWidth) rect.width else rect.height
        EditorSliderRow(
            label = label,
            valueText = "${(value * 100f).roundToInt()}%",
            value = value,
            range = CropRect.MIN_SIDE..1f,
            onChange = { next ->
                // Grow and shrink around the middle of what is kept.
                val width = if (isWidth) next else rect.width
                val height = if (isWidth) rect.height else next
                slide(CropRect.of(rect.left + (rect.width - width) / 2f, rect.top + (rect.height - height) / 2f, width, height))
            },
            onChangeFinished = { recorded = false },
        )
    }
}

private fun turned(clip: ClipView, picture: Bitmap): Bitmap {
    val matrix = Matrix().apply {
        postScale(if (Framing.mirrorX(clip)) -1f else 1f, if (Framing.mirrorY(clip)) -1f else 1f)
        postRotate(Framing.degrees(clip).toFloat())
    }
    return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, matrix, true)
}
