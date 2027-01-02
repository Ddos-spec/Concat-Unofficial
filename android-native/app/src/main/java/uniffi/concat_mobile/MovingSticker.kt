package uniffi.concat_mobile

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's own animated stickers, drawn in a 64 by 64 box for the moment [seconds] after they
 * appear. The preview and both exporters call the same drawing, so they cannot differ.
 */
internal object MovingSticker {
    private const val INK = 0xFF13202D.toInt()
    private const val PAPER = 0xFFF4F5EB.toInt()
    private val palette = intArrayOf(
        0xFFFFC64A.toInt(), 0xFF40E0C4.toInt(), 0xFFFF7268.toInt(), 0xFFB7ABFF.toInt(), 0xFF93EFA6.toInt(),
    )

    fun draw(canvas: Canvas, paint: Paint, asset: StickerAsset, seconds: Double) {
        val t = seconds.coerceAtLeast(0.0)
        when (asset) {
            StickerAsset.BURST -> burst(canvas, paint, t)
            StickerAsset.CONFETTI -> confetti(canvas, paint, t)
            StickerAsset.BEAT -> beat(canvas, paint, asset.fill, t)
            StickerAsset.RECORD -> record(canvas, paint, asset.fill, t)
            StickerAsset.RIPPLE -> ripple(canvas, paint, asset.fill, t)
            StickerAsset.SUN -> sun(canvas, paint, asset.fill, t)
            StickerAsset.BOUNCE -> bounce(canvas, paint, asset.fill, t)
            StickerAsset.TWINKLE -> twinkle(canvas, paint, asset.fill, t)
            else -> Unit
        }
    }

    /** A dark edge first, so that the shape reads over any picture. */
    private fun inked(canvas: Canvas, paint: Paint, path: Path, color: Int) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = INK
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun burst(canvas: Canvas, paint: Paint, t: Double) {
        val reach = ((t / 1.2) % 1.0).toFloat()
        paint.style = Paint.Style.STROKE
        for (i in 0 until 12) {
            val angle = i * PI / 6.0
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            val far = 6f + 24f * reach
            val near = far * (0.35f + 0.4f * reach)
            paint.color = palette[i % palette.size]
            paint.alpha = ((1f - reach * 0.8f) * 255).toInt()
            paint.strokeWidth = 3f
            canvas.drawLine(32f + x * near, 32f + y * near, 32f + x * far, 32f + y * far, paint)
        }
        paint.alpha = 255
    }

    private fun confetti(canvas: Canvas, paint: Paint, t: Double) {
        paint.style = Paint.Style.FILL
        for (i in 0 until 18) {
            val x = ((i * 37) % 58) + 3f
            val y = (((i * 23) % 64) + t * 22.0 * (1 + i % 3)).rem(64.0).toFloat()
            paint.color = palette[i % palette.size]
            val save = canvas.save()
            canvas.rotate(((t * 180.0 + i * 40.0) % 360.0).toFloat(), x, y)
            canvas.drawRect(x - 3f, y - 1.6f, x + 3f, y + 1.6f, paint)
            canvas.restoreToCount(save)
        }
    }

    private fun heart(): Path = Path().apply {
        moveTo(32f, 52f)
        cubicTo(27f, 48f, 11f, 36f, 11f, 24f)
        cubicTo(11f, 12f, 26f, 10f, 32f, 21f)
        cubicTo(38f, 10f, 53f, 12f, 53f, 24f)
        cubicTo(53f, 36f, 37f, 48f, 32f, 52f)
        close()
    }

    /** How much larger the heart is [t] seconds in: two quick thumps, then rest. */
    fun thump(t: Double): Float {
        val phase = (t * 1.2) % 1.0
        fun bump(at: Double) = (1.0 - abs(phase - at) / 0.1).coerceAtLeast(0.0)
        return (1.0 + 0.16 * bump(0.1) + 0.12 * bump(0.34)).toFloat()
    }

    private fun beat(canvas: Canvas, paint: Paint, fill: Int, t: Double) {
        val save = canvas.save()
        val by = thump(t)
        canvas.scale(by, by, 32f, 31f)
        inked(canvas, paint, heart(), fill)
        canvas.restoreToCount(save)
    }

    private fun record(canvas: Canvas, paint: Paint, fill: Int, t: Double) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        paint.color = INK
        canvas.drawCircle(32f, 32f, 23f, paint)
        paint.strokeWidth = 4f
        paint.color = PAPER
        canvas.drawCircle(32f, 32f, 23f, paint)
        if (t % 1.0 < 0.6) {
            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawCircle(32f, 32f, 14f, paint)
        }
    }

    private fun ripple(canvas: Canvas, paint: Paint, fill: Int, t: Double) {
        paint.style = Paint.Style.STROKE
        for (i in 0 until 3) {
            val grown = ((t * 0.8 + i / 3.0) % 1.0).toFloat()
            val fade = ((1f - grown) * 255).toInt()
            paint.strokeWidth = 5f
            paint.color = INK
            paint.alpha = fade / 2
            canvas.drawCircle(32f, 32f, 3f + 26f * grown, paint)
            paint.strokeWidth = 3f
            paint.color = fill
            paint.alpha = fade
            canvas.drawCircle(32f, 32f, 3f + 26f * grown, paint)
        }
        paint.alpha = 255
    }

    private fun sun(canvas: Canvas, paint: Paint, fill: Int, t: Double) {
        val rays = Path()
        for (i in 0 until 20) {
            val angle = i * PI / 10.0 + t * PI / 4.0
            val radius = if (i % 2 == 0) 29.0 else 18.0
            val x = 32f + (cos(angle) * radius).toFloat()
            val y = 32f + (sin(angle) * radius).toFloat()
            if (i == 0) rays.moveTo(x, y) else rays.lineTo(x, y)
        }
        rays.close()
        inked(canvas, paint, rays, fill)
        paint.style = Paint.Style.FILL
        paint.color = PAPER
        canvas.drawCircle(32f, 32f, 11f, paint)
    }

    private fun bounce(canvas: Canvas, paint: Paint, fill: Int, t: Double) {
        val drop = (14.0 * abs(sin(t * PI * 1.6))).toFloat()
        val arrow = Path().apply {
            moveTo(23f, 6f); lineTo(41f, 6f); lineTo(41f, 26f); lineTo(53f, 26f)
            lineTo(32f, 46f); lineTo(11f, 26f); lineTo(23f, 26f); close()
            offset(0f, drop)
        }
        inked(canvas, paint, arrow, fill)
        // The ground it nearly touches.
        paint.style = Paint.Style.FILL
        paint.color = INK
        paint.alpha = (60 + drop * 8).toInt().coerceAtMost(180)
        canvas.drawOval(RectF(32f - 8f - drop / 2f, 60f, 32f + 8f + drop / 2f, 63f), paint)
        paint.alpha = 255
    }

    private fun twinkle(canvas: Canvas, paint: Paint, fill: Int, t: Double) {
        val places = floatArrayOf(22f, 24f, 14f, 46f, 16f, 9f, 40f, 48f, 12f, 13f, 50f, 7f)
        for (i in 0 until 4) {
            val x = places[i * 3]
            val y = places[i * 3 + 1]
            val size = places[i * 3 + 2] * (0.55f + 0.45f * sin(2.0 * PI * t * 1.3 + i * 1.7).toFloat())
            val star = Path().apply {
                moveTo(x, y - size)
                quadTo(x, y, x + size, y)
                quadTo(x, y, x, y + size)
                quadTo(x, y, x - size, y)
                quadTo(x, y, x, y - size)
                close()
            }
            inked(canvas, paint, star, fill)
        }
    }
}
