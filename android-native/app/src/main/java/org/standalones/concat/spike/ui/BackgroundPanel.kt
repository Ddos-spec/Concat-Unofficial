package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.CanvasBackground
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.Framing
import uniffi.concat_mobile.LayerPainter
import uniffi.concat_mobile.TimelineOps

private val canvasColors = listOf(
    0x000000, 0xFFFFFF, 0x8E8E93, 0xE53935, 0xFB8C00, 0xFDD835, 0x43A047, 0x00ACC1, 0x1E88E5, 0x8E24AA, 0xF48FB1,
)

/** The background behind the clip on screen: fill the canvas, a colour, or a blurred copy. */
@Composable
internal fun BackgroundPanel(clip: ClipView?, onEdit: (Boolean, (EditProject) -> EditProject) -> Unit, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (clip == null) {
            Text("Tambahkan klip untuk memilih latar.", color = StudioMuted, fontSize = 12.sp)
        } else {
            fun choose(value: String) {
                onEdit(true) { project -> TimelineOps.updateClip(project, clip.id) { it.copy(background = value) } }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioActionPill("Isi penuh", clip.background.isEmpty()) { choose("") }
                listOf("Buram ringan", "Buram sedang", "Buram kuat").forEachIndexed { index, label ->
                    val value = CanvasBackground(0, index + 1).encode()
                    StudioActionPill(label, clip.background == value) { choose(value) }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                canvasColors.forEach { rgb ->
                    val value = CanvasBackground(rgb, 0).encode()
                    val chosen = clip.background == value
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF000000 or rgb.toLong()))
                            .border(if (chosen) 3.dp else 1.dp, if (chosen) CapCutActionTeal else Color(0x66FFFFFF), CircleShape)
                            .semantics { contentDescription = "Warna latar $value" }
                            .clickable { choose(value) },
                    )
                }
            }
            StudioActionPill("Terapkan ke semua", false) {
                onEdit(true) { project ->
                    project.copy(clips = project.clips.map { if (it.lane == 0u) it.copy(background = clip.background) else it })
                }
            }
        }
        EditorPanelHeader("Latar kanvas", onDone)
    }
}

/** Draws the canvas background of [clip] behind the preview picture. */
@Composable
internal fun CanvasBackdrop(clip: ClipView, position: Double, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val frames = remember { PreviewFrames(scope) }
    val painter = remember(frames) { LayerPainter(frames) }
    DisposableEffect(frames) { onDispose { frames.close() } }
    Canvas(modifier) {
        // Read so that the canvas draws again when a frame arrives.
        frames.generation
        if (size.width >= 1f && size.height >= 1f) {
            val local = (position - clip.start).coerceIn(0.0, clip.duration)
            // A soft background does not need a new frame more than twice a second.
            val sourceSec = (EditOps.sampleSourceTime(clip, local) * 2.0).toLong() / 2.0
            val frame = frames.frame(clip.sourcePath, sourceSec, 240)
            drawIntoCanvas { painter.drawBackdrop(it.nativeCanvas, size.width.toInt(), size.height.toInt(), clip, frame) }
        }
    }
}

/** Width over height of the clip's picture as shown, after crop and rotation; null until known. */
@Composable
internal fun rememberPictureAspect(clip: ClipView?): Float? {
    val aspect by produceState<Float?>(null, clip?.sourcePath, clip?.crop, clip?.rotationDeg, clip?.mirror) {
        value = clip?.let { shown ->
            withContext(Dispatchers.Default) {
                val cache = FrameCache(1)
                try {
                    cache.frame(shown.sourcePath, shown.sourceOffset, 160)?.let { frame ->
                        val kept = Framing.croppedAspect(shown, frame.width.toFloat() / frame.height)
                        if (Framing.degrees(shown) % 180 != 0) 1f / kept else kept
                    }
                } finally {
                    cache.close()
                }
            }
        }
    }
    return aspect
}
