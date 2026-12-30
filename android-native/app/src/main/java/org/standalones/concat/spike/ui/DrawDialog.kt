package org.standalones.concat.spike

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One line of a drawing: points and width as shares of the picture, so it renders at any size. */
internal data class DrawnStroke(val points: List<Offset>, val argb: Int, val width: Float, val erases: Boolean)

/** [strokes] on a see-through picture the shape of the video, no longer than 1920 on a side. */
internal fun renderDrawing(strokes: List<DrawnStroke>, videoWidth: Int, videoHeight: Int): Bitmap {
    val fit = min(1f, 1920f / max(videoWidth, videoHeight).coerceAtLeast(1))
    val width = (videoWidth * fit).roundToInt().coerceAtLeast(2)
    val height = (videoHeight * fit).roundToInt().coerceAtLeast(2)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    for (stroke in strokes) {
        val first = stroke.points.firstOrNull() ?: continue
        val thick = stroke.width * min(width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke.argb
            strokeWidth = thick
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            if (stroke.erases) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        if (stroke.points.size == 1) {
            canvas.drawCircle(first.x * width, first.y * height, thick / 2f, paint)
        } else {
            paint.style = Paint.Style.STROKE
            val path = Path().apply {
                moveTo(first.x * width, first.y * height)
                stroke.points.drop(1).forEach { lineTo(it.x * width, it.y * height) }
            }
            canvas.drawPath(path, paint)
        }
    }
    return bitmap
}

private val inks = listOf(
    Color.White, Color.Black, Color(0xFFFF3B30), Color(0xFFFFD60A), Color(0xFF34C759), Color(0xFF0A84FF), Color(0xFFFF2D92),
)
private val nibs = listOf("Tipis" to 0.008f, "Sedang" to 0.018f, "Tebal" to 0.045f)

/** Draws by finger over the frame under the playhead; [onSave] gets the lines alone. */
@Composable
internal fun DrawDialog(frame: ImageBitmap?, aspect: Float, onSave: (List<DrawnStroke>) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<DrawnStroke>() }
    var current by remember { mutableStateOf<DrawnStroke?>(null) }
    var ink by remember { mutableStateOf(inks[2]) }
    var nib by remember { mutableStateOf(nibs[1].second) }
    var erasing by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF101014)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Batal", color = Color.White) }
                Text("Gambar", color = Color.White, fontSize = 15.sp)
                TextButton(enabled = strokes.any { !it.erases }, onClick = { onSave(strokes.toList()) }) { Text("Simpan") }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f).background(Color(0xFF2A2A30))) {
                    frame?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                    Canvas(
                        Modifier.fillMaxSize()
                            // The eraser takes away drawn lines only, not the frame behind them.
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .semantics { contentDescription = "Kanvas gambar" }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    fun share(at: Offset) = Offset(at.x / size.width, at.y / size.height)
                                    val down = awaitFirstDown()
                                    down.consume()
                                    var line = DrawnStroke(listOf(share(down.position)), ink.toArgb(), nib, erasing)
                                    current = line
                                    drag(down.id) { change ->
                                        change.consume()
                                        line = line.copy(points = line.points + share(change.position))
                                        current = line
                                    }
                                    strokes.add(line)
                                    current = null
                                }
                            },
                    ) {
                        for (stroke in strokes + listOfNotNull(current)) {
                            val points = stroke.points.map { Offset(it.x * size.width, it.y * size.height) }
                            val thick = stroke.width * min(size.width, size.height)
                            val mode = if (stroke.erases) BlendMode.Clear else BlendMode.SrcOver
                            if (points.size == 1) {
                                drawCircle(Color(stroke.argb), thick / 2f, points[0], blendMode = mode)
                            } else {
                                val path = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(points[0].x, points[0].y)
                                    points.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                drawPath(path, Color(stroke.argb), style = Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = mode)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                inks.forEachIndexed { index, color ->
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(color)
                            .border(if (color == ink && !erasing) 3.dp else 1.dp, Color(0xFF00E5D0), CircleShape)
                            .semantics { contentDescription = "Warna gambar ${index + 1}" }
                            .clickable {
                                ink = color
                                erasing = false
                            },
                    )
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, width) in nibs) StudioActionPill(label, nib == width) { nib = width }
                StudioActionPill("Penghapus", erasing) { erasing = !erasing }
                StudioActionPill("Urungkan garis", false) { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }
            }
        }
    }
}
