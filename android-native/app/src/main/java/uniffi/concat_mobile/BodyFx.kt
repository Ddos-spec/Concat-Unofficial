package uniffi.concat_mobile

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Effects that follow the people in the picture, drawn from the segmenter's mask. The same pixels
 * come out in the preview and in the export, as both call [apply].
 */
internal object BodyFx {
    /** What a clip's `bodyFx` can hold, with the name the editor shows. */
    val styles: List<Pair<String, String>> = listOf(
        "sorot" to "Sorot",
        "kabur" to "Latar kabur",
        "abu" to "Latar abu",
        "garis" to "Garis tepi",
        "aura" to "Aura",
        "gema" to "Gema",
        "klon" to "Kembaran",
        "sensor" to "Sensor orang",
    )

    fun known(style: String): Boolean = styles.any { it.first == style }

    /** [picture] with [style] round its people. Never call it on the main thread. */
    fun apply(picture: Bitmap, style: String, time: Double): Bitmap {
        val w = picture.width
        val h = picture.height
        val pixels = IntArray(w * h)
        picture.getPixels(pixels, 0, w, 0, 0, w, h)
        val drawn = apply(pixels, w, h, PersonCutout.mask(picture), style, time)
        return Bitmap.createBitmap(drawn, w, h, Bitmap.Config.ARGB_8888)
    }

    /** [pixels] (ARGB, [w] by [h]) with [style] drawn around [person], at [time] seconds. */
    fun apply(pixels: IntArray, w: Int, h: Int, person: PersonMask, style: String, time: Double): IntArray {
        if (!known(style)) return pixels
        val short = min(w, h)
        val kept = FloatArray(w * h) { person.alpha(it % w, it / w, w, h) }
        val far = if (style == "garis" || style == "aura") distances(person) else null
        val blur = if (style == "kabur") shrunk(pixels, w, h, max(2, short / 40)) else null
        val line = max(2f, short * 0.012f)
        val reach = max(4f, short * 0.09f)
        val pulse = 0.8f + 0.2f * sin(time * 4.0).toFloat()
        val block = max(4, short / 30)
        val out = IntArray(pixels.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val own = pixels[i]
                val a = kept[i]
                out[i] = when (style) {
                    "sorot" -> mix(shade(own, 0.25f), own, a)
                    "kabur" -> mix(blur!!.at(x, y), own, a)
                    "abu" -> mix(grey(own), own, a)
                    "garis" -> {
                        val d = away(far!!, person, x, y, w, h)
                        if (d > 0f && d <= line) mix(WHITE, own, a) else own
                    }
                    "aura" -> {
                        val d = away(far!!, person, x, y, w, h)
                        val glow = (1f - d / reach).coerceIn(0f, 1f) * pulse * (1f - a)
                        // From violet at the body to teal at the rim.
                        val color = mix(VIOLET, TEAL, (d / reach).coerceIn(0f, 1f))
                        mix(own, color, glow)
                    }
                    "gema" -> {
                        var seen = own
                        for ((share, weight, tint) in ECHOES) {
                            val from = x - (share * w).roundToInt()
                            if (from !in 0 until w) continue
                            val there = kept[y * w + from]
                            if (there > 0f) seen = mix(seen, mix(pixels[y * w + from], tint, 0.45f), there * weight * (1f - a))
                        }
                        seen
                    }
                    "klon" -> {
                        var seen = own
                        for (side in intArrayOf(-1, 1)) {
                            val from = x - side * (w * 0.3f).roundToInt()
                            if (from !in 0 until w) continue
                            val there = kept[y * w + from]
                            if (there > 0f) seen = mix(seen, pixels[y * w + from], there * (1f - a))
                        }
                        seen
                    }
                    else -> {
                        val bx = min(w - 1, x / block * block + block / 2)
                        val by = min(h - 1, y / block * block + block / 2)
                        mix(own, pixels[by * w + bx], a)
                    }
                }
            }
        }
        return out
    }

    private const val WHITE = -0x1
    private const val VIOLET = 0xFF8B5CF6.toInt()
    private const val TEAL = 0xFF00E5CC.toInt()

    /** Where each echo stands (share of the width), how strong it is, and its colour. */
    private val ECHOES = listOf(
        Triple(-0.22f, 0.35f, VIOLET),
        Triple(0.22f, 0.35f, TEAL),
        Triple(-0.11f, 0.6f, VIOLET),
        Triple(0.11f, 0.6f, TEAL),
    )

    /** [a] towards [b] by [t], keeping [a]'s alpha. */
    private fun mix(a: Int, b: Int, t: Float): Int {
        if (t <= 0f) return a
        if (t >= 1f) return (a and -0x1000000) or (b and 0x00FFFFFF)
        fun channel(shift: Int): Int {
            val from = a shr shift and 255
            return (from + ((b shr shift and 255) - from) * t).roundToInt()
        }
        return (a and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun shade(color: Int, share: Float): Int = mix(color, 0, 1f - share)

    private fun grey(color: Int): Int {
        val lum = ((color shr 16 and 255) * 299 + (color shr 8 and 255) * 587 + (color and 255) * 114) / 1000
        return (color and -0x1000000) or (lum shl 16) or (lum shl 8) or lum
    }

    /** A picture averaged over [step] by [step] squares, read back smoothly. */
    private class Shrunk(val w: Int, val h: Int, val step: Int, val colors: IntArray) {
        fun at(x: Int, y: Int): Int {
            val gx = ((x + 0.5f) / step - 0.5f).coerceIn(0f, w - 1f)
            val gy = ((y + 0.5f) / step - 0.5f).coerceIn(0f, h - 1f)
            val x0 = gx.toInt()
            val y0 = gy.toInt()
            val x1 = min(x0 + 1, w - 1)
            val y1 = min(y0 + 1, h - 1)
            val top = mix(colors[y0 * w + x0], colors[y0 * w + x1], gx - x0)
            val bottom = mix(colors[y1 * w + x0], colors[y1 * w + x1], gx - x0)
            return mix(top, bottom, gy - y0)
        }
    }

    private fun shrunk(pixels: IntArray, w: Int, h: Int, step: Int): Shrunk {
        val sw = (w + step - 1) / step
        val sh = (h + step - 1) / step
        val colors = IntArray(sw * sh)
        for (sy in 0 until sh) {
            for (sx in 0 until sw) {
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (y in sy * step until min(h, (sy + 1) * step)) {
                    for (x in sx * step until min(w, (sx + 1) * step)) {
                        val c = pixels[y * w + x]
                        r += c shr 16 and 255
                        g += c shr 8 and 255
                        b += c and 255
                        n++
                    }
                }
                colors[sy * sw + sx] = -0x1000000 or (r / n shl 16) or (g / n shl 8) or (b / n)
            }
        }
        return Shrunk(sw, sh, step, colors)
    }

    private const val FAR = 1_000_000

    /** For each point of the mask's grid, three times its distance to the nearest person. */
    private fun distances(mask: PersonMask): IntArray {
        val w = mask.width
        val h = mask.height
        val d = IntArray(w * h) { if (mask.confidence[it] >= 0.5f) 0 else FAR }
        fun take(i: Int, x: Int, y: Int, cost: Int) {
            if (x in 0 until w && y in 0 until h) d[i] = min(d[i], d[y * w + x] + cost)
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            take(i, x - 1, y, 3)
            take(i, x, y - 1, 3)
            take(i, x - 1, y - 1, 4)
            take(i, x + 1, y - 1, 4)
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x
            take(i, x + 1, y, 3)
            take(i, x, y + 1, 3)
            take(i, x + 1, y + 1, 4)
            take(i, x - 1, y + 1, 4)
        }
        return d
    }

    /** The distance from the point ([x], [y]) of the picture to the nearest person, in its pixels. */
    private fun away(d: IntArray, mask: PersonMask, x: Int, y: Int, w: Int, h: Int): Float {
        val gx = ((x + 0.5f) * mask.width / w - 0.5f).coerceIn(0f, mask.width - 1f)
        val gy = ((y + 0.5f) * mask.height / h - 0.5f).coerceIn(0f, mask.height - 1f)
        val x0 = gx.toInt()
        val y0 = gy.toInt()
        val x1 = min(x0 + 1, mask.width - 1)
        val y1 = min(y0 + 1, mask.height - 1)
        val tx = gx - x0
        val ty = gy - y0
        val top = d[y0 * mask.width + x0] * (1f - tx) + d[y0 * mask.width + x1] * tx
        val bottom = d[y1 * mask.width + x0] * (1f - tx) + d[y1 * mask.width + x1] * tx
        return (top * (1f - ty) + bottom * ty) / 3f * (w.toFloat() / mask.width + h.toFloat() / mask.height) / 2f
    }
}
