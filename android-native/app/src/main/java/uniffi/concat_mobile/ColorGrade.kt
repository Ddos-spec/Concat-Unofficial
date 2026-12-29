package uniffi.concat_mobile

import kotlin.math.pow
import kotlin.math.sqrt
import org.jcodec.common.model.Picture

/** A named look. [matrix] is a 4x5 colour matrix in android.graphics.ColorMatrix layout. */
internal class FilterLook(val key: String, val label: String, val matrix: FloatArray)

/**
 * Colour matrices for the named filters and the pure maths behind the Adjust sliders.
 * The GPU shader in [GradeShader] mirrors [pixel] line for line; filter thumbnails use the
 * same matrices through android.graphics.ColorMatrixColorFilter.
 */
internal object ColorGrade {
    private val identity = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    private const val LR = 0.299f
    private const val LG = 0.587f
    private const val LB = 0.114f

    private fun look(
        saturation: Float = 1f,
        contrast: Float = 1f,
        red: Float = 1f,
        green: Float = 1f,
        blue: Float = 1f,
        lift: Float = 0f,
        liftRed: Float = 0f,
        liftBlue: Float = 0f,
    ): FloatArray {
        val s = saturation
        val pivot = 127.5f * (1f - contrast)
        fun row(gain: Float, r: Float, g: Float, b: Float, offset: Float) = floatArrayOf(
            r * gain * contrast, g * gain * contrast, b * gain * contrast, 0f, pivot * gain + offset,
        )
        return row(red, LR * (1 - s) + s, LG * (1 - s), LB * (1 - s), lift + liftRed) +
            row(green, LR * (1 - s), LG * (1 - s) + s, LB * (1 - s), lift) +
            row(blue, LR * (1 - s), LG * (1 - s), LB * (1 - s) + s, lift + liftBlue) +
            floatArrayOf(0f, 0f, 0f, 1f, 0f)
    }

    val filters: List<FilterLook> = listOf(
        FilterLook("Hangat", "Hangat", look(red = 1.10f, green = 1.02f, blue = 0.86f)),
        FilterLook("Dingin", "Dingin", look(red = 0.88f, blue = 1.14f)),
        FilterLook("Mono B&W", "Mono B&W", look(saturation = 0f, contrast = 1.05f)),
        FilterLook("Retro", "Retro", look(saturation = 0.85f, contrast = 1.10f, red = 1.08f, blue = 0.88f, lift = 6f)),
        FilterLook("Sinematik", "Sinematik", look(saturation = 0.90f, contrast = 1.14f, liftRed = -6f, liftBlue = 10f)),
        FilterLook("Cerah", "Cerah", look(saturation = 1.18f, lift = 18f)),
        FilterLook("Neon", "Neon", look(saturation = 1.45f, contrast = 1.18f, blue = 1.08f)),
        FilterLook("Kopi", "Kopi", look(saturation = 0.45f, red = 1.14f, green = 1.00f, blue = 0.82f)),
        FilterLook("Senja", "Senja", look(saturation = 1.15f, red = 1.14f, green = 0.96f, blue = 0.90f, liftBlue = 8f)),
        FilterLook("Pastel", "Pastel", look(saturation = 0.78f, contrast = 0.86f, lift = 14f)),
        FilterLook("Rimba", "Rimba", look(saturation = 1.05f, red = 0.92f, green = 1.08f, blue = 0.90f)),
        FilterLook("Pudar", "Pudar", look(saturation = 0.70f, contrast = 0.82f, lift = 20f)),
        FilterLook("Tajam", "Tajam", look(saturation = 1.10f, contrast = 1.28f)),
    )

    private val byKey = filters.associateBy { it.key }

    fun hasFilter(name: String): Boolean = byKey.containsKey(name)

    /** Identity at intensity 0, the full look at 1. Unknown names are identity. */
    fun matrix(name: String, intensity: Float): FloatArray {
        val full = byKey[name]?.matrix ?: return identity.copyOf()
        val t = intensity.coerceIn(0f, 1f)
        return FloatArray(20) { identity[it] + (full[it] - identity[it]) * t }
    }

    data class Params(
        val matrix: FloatArray,
        val exposure: Float,
        val temperature: Float,
        val tint: Float,
        val highlights: Float,
        val shadows: Float,
        val sharpen: Float,
        val vignette: Float,
        val fade: Float,
    ) {
        val isIdentity: Boolean
            get() = matrix.contentEquals(identity) && exposure == 0f && temperature == 0f && tint == 0f &&
                highlights == 0f && shadows == 0f && sharpen == 0f && vignette == 0f && fade == 0f

        override fun equals(other: Any?): Boolean = other is Params && matrix.contentEquals(other.matrix) &&
            values() == other.values()

        override fun hashCode(): Int = 31 * matrix.contentHashCode() + values().hashCode()

        private fun values() = listOf(exposure, temperature, tint, highlights, shadows, sharpen, vignette, fade)
    }

    fun params(clip: ClipView) = Params(
        matrix(clip.filterName, clip.filterIntensity),
        clip.exposure.coerceIn(-1f, 1f),
        clip.temperature.coerceIn(-1f, 1f),
        clip.tint.coerceIn(-1f, 1f),
        clip.highlights.coerceIn(-1f, 1f),
        clip.shadows.coerceIn(-1f, 1f),
        clip.sharpen.coerceIn(0f, 1f),
        clip.vignette.coerceIn(0f, 1f),
        clip.fade.coerceIn(0f, 1f),
    )

    private fun smooth(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Grade one gamma-encoded pixel in [rgb] (0..1) at normalised position u,v. */
    fun pixel(rgb: FloatArray, p: Params, u: Float, v: Float) {
        val m = p.matrix
        val r0 = rgb[0]
        val g0 = rgb[1]
        val b0 = rgb[2]
        var r = m[0] * r0 + m[1] * g0 + m[2] * b0 + m[4] / 255f
        var g = m[5] * r0 + m[6] * g0 + m[7] * b0 + m[9] / 255f
        var b = m[10] * r0 + m[11] * g0 + m[12] * b0 + m[14] / 255f
        val gain = 2f.pow(p.exposure)
        r *= gain; g *= gain; b *= gain
        val lum = (r * LR + g * LG + b * LB).coerceIn(0f, 1f)
        val tone = 0.25f * p.highlights * smooth(0.5f, 1f, lum) + 0.25f * p.shadows * (1f - smooth(0f, 0.5f, lum))
        r += tone; g += tone; b += tone
        r += 0.10f * p.temperature + 0.05f * p.tint
        g -= 0.10f * p.tint
        b += -0.10f * p.temperature + 0.05f * p.tint
        val keep = 1f - 0.25f * p.fade
        val lift = 0.20f * p.fade
        r = r * keep + lift; g = g * keep + lift; b = b * keep + lift
        val dx = u - 0.5f
        val dy = v - 0.5f
        val shade = 1f - p.vignette * smooth(0.25f, 0.75f, sqrt(dx * dx + dy * dy))
        rgb[0] = (r * shade).coerceIn(0f, 1f)
        rgb[1] = (g * shade).coerceIn(0f, 1f)
        rgb[2] = (b * shade).coerceIn(0f, 1f)
    }

    /** Software-exporter counterpart of the shader, on jcodec's signed RGB frames. */
    fun apply(picture: Picture, clip: ClipView) {
        val p = params(clip)
        if (p.isIdentity) return
        val width = picture.width
        val height = picture.height
        val data = picture.getPlaneData(0)
        val source = if (p.sharpen > 0f) data.copyOf() else data
        val rgb = FloatArray(3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 3
                for (c in 0..2) {
                    var value = (source[i + c] + 128) / 255f
                    if (p.sharpen > 0f) {
                        val left = source[(y * width + maxOf(0, x - 1)) * 3 + c]
                        val right = source[(y * width + minOf(width - 1, x + 1)) * 3 + c]
                        val up = source[(maxOf(0, y - 1) * width + x) * 3 + c]
                        val down = source[(minOf(height - 1, y + 1) * width + x) * 3 + c]
                        val around = (left + right + up + down + 512) / (4f * 255f)
                        value = (value + (value - around) * 1.5f * p.sharpen).coerceIn(0f, 1f)
                    }
                    rgb[c] = value
                }
                pixel(rgb, p, (x + 0.5f) / width, (y + 0.5f) / height)
                for (c in 0..2) data[i + c] = ((rgb[c] * 255f + 0.5f).toInt().coerceIn(0, 255) - 128).toByte()
            }
        }
    }
}
