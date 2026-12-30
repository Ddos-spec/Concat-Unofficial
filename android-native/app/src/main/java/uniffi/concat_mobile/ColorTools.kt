package uniffi.concat_mobile

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tone curves, colour wheels and per-hue adjustments. All of a clip's settings are baked into one
 * table of the same shape as a colour look, so the preview and both exporters read the same colours.
 *
 * Curves are text: `m=` (all channels), `r=`, `g=`, `b=` hold five output levels for the inputs
 * 0, 0.25, 0.5, 0.75 and 1; `ws=`, `wm=`, `wh=` hold the x,y of the shadow, middle and highlight
 * wheels. HSL is text too: `band=hue,saturation,lightness`, each -1..1. Parts are split by `;`.
 */
internal object ColorTools {
    const val POINTS = 5
    private const val SIZE = 17
    val channels = listOf("m", "r", "g", "b")
    val wheels = listOf("ws", "wm", "wh")
    val bands = listOf("Merah", "Jingga", "Kuning", "Hijau", "Toska", "Biru", "Ungu", "Magenta")
    val bandHues = floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 280f, 320f)

    private val tables = ConcurrentHashMap<String, ByteArray>()

    fun straight() = FloatArray(POINTS) { it / (POINTS - 1f) }

    private fun parts(text: String): LinkedHashMap<String, List<Float>> {
        val found = LinkedHashMap<String, List<Float>>()
        for (part in text.split(';')) {
            val name = part.substringBefore('=', "")
            val values = part.substringAfter('=', "").split(',').mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }
            if (name.isNotEmpty() && values.isNotEmpty()) found[name] = values
        }
        return found
    }

    private fun join(found: Map<String, List<Float>>): String = found.entries.joinToString(";") { (name, values) ->
        "$name=" + values.joinToString(",") { String.format(Locale.US, "%.3f", it) }
    }

    fun curve(text: String, channel: String): FloatArray =
        parts(text)[channel]?.takeIf { it.size == POINTS }?.toFloatArray() ?: straight()

    fun withCurve(text: String, channel: String, points: FloatArray): String {
        val found = parts(text)
        val clean = points.map { it.coerceIn(0f, 1f) }
        if (clean.size != POINTS || clean.indices.all { abs(clean[it] - it / (POINTS - 1f)) < 0.002f }) {
            found.remove(channel)
        } else {
            found[channel] = clean
        }
        return join(found)
    }

    fun wheel(text: String, name: String): Pair<Float, Float> =
        parts(text)[name]?.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: (0f to 0f)

    fun withWheel(text: String, name: String, x: Float, y: Float): String {
        val found = parts(text)
        // The pad is round: a finger past its rim stays on the rim.
        val long = hypot(x, y)
        val scale = if (long > 1f) 1f / long else 1f
        if (long < 0.02f) found.remove(name) else found[name] = listOf(x * scale, y * scale)
        return join(found)
    }

    /** Hue, saturation and lightness of one band of [bands]. */
    fun band(text: String, index: Int): FloatArray =
        parts(text)["$index"]?.takeIf { it.size == 3 }?.toFloatArray() ?: FloatArray(3)

    fun withBand(text: String, index: Int, hue: Float, saturation: Float, lightness: Float): String {
        val found = parts(text)
        val values = listOf(hue, saturation, lightness).map { it.coerceIn(-1f, 1f) }
        if (values.all { abs(it) < 0.01f }) found.remove("$index") else found["$index"] = values
        return join(found)
    }

    /** A smooth curve through the five points that never overshoots between two of them. */
    fun curveValue(points: FloatArray, x: Float): Float {
        val step = 1f / (POINTS - 1)
        val at = x.coerceIn(0f, 1f)
        val i = (at / step).toInt().coerceIn(0, POINTS - 2)
        fun slope(k: Int) = (points[k + 1] - points[k]) / step
        fun tangent(k: Int): Float {
            if (k == 0) return slope(0)
            if (k == POINTS - 1) return slope(POINTS - 2)
            val before = slope(k - 1)
            val after = slope(k)
            if (before * after <= 0f) return 0f
            val mean = (before + after) / 2f
            val limit = 3f * min(abs(before), abs(after))
            return mean.coerceIn(-limit, limit)
        }
        val t = (at - i * step) / step
        val t2 = t * t
        val t3 = t2 * t
        return ((2 * t3 - 3 * t2 + 1) * points[i] + (t3 - 2 * t2 + t) * step * tangent(i) +
            (-2 * t3 + 3 * t2) * points[i + 1] + (t3 - t2) * step * tangent(i + 1)).coerceIn(0f, 1f)
    }

    /** The colour push of a wheel position, per channel; it adds no brightness. */
    private fun push(x: Float, y: Float): FloatArray {
        val amount = min(1f, hypot(x, y))
        if (amount <= 0f) return FloatArray(3)
        val hue = ((Math.toDegrees(atan2(y.toDouble(), x.toDouble())) + 360.0) % 360.0).toFloat()
        val rgb = hslToRgb(hue, 1f, 0.5f)
        val grey = 0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2]
        return FloatArray(3) { (rgb[it] - grey) * amount }
    }

    private fun hslToRgb(hue: Float, saturation: Float, lightness: Float): FloatArray {
        val chroma = (1f - abs(2f * lightness - 1f)) * saturation
        val sector = (((hue % 360f) + 360f) % 360f) / 60f
        val second = chroma * (1f - abs(sector % 2f - 1f))
        val (r, g, b) = when (sector.toInt()) {
            0 -> Triple(chroma, second, 0f)
            1 -> Triple(second, chroma, 0f)
            2 -> Triple(0f, chroma, second)
            3 -> Triple(0f, second, chroma)
            4 -> Triple(second, 0f, chroma)
            else -> Triple(chroma, 0f, second)
        }
        val base = lightness - chroma / 2f
        return floatArrayOf(r + base, g + base, b + base)
    }

    private class Settings(curvesText: String, hslText: String) {
        private val curveParts = parts(curvesText)
        val curves = channels.map { name -> curveParts[name]?.takeIf { it.size == POINTS }?.toFloatArray() }
        val pushes = wheels.map { name ->
            curveParts[name]?.takeIf { it.size == 2 }?.let { push(it[0], it[1]) }
        }
        val bandValues: List<FloatArray> = bands.indices.map { band(hslText, it) }
        val plainCurves = curves.all { it == null }
        val plainWheels = pushes.all { it == null }
        val plainBands = bandValues.all { values -> values.all { it == 0f } }
        val identity get() = plainCurves && plainWheels && plainBands
    }

    /** Grades one 0..1 pixel in [rgb]: curves first, then the wheels, then the hue bands. */
    private fun grade(settings: Settings, rgb: FloatArray) {
        for (c in 0..2) {
            settings.curves[0]?.let { rgb[c] = curveValue(it, rgb[c]) }
            settings.curves[c + 1]?.let { rgb[c] = curveValue(it, rgb[c]) }
        }
        if (!settings.plainWheels) {
            val lum = (0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2]).coerceIn(0f, 1f)
            val weights = floatArrayOf((1f - lum) * (1f - lum), 4f * lum * (1f - lum), lum * lum)
            for (w in 0..2) {
                val push = settings.pushes[w] ?: continue
                for (c in 0..2) rgb[c] = (rgb[c] + push[c] * weights[w] * 0.35f).coerceIn(0f, 1f)
            }
        }
        if (!settings.plainBands) adjustHue(settings.bandValues, rgb)
    }

    private fun adjustHue(values: List<FloatArray>, rgb: FloatArray) {
        val high = max(rgb[0], max(rgb[1], rgb[2]))
        val low = min(rgb[0], min(rgb[1], rgb[2]))
        val chroma = high - low
        // Greys have no hue, so no band may move them.
        if (chroma < 0.0001f) return
        val lightness = (high + low) / 2f
        val saturation = (chroma / (1f - abs(2f * lightness - 1f))).coerceIn(0f, 1f)
        var hue = 60f * when (high) {
            rgb[0] -> (rgb[1] - rgb[2]) / chroma
            rgb[1] -> (rgb[2] - rgb[0]) / chroma + 2f
            else -> (rgb[0] - rgb[1]) / chroma + 4f
        }
        if (hue < 0f) hue += 360f
        // The two bands around this hue share it in proportion to how near each is.
        val below = bandHues.indices.last { bandHues[it] <= hue }
        val above = (below + 1) % bandHues.size
        val span = ((bandHues[above] - bandHues[below]) + 360f) % 360f
        val share = ((hue - bandHues[below]) / span).coerceIn(0f, 1f)
        fun mixed(i: Int) = values[below][i] * (1f - share) + values[above][i] * share
        val out = hslToRgb(
            hue + mixed(0) * 30f,
            (saturation * (1f + mixed(1))).coerceIn(0f, 1f),
            (lightness + mixed(2) * 0.25f * saturation).coerceIn(0f, 1f),
        )
        for (c in 0..2) rgb[c] = out[c].coerceIn(0f, 1f)
    }

    /** The baked table (red fastest, as [PackArt] reads it), or null when nothing is changed. */
    fun table(curves: String, hsl: String): ByteArray? {
        if (curves.isEmpty() && hsl.isEmpty()) return null
        val key = "$curves|$hsl"
        tables[key]?.let { return it }
        val settings = Settings(curves, hsl)
        if (settings.identity) return null
        val out = ByteArray(SIZE * SIZE * SIZE * 3)
        val rgb = FloatArray(3)
        var at = 0
        for (b in 0 until SIZE) for (g in 0 until SIZE) for (r in 0 until SIZE) {
            rgb[0] = r / (SIZE - 1f)
            rgb[1] = g / (SIZE - 1f)
            rgb[2] = b / (SIZE - 1f)
            grade(settings, rgb)
            for (c in 0..2) out[at++] = (rgb[c] * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
        // A dragged curve makes a new table at every step; do not keep them all.
        if (tables.size >= 24) tables.clear()
        tables[key] = out
        return out
    }

    /**
     * Curves that move the tones of [from] onto those of [to], channel by channel. Both are ARGB
     * pixels of a frame.
     */
    fun matchCurves(from: IntArray, to: IntArray): String {
        if (from.isEmpty() || to.isEmpty()) return ""
        var text = ""
        for ((index, name) in listOf("r", "g", "b").withIndex()) {
            val shift = 16 - 8 * index
            fun sorted(pixels: IntArray) = IntArray(pixels.size) { (pixels[it] shr shift) and 255 }.also { it.sort() }
            val source = sorted(from)
            val target = sorted(to)
            val shares = doubleArrayOf(0.02, 0.25, 0.5, 0.75, 0.98)
            val knots = ArrayList<Pair<Float, Float>>()
            knots.add(0f to 0f)
            for (share in shares) {
                val x = source[(share * (source.size - 1)).toInt()] / 255f
                val y = target[(share * (target.size - 1)).toInt()] / 255f
                if (x > knots.last().first + 0.004f && x < 0.996f) knots.add(x to max(y, knots.last().second))
            }
            knots.add(1f to max(1f, knots.last().second))
            val points = FloatArray(POINTS) { i ->
                val x = i / (POINTS - 1f)
                val after = knots.indexOfFirst { it.first >= x }.coerceAtLeast(1)
                val (x0, y0) = knots[after - 1]
                val (x1, y1) = knots[after]
                if (x1 <= x0) y1 else y0 + (y1 - y0) * ((x - x0) / (x1 - x0))
            }
            text = withCurve(text, name, points)
        }
        return text
    }
}
