package uniffi.concat_mobile

import org.jcodec.common.model.Picture
import kotlin.math.roundToInt
import kotlin.math.sin

/** Spatial treatments for the software compositor's packed, signed RGB frames. */
internal object SoftwareEffects {
    fun apply(picture: Picture, effects: List<String>, time: Double) {
        fun strengthOf(name: String): Double =
            effects.firstOrNull { EffectStrength.name(it).equals(name, true) }?.let { EffectStrength.of(it).toDouble() } ?: 0.0
        val halo = strengthOf("Halo Blur")
        val bloom = strengthOf("Bloom Pulse")
        val neon = strengthOf("Neon Glow")
        val retro = strengthOf("Retro DV")
        val smooth = effects.firstOrNull {
            it.contains("Skin Smooth", true) || it.startsWith("SkinSmooth:", true)
        }
        if (halo == 0.0 && bloom == 0.0 && neon == 0.0 && retro == 0.0 && smooth == null) return
        val width = picture.width
        val height = picture.height
        if (width < 2 || height < 2) return
        val pixels = picture.getPlaneData(0)
        val source = IntArray(width * height * 3) { pixels[it].toInt() + 128 }
        val temp = IntArray(source.size)
        val blurred = IntArray(source.size)
        // A separable box blur has constant work per pixel, independent of radius.
        val radius = (minOf(width, height) / 180).coerceIn(1, 8)
        for (y in 0 until height) for (c in 0..2) {
            var sum = 0
            for (dx in -radius..radius) sum += source[(y * width + dx.coerceIn(0, width - 1)) * 3 + c]
            for (x in 0 until width) {
                temp[(y * width + x) * 3 + c] = sum / (2 * radius + 1)
                sum -= source[(y * width + (x - radius).coerceIn(0, width - 1)) * 3 + c]
                sum += source[(y * width + (x + radius + 1).coerceIn(0, width - 1)) * 3 + c]
            }
        }
        for (x in 0 until width) for (c in 0..2) {
            var sum = 0
            for (dy in -radius..radius) sum += temp[(dy.coerceIn(0, height - 1) * width + x) * 3 + c]
            for (y in 0 until height) {
                blurred[(y * width + x) * 3 + c] = sum / (2 * radius + 1)
                sum -= temp[((y - radius).coerceIn(0, height - 1) * width + x) * 3 + c]
                sum += temp[((y + radius + 1).coerceIn(0, height - 1) * width + x) * 3 + c]
            }
        }
        val skinStrength = if (smooth == null) 0.0 else
            (smooth.substringAfter(':', "65").toDoubleOrNull() ?: 65.0).coerceIn(0.0, 100.0) / 100.0
        val pulse = 0.25 + 0.15 * (0.5 + 0.5 * sin(time * 3.0))
        for (i in 0 until width * height) {
            val p = i * 3
            val r = source[p]; val g = source[p + 1]; val b = source[p + 2]
            val skin = r > 60 && r > g && g > b && r - b > 12 && r - g > 4
            val light = (r * 0.299 + g * 0.587 + b * 0.114) / 255.0
            for (c in 0..2) {
                var value = source[p + c].toDouble()
                if (skin && skinStrength > 0) value += (blurred[p + c] - value) * skinStrength * 0.65
                if (halo > 0) value += (blurred[p + c] - value) * 0.5 * halo
                if (bloom > 0) value += blurred[p + c] * pulse * ((light - 0.45) / 0.55).coerceIn(0.0, 1.0) * bloom
                if (neon > 0) {
                    val edge = kotlin.math.abs(source[p + c] - blurred[p + c]).toDouble()
                    val color = when (c) { 0 -> 0.85; 1 -> 0.35; else -> 1.0 }
                    value += (edge * color * 0.65 + blurred[p + c] * color * light * 0.12) * neon
                }
                if (retro > 0 && (i / width) % 3 == 0) value *= 1.0 - 0.12 * retro
                pixels[p + c] = (value.roundToInt().coerceIn(0, 255) - 128).toByte()
            }
        }
    }
}
