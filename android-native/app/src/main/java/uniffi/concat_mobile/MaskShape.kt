package uniffi.concat_mobile

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A mask that can be moved, sized, turned, softened and turned inside out. [x] and [y] are its
 * centre as shares of the picture, [size] its width as a share of the shorter side, [feather] the
 * width of its soft edge as a share of the same side. It is kept in [ClipView.mask] as text.
 */
internal data class MaskShape(
    val kind: String,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.6f,
    val turn: Float = 0f,
    val feather: Float = 0.02f,
    val invert: Boolean = false,
) {
    /** The number the shader knows the shape by. */
    val code: Int get() = KINDS.keys.indexOf(kind) + 1

    fun encode(): String = String.format(
        Locale.US, "%s%s,%.3f,%.3f,%.3f,%.1f,%.3f,%d", PREFIX, kind, x, y, size, turn, feather, if (invert) 1 else 0,
    )

    /**
     * How much of the pixel at ([px], [py]) of a [width] x [height] picture is kept, 0..1. The
     * same sums as the fragment shader in [GlShaderEffects].
     */
    fun coverage(px: Float, py: Float, width: Int, height: Int): Float {
        val dx = px - x * width
        val dy = py - y * height
        val angle = turn * (PI.toFloat() / 180f)
        val c = cos(angle)
        val s = sin(angle)
        val u = dx * c + dy * s
        val v = -dx * s + dy * c
        val side = min(width, height).toFloat()
        val r = size * side * 0.5f
        val inside = when (kind) {
            "linear" -> -v
            "mirror" -> r - abs(v)
            "circle" -> r - hypot(u, v)
            "rect" -> r - max(abs(u), abs(v))
            "heart" -> heart(u, v, r)
            else -> star(u, v, r)
        }
        val kept = (inside / max(1.5f, feather * side) + 0.5f).coerceIn(0f, 1f)
        return if (invert) 1f - kept else kept
    }

    private fun heart(u: Float, v: Float, r: Float): Float {
        val scale = r * 0.87f
        val hx = u / scale
        val hy = -v / scale + 0.1f
        val b = hx * hx + hy * hy - 1f
        val f = b * b * b - hx * hx * hy * hy * hy
        val gx = 6f * hx * b * b - 2f * hx * hy * hy * hy
        val gy = 6f * hy * b * b - 3f * hx * hx * hy * hy
        return -f / max(hypot(gx, gy), 0.0001f) * scale
    }

    private fun star(u: Float, v: Float, r: Float): Float {
        val sector = 2f * PI.toFloat() / 5f
        // The angle from straight up, folded onto one half of one arm.
        val folded = abs((atan2(u, -v) + 0.5f * sector).mod(sector) - 0.5f * sector)
        val length = hypot(u, v)
        val px = length * cos(folded)
        val py = length * sin(folded)
        val ex = (0.809017f * 0.45f - 1f) * r
        val ey = 0.587785f * 0.45f * r
        return (ex * py - ey * (px - r)) / max(hypot(ex, ey), 0.0001f)
    }

    companion object {
        private const val PREFIX = "bentuk:"

        /** The shapes in menu order, by the names the editor shows. */
        val KINDS: Map<String, String> = linkedMapOf(
            "linear" to "Garis", "mirror" to "Cermin", "circle" to "Bulat",
            "rect" to "Kotak", "heart" to "Hati", "star" to "Bintang",
        )

        fun parse(mask: String): MaskShape? {
            if (!mask.startsWith(PREFIX)) return null
            val parts = mask.removePrefix(PREFIX).split(',')
            if (parts.size != 7 || parts[0] !in KINDS) return null
            val n = parts.subList(1, 6).map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return null }
            return MaskShape(
                parts[0], n[0].coerceIn(0f, 1f), n[1].coerceIn(0f, 1f), n[2].coerceIn(0.05f, 2f),
                n[3].coerceIn(-180f, 180f), n[4].coerceIn(0f, 0.5f), parts[6] == "1",
            )
        }
    }
}
