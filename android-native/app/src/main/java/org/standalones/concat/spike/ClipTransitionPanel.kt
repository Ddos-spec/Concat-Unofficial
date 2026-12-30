package org.standalones.concat.spike

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.ActiveTransition
import uniffi.concat_mobile.ClipMotion
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.Pose
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.TransitionBoundary
import uniffi.concat_mobile.TransitionStyle

@Composable
internal fun ClipTransitionIcon(color: Color = Color.White) {
    Canvas(Modifier.size(22.dp)) {
        val x = size.width
        val y = size.height
        val stroke = 1.6.dp.toPx()
        drawRect(color, Offset(x * .08f, y * .20f), Size(x * .60f, y * .60f), style = Stroke(stroke))
        drawRect(color, Offset(x * .32f, y * .20f), Size(x * .60f, y * .60f), style = Stroke(stroke))
        drawLine(color, Offset(x * .33f, y * .77f), Offset(x * .67f, y * .23f), stroke, StrokeCap.Round)
    }
}

/** One picture of a transition sample, placed with the same [Pose] the exporters apply. */
private fun drawPosed(
    canvas: android.graphics.Canvas,
    width: Float,
    height: Float,
    bitmap: Bitmap?,
    fallback: Int,
    pose: Pose,
    alpha: Float,
) {
    val save = canvas.save()
    canvas.translate(width * (0.5f + pose.tx), height * (0.5f + pose.ty))
    canvas.rotate(pose.angle)
    canvas.scale(pose.scale, pose.scale)
    canvas.clipRect(-width / 2f, -height / 2f, width / 2f, height / 2f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val opacity = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
    if (bitmap == null) {
        paint.color = fallback
        paint.alpha = opacity
        canvas.drawRect(-width / 2f, -height / 2f, width / 2f, height / 2f, paint)
    } else {
        paint.alpha = opacity
        val fit = max(width / bitmap.width, height / bitmap.height)
        val w = bitmap.width * fit
        val h = bitmap.height * fit
        canvas.drawBitmap(bitmap, null, RectF(-w / 2f, -h / 2f, w / 2f, h / 2f), paint)
    }
    if (pose.white > 0f) {
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (pose.white.coerceIn(0f, 1f) * opacity).roundToInt()
        canvas.drawRect(-width / 2f, -height / 2f, width / 2f, height / 2f, paint)
    }
    canvas.restoreToCount(save)
}

private fun drawSample(
    canvas: android.graphics.Canvas,
    width: Float,
    height: Float,
    active: ActiveTransition,
    outgoing: Bitmap?,
    incoming: Bitmap?,
) {
    fun picture(clip: ClipView) = if (clip.id == active.outgoing.id) outgoing else incoming
    fun tint(clip: ClipView) = if (clip.id == active.outgoing.id) 0xFF3B6EA8.toInt() else 0xFFC9783B.toInt()
    val base = if (active.beforeCut) active.outgoing else active.incoming
    val basePose = ClipMotion.transitionPose(active, base.id)
    drawPosed(canvas, width, height, picture(base), tint(base), basePose, basePose.alpha)
    if (!active.style.usesPartner) return
    val partner = active.partner
    val pose = ClipMotion.transitionPose(active, partner.id)
    val save = canvas.save()
    if (active.style == TransitionStyle.WIPE) {
        val edge = width * (1f - active.mix)
        if (active.beforeCut) canvas.clipRect(edge, 0f, width, height) else canvas.clipRect(0f, 0f, edge, height)
    }
    drawPosed(canvas, width, height, picture(partner), tint(partner), pose, pose.alpha * active.partnerAlpha)
    canvas.restoreToCount(save)
}

@Composable
private fun StyleTile(label: String, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier.width(66.dp).semantics { contentDescription = "Transisi $label" }.clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(62.dp).clip(shape).background(Color.Black)
                .border(if (selected) 2.dp else 1.dp, if (selected) CapCutActionTeal else StudioElevated, shape),
            contentAlignment = Alignment.Center,
        ) { content() }
        Text(label, color = if (selected) Color.White else StudioMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Every transition the exporters render, each tile looping it with the two clips' real frames. */
@Composable
internal fun ClipTransitionPanel(
    project: EditProject,
    position: Double,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onSeek: (Double) -> Unit,
    onDone: () -> Unit,
) {
    val boundaries = remember(project.clips) { EditOps.transitionBoundaries(project.clips) }
    var selected by remember { mutableStateOf(boundaries.minByOrNull { abs(it.atSec - position) }?.ids()) }
    val active = boundaries.firstOrNull { it.ids() == selected } ?: boundaries.firstOrNull()

    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EditorPanelHeader("Transisi", onDone)
        if (active == null) {
            Text("Tambahkan dua klip video berdampingan untuk membuat transisi.", color = StudioMuted)
            return
        }
        val cut = EditOps.transitionAt(project, active)
        val style = cut?.let { TransitionStyle.fromKey(it.type) }
        val max = floor((active.maxDuration + .00001) * 10) / 10
        val duration = cut?.duration ?: minOf(0.5, max)

        fun apply(next: TransitionStyle?, length: Double) {
            onEdit(true) {
                TimelineOps.setTransition(it, active.outgoing.id, active.incoming.id, next ?: TransitionStyle.DISSOLVE,
                    if (next == null) null else length)
            }
            // Park the playhead inside the transition so the preview shows it; play to watch.
            if (next != null) onSeek((active.atSec - length * 0.25).coerceAtLeast(0.0))
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(boundaries, key = { it.ids() }) { boundary ->
                FilterChip(
                    selected = active.ids() == boundary.ids(),
                    onClick = { selected = boundary.ids() },
                    label = { Text(formatTimecode(boundary.atSec)) },
                )
            }
        }
        Text(
            "${active.outgoing.name} → ${active.incoming.name}",
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("Larut silang, geser, sapuan, dan lainnya", color = StudioMuted, style = MaterialTheme.typography.bodySmall)

        val outgoing = active.outgoing
        val incoming = active.incoming
        val pictures by produceState<Pair<Bitmap?, Bitmap?>>(null to null, outgoing.sourcePath, incoming.sourcePath, active.ids()) {
            value = withContext(Dispatchers.IO) {
                val cache = FrameCache(capacity = 2)
                try {
                    cache.frame(outgoing.sourcePath, EditOps.sampleSourceTime(outgoing, (outgoing.duration - 0.1).coerceAtLeast(0.0)), 160) to
                        cache.frame(incoming.sourcePath, EditOps.sampleSourceTime(incoming, 0.0), 160)
                } finally {
                    cache.close()
                }
            }
        }
        val loop = rememberInfiniteTransition(label = "transisi")
        val mix = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "mix")

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                StyleTile("Tanpa", style == null, { if (style != null) apply(null, duration) }) {
                    Text("⊘", color = StudioMuted, fontSize = 22.sp)
                }
            }
            items(TransitionStyle.entries.toList(), key = { it.key }) { option ->
                StyleTile(option.label, style == option, { apply(option, duration) }) {
                    Canvas(Modifier.size(62.dp).clipToBounds()) {
                        val at = mix.value
                        val sample = ActiveTransition(option, outgoing, incoming, at, at < 0.5f)
                        drawIntoCanvas {
                            drawSample(it.nativeCanvas, size.width, size.height, sample, pictures.first, pictures.second)
                        }
                    }
                }
            }
        }

        if (style != null) {
            val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }
            val durations = (listOf(0.3, 0.5, 1.0, 1.5, 2.0).filter { it <= max } + duration).distinct().sorted()
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(durations) { length ->
                    FilterChip(
                        selected = abs(duration - length) < .005,
                        onClick = { apply(style, length) },
                        label = { Text("${format.format(length)} dtk") },
                    )
                }
            }
            if (boundaries.size > 1) {
                FilterChip(
                    selected = false,
                    onClick = { onEdit(true) { TimelineOps.setTransitionEverywhere(it, style, duration) } },
                    label = { Text("Terapkan ke semua") },
                )
            }
        }
    }
}

private fun TransitionBoundary.ids(): String = "${outgoing.id}:${incoming.id}"
