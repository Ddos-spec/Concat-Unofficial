package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.jcodec.common.model.Picture
import kotlin.math.roundToInt

/** Render shaped Android text into the software compositor's signed RGB frame. */
internal object SoftwareText {
    fun apply(picture: Picture, texts: List<TextOverlayItem>, time: Double) {
        val active = texts.mapNotNull { item ->
            val opacity = EditOps.textOpacity(item, time).coerceIn(0.0, 1.0)
            if (opacity <= 0.0 || item.text.isEmpty()) null else item to opacity
        }
        if (active.isEmpty()) return
        val width = picture.width
        val height = picture.height
        if (width < 2 || height < 2) return
        val availableWidth = (width * 0.9f).roundToInt().coerceAtLeast(1)
        val availableHeight = (height * 0.8f).roundToInt().coerceAtLeast(1)
        var size = (height * 0.04f).coerceAtLeast(14f)
        fun layouts(textSize: Float): List<StaticLayout> = active.map { (item, opacity) ->
            val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.textSize = textSize
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                color = item.colorArgb
                alpha = (Color.alpha(item.colorArgb) * opacity).roundToInt().coerceIn(0, 255)
            }
            StaticLayout.Builder.obtain(item.text, 0, item.text.length, paint, availableWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(true)
                .build()
        }
        var layouts = layouts(size)
        while (layouts.sumOf { it.height } > availableHeight && size > 6f) {
            size = (size * 0.85f).coerceAtLeast(6f)
            layouts = layouts(size)
        }
        require(layouts.sumOf { it.height } <= height) { "Teks terlalu panjang untuk ukuran video ini." }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val layoutHeight = layouts.sumOf { it.height }
            var y = (height * 0.9f - layoutHeight).coerceIn(0f, (height - layoutHeight).toFloat())
            val x = (width - availableWidth) / 2f
            for (layout in layouts) {
                canvas.save()
                canvas.translate(x, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height
            }
            val overlay = IntArray(width * height)
            bitmap.getPixels(overlay, 0, width, 0, 0, width, height)
            val rgb = picture.getPlaneData(0)
            for (i in overlay.indices) {
                val pixel = overlay[i]
                val alpha = Color.alpha(pixel)
                if (alpha == 0) continue
                val offset = i * 3
                val inverse = 255 - alpha
                for (channel in 0..2) {
                    val background = rgb[offset + channel].toInt() + 128
                    val foreground = when (channel) { 0 -> Color.red(pixel); 1 -> Color.green(pixel); else -> Color.blue(pixel) }
                    rgb[offset + channel] = (((background * inverse + foreground * alpha + 127) / 255) - 128).toByte()
                }
            }
        } finally {
            bitmap.recycle()
        }
    }
}
