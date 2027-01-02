package uniffi.concat_mobile

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/** [moving] stickers are drawn afresh for every moment; the others are one shape. */
internal enum class StickerAsset(val key: String, val title: String, val fill: Int, val moving: Boolean = false) {
    STAR("star", "Bintang", 0xFFFFC64A.toInt()),
    ARROW("arrow", "Panah", 0xFF40E0C4.toInt()),
    PIN("pin", "Lokasi", 0xFFFF7268.toInt()),
    HEART("heart", "Hati", 0xFFFF86AC.toInt()),
    SPARK("spark", "Kilat", 0xFFB7ABFF.toInt()),
    CHECK("check", "Centang", 0xFF93EFA6.toInt()),
    BURST("burst", "Kembang api", 0xFFFFC64A.toInt(), true),
    CONFETTI("confetti", "Konfeti", 0xFF40E0C4.toInt(), true),
    BEAT("beat", "Detak hati", 0xFFFF5C85.toInt(), true),
    RECORD("record", "Merekam", 0xFFFF4438.toInt(), true),
    RIPPLE("ripple", "Riak air", 0xFF7FD8FF.toInt(), true),
    SUN("sun", "Matahari", 0xFFFFB02E.toInt(), true),
    BOUNCE("bounce", "Panah pantul", 0xFFFFE14D.toInt(), true),
    TWINKLE("twinkle", "Kelap-kelip", 0xFFFFF3B0.toInt(), true),
}

/** Only the original vector data is bundled. Drafts keep a stable asset key and placement. */
internal data class StickerPlacement(
    val asset: StickerAsset,
    val x: Float = 0.5f,
    val y: Float = 0.38f,
    val scale: Float = 0.26f,
    /** A pack picture's key, drawn in place of [asset]. */
    val pack: String? = null,
) {
    val title: String get() = pack?.let { PackArt.sticker(it)?.label } ?: asset.title

    fun encode(): String = "Sticker:${pack ?: asset.key}:$x:$y:$scale"

    companion object {
        fun decode(preset: String): StickerPlacement? {
            if (!preset.startsWith("Sticker:")) return null
            val fields = preset.split(':', limit = 5)
            if (fields.size != 5) return null
            val pack = fields[1].takeIf { it.startsWith(PackArt.STICKER_PREFIX) }
            val asset = if (pack != null) {
                StickerAsset.STAR
            } else {
                StickerAsset.entries.firstOrNull { it.key == fields[1] } ?: return null
            }
            val x = fields[2].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            val y = fields[3].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            val scale = fields[4].toFloatOrNull()?.takeIf { it in 0.1f..0.65f } ?: return null
            return StickerPlacement(asset, x, y, scale, pack)
        }
    }
}

internal val TextOverlayItem.stickerPlacement: StickerPlacement?
    get() = StickerPlacement.decode(stylePreset)
        ?: if (stylePreset == "Stiker") StickerAsset.entries.firstOrNull { it.title == text }?.let { StickerPlacement(it) } else null

internal object StickerAssets {
    private val paths: Map<StickerAsset, Path> by lazy {
        StickerAsset.entries.filterNot { it.moving }.associateWith { asset ->
            Path().apply {
                when (asset) {
                    StickerAsset.STAR -> {
                        repeat(10) { i ->
                            val angle = i * Math.PI / 5 - Math.PI / 2
                            val radius = if (i % 2 == 0) 28 else 13
                            val x = 32f + (cos(angle) * radius).toFloat()
                            val y = 33f + (sin(angle) * radius).toFloat()
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }
                    StickerAsset.ARROW -> {
                        moveTo(6f, 23f); lineTo(33f, 23f); lineTo(33f, 10f)
                        lineTo(59f, 32f); lineTo(33f, 54f); lineTo(33f, 41f); lineTo(6f, 41f)
                        close()
                    }
                    StickerAsset.PIN -> {
                        moveTo(32f, 58f)
                        cubicTo(27f, 48f, 12f, 36f, 12f, 26f)
                        cubicTo(12f, 15f, 21f, 6f, 32f, 6f)
                        cubicTo(43f, 6f, 52f, 15f, 52f, 26f)
                        cubicTo(52f, 36f, 37f, 48f, 32f, 58f)
                        close()
                        fillType = Path.FillType.EVEN_ODD
                        addCircle(32f, 25f, 7f, Path.Direction.CW)
                    }
                    StickerAsset.HEART -> {
                        moveTo(32f, 57f)
                        cubicTo(26f, 52f, 6f, 38f, 6f, 23f)
                        cubicTo(6f, 8f, 24f, 4f, 32f, 18f)
                        cubicTo(40f, 4f, 58f, 8f, 58f, 23f)
                        cubicTo(58f, 38f, 38f, 52f, 32f, 57f)
                        close()
                    }
                    StickerAsset.SPARK -> {
                        moveTo(34f, 5f); lineTo(9f, 36f); lineTo(28f, 36f)
                        lineTo(24f, 59f); lineTo(55f, 26f); lineTo(37f, 26f)
                        close()
                    }
                    StickerAsset.CHECK -> {
                        moveTo(7f, 33f); lineTo(17f, 23f); lineTo(27f, 33f)
                        lineTo(48f, 12f); lineTo(58f, 22f); lineTo(27f, 53f)
                        close()
                    }
                    else -> Unit // moving stickers are drawn by [MovingSticker]
                }
            }
        }
    }

    /** The pack picture a placement names, else its built-in shape. */
    /** The moment a moving sticker is shown at where nothing plays, as on its button. */
    const val STILL = 0.35

    fun draw(canvas: Canvas, placement: StickerPlacement, centerX: Float, centerY: Float, edge: Float, opacity: Float,
             seconds: Double = STILL) {
        val picture = placement.pack?.let(PackArt::picture)
        if (picture == null) {
            draw(canvas, placement.asset, centerX, centerY, edge, opacity, seconds)
            return
        }
        if (edge <= 0f || opacity <= 0f) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = (opacity.coerceIn(0f, 1f) * 255).toInt()
        val half = edge / 2f
        canvas.drawBitmap(picture, null, RectF(centerX - half, centerY - half, centerX + half, centerY + half), paint)
    }

    fun draw(canvas: Canvas, asset: StickerAsset, centerX: Float, centerY: Float, edge: Float, opacity: Float,
             seconds: Double = STILL) {
        if (edge <= 0f || opacity <= 0f) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val save = canvas.save()
        canvas.translate(centerX - edge / 2f, centerY - edge / 2f)
        canvas.scale(edge / 64f, edge / 64f)
        val alpha = (opacity.coerceIn(0f, 1f) * 255).toInt()
        val layer = canvas.saveLayerAlpha(0f, 0f, 64f, 64f, alpha)
        if (asset.moving) {
            MovingSticker.draw(canvas, paint, asset, seconds)
            canvas.restoreToCount(layer)
            canvas.restoreToCount(save)
            return
        }
        paint.color = 0xFF13202D.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        val path = paths.getValue(asset)
        canvas.drawPath(path, paint)
        paint.color = 0xFFF4F5EB.toInt()
        paint.strokeWidth = 4f
        canvas.drawPath(path, paint)
        paint.color = asset.fill
        paint.style = Paint.Style.FILL
        canvas.drawPath(path, paint)
        canvas.restoreToCount(layer)
        canvas.restoreToCount(save)
    }
}
