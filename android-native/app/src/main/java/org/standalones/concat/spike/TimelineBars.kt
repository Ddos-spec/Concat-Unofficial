package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import uniffi.concat_mobile.TimelineMath

/**
 * A text, sticker, overlay or audio bar. Long-press the body and drag to move it; when selected,
 * drag a white handle to trim. Edges snap to [snapTargets]; each drag commits once, on release.
 */
@Composable
internal fun TimelineBar(
    id: String,
    startSec: Double,
    durationSec: Double,
    dpPerSec: Dp,
    color: Color,
    label: String,
    description: String,
    selected: Boolean,
    snapTargets: List<Double>,
    onTap: () -> Unit,
    onMove: (startSec: Double) -> Unit,
    onTrim: (leftEdge: Boolean, deltaSec: Double) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val pxPerSec = with(LocalDensity.current) { dpPerSec.toPx() }
    val tolerance = (with(LocalDensity.current) { 8.dp.toPx() } / pxPerSec).toDouble()
    var lift by remember(id) { mutableStateOf<Float?>(null) }
    var edge by remember(id) { mutableStateOf<Boolean?>(null) }
    var trimPx by remember(id) { mutableFloatStateOf(0f) }

    fun snapped(sec: Double) = TimelineMath.snapTarget(sec, snapTargets, tolerance)
    fun movedStart(): Double {
        val raw = (startSec + (lift ?: 0f) / pxPerSec).coerceAtLeast(0.0)
        snapped(raw)?.let { return it }
        snapped(raw + durationSec)?.let { return (it - durationSec).coerceAtLeast(0.0) }
        return raw
    }
    fun trimDelta(): Double {
        val left = edge ?: return 0.0
        val from = if (left) startSec else startSec + durationSec
        val raw = from + trimPx / pxPerSec
        val delta = (snapped(raw) ?: raw) - from
        return if (left) delta.coerceIn(-startSec, (durationSec - 0.1).coerceAtLeast(0.0))
        else delta.coerceAtLeast(-(durationSec - 0.1).coerceAtLeast(0.0))
    }

    val drop by rememberUpdatedState {
        if (lift != null) {
            val to = movedStart()
            lift = null
            if (kotlin.math.abs(to - startSec) > 0.01) onMove(to)
        }
    }
    val commit by rememberUpdatedState {
        val left = edge
        val delta = trimDelta()
        edge = null
        trimPx = 0f
        if (left != null && kotlin.math.abs(delta) > 0.01) onTrim(left, delta)
    }

    val delta = trimDelta()
    val shownStart = if (lift != null) movedStart() else startSec + if (edge == true) delta else 0.0
    val shownDuration = durationSec + when (edge) {
        true -> -delta
        false -> delta
        null -> 0.0
    }
    val width = (dpPerSec * shownDuration.toFloat()).coerceAtLeast(40.dp)
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .zIndex(if (lift != null || edge != null || selected) 1f else 0f)
            .offset(x = dpPerSec * shownStart.toFloat())
            .width(width)
            .fillMaxHeight()
            .clip(shape)
            .background(if (lift != null) color.copy(alpha = 0.7f) else color)
            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, shape)
            .semantics { contentDescription = description }
            // Outside the drag detector, so the release after a long press is not also a tap.
            .clickable { onTap() }
            .pointerInput(id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        lift = 0f
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { drop() },
                    onDragCancel = { lift = null },
                ) { change, amount ->
                    change.consume()
                    lift = (lift ?: 0f) + amount.x
                }
            },
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = if (selected) 16.dp else 6.dp),
        )
        if (selected) {
            for (left in listOf(true, false)) {
                Box(
                    Modifier
                        .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                        .width(14.dp)
                        .fillMaxHeight()
                        .background(Color.White)
                        .semantics { contentDescription = "Pangkas ${if (left) "awal" else "akhir"} $description" }
                        .pointerInput(id, left) {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    trimPx = 0f
                                    edge = left
                                },
                                onDragEnd = { commit() },
                                onDragCancel = { commit() },
                            ) { change, amount ->
                                change.consume()
                                trimPx += amount
                            }
                        },
                )
            }
        }
    }
}
