package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps

/** The curve's height stands for 0.25x at the bottom, 1x in the middle and 4x at the top. */
private fun speedAt(fromTop: Float): Double = 0.25 * 16.0.pow(1.0 - fromTop.coerceIn(0f, 1f))

private fun heightOf(speed: Double): Float = (1.0 - ln(speed / 0.25) / ln(16.0)).toFloat().coerceIn(0f, 1f)

/** Five points to drag up or down; letting go retimes the clip. */
@Composable
internal fun SpeedCurveEditor(clip: ClipView, onApply: (List<Double>) -> Unit) {
    var points by remember(clip.id, clip.speedCurve, clip.playbackRate) { mutableStateOf(EditOps.speedPoints(clip)) }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .semantics { contentDescription = "Kurva kecepatan kustom" }
            .pointerInput(clip.id, clip.speedCurve, clip.playbackRate) {
                var grabbed = 0
                detectDragGestures(
                    onDragStart = { at -> grabbed = (at.x / size.width * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex) },
                    onDragEnd = { onApply(points) },
                ) { change, _ ->
                    change.consume()
                    val speed = speedAt(change.position.y / size.height)
                    points = points.toMutableList().also { it[grabbed] = speed }
                }
            },
    ) {
        val inset = 7.dp.toPx()
        val wide = size.width - inset * 2
        val tall = size.height - inset * 2
        fun at(index: Int) = Offset(inset + wide * index / (points.size - 1), inset + tall * heightOf(points[index]))
        val middle = inset + tall * heightOf(1.0)
        drawLine(Color(0x55FFFFFF), Offset(0f, middle), Offset(size.width, middle), strokeWidth = 1.dp.toPx())
        for (i in 0 until points.lastIndex) drawLine(CapCutActionTeal, at(i), at(i + 1), strokeWidth = 2.dp.toPx())
        for (i in points.indices) drawCircle(Color.White, radius = 6.dp.toPx(), center = at(i))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (speed in points) Text("%.2fx".format(speed), color = StudioMuted, fontSize = 10.sp)
    }
}
