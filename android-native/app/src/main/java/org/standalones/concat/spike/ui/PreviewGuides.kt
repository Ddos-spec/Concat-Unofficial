package org.standalones.concat.spike

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What the preview draws over the picture. It is a way of looking: never saved, never exported. */
internal enum class Guides(val label: String, val description: String) {
    OFF("Panduan", ""),
    ZONES("Panduan\naktif", "Panduan area aman"),
    RULERS("Panduan\npenggaris", "Panduan area aman dan penggaris");

    fun next() = entries[(ordinal + 1) % entries.size]
}

/**
 * Where words stay readable, as the desktop draws it: a tall frame keeps clear of what a phone's
 * feed lays over it (name and caption at the foot, buttons down the right), a wide one of the
 * broadcast title margin.
 */
internal fun safeZone(width: Float, height: Float): Rect =
    if (height > width) {
        Rect(Offset(width * 0.04f, height * 0.1f), Size(width * 0.82f, height * 0.7f))
    } else {
        Rect(Offset(width * 0.035f, height * 0.035f), Size(width * 0.93f, height * 0.93f))
    }

/** The guides over a preview of a [videoWidth] x [videoHeight] picture. */
@Composable
internal fun PreviewGuides(mode: Guides, videoWidth: Int, videoHeight: Int, modifier: Modifier = Modifier) {
    if (mode == Guides.OFF) return
    Canvas(modifier.semantics { contentDescription = mode.description }) {
        val line = 1.dp.toPx()
        for (third in 1..2) {
            val x = size.width * third / 3
            val y = size.height * third / 3
            drawLine(Color(0x33FFFFFF), Offset(x, 0f), Offset(x, size.height), line)
            drawLine(Color(0x33FFFFFF), Offset(0f, y), Offset(size.width, y), line)
        }
        val zone = safeZone(size.width, size.height)
        drawRect(Color(0xB3FFD60A), zone.topLeft, zone.size, style = Stroke(line))
        if (mode == Guides.RULERS) rulers(videoWidth, videoHeight)
    }
}

/** Ticks every twentieth of the frame, a longer one with its pixel number at each quarter. */
private fun DrawScope.rulers(videoWidth: Int, videoHeight: Int) {
    val band = 12.dp.toPx()
    val line = 1.dp.toPx()
    val shade = Color(0x66000000)
    drawRect(shade, Offset.Zero, Size(size.width, band))
    drawRect(shade, Offset(0f, band), Size(band, size.height - band))
    val paint = Paint().apply {
        isAntiAlias = true
        textSize = 7.dp.toPx()
        color = Color.White.toArgb()
    }
    for (step in 1 until 20) {
        val long = step % 5 == 0
        val length = if (long) band * 0.6f else band * 0.3f
        val x = size.width * step / 20
        val y = size.height * step / 20
        drawLine(Color.White, Offset(x, 0f), Offset(x, length), line)
        drawLine(Color.White, Offset(0f, y), Offset(length, y), line)
        if (long) {
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                canvas.drawText("${(videoWidth * step / 20f).roundToInt()}", x + line * 2, band - line, paint)
                canvas.save()
                canvas.rotate(-90f, band - line, y - line * 2)
                canvas.drawText("${(videoHeight * step / 20f).roundToInt()}", band - line, y - line * 2, paint)
                canvas.restore()
            }
        }
    }
}
