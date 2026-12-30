package org.standalones.concat.spike

import kotlin.math.abs
import kotlin.math.log2
import uniffi.concat_mobile.ClipView

/** Slider values that even out a picture's light and colour cast. */
internal object AutoColor {
    data class Suggestion(
        val exposure: Float,
        val contrast: Float,
        val temperature: Float,
        val tint: Float,
        val saturation: Float,
    ) {
        /** [clip] with these values; its other adjustments stay. */
        fun applyTo(clip: ClipView): ClipView = clip.copy(
            brightness = 0f,
            exposure = exposure,
            contrast = contrast,
            temperature = temperature,
            tint = tint,
            saturation = saturation,
        )
    }

    /** Read [pixels], packed as 0xAARRGGBB, of the picture as it was shot. */
    fun suggest(pixels: IntArray): Suggestion {
        require(pixels.isNotEmpty()) { "Gambar kosong." }
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var chroma = 0.0
        val light = IntArray(256)
        for (pixel in pixels) {
            val r = (pixel shr 16) and 255
            val g = (pixel shr 8) and 255
            val b = pixel and 255
            red += r
            green += g
            blue += b
            chroma += maxOf(r, g, b) - minOf(r, g, b)
            light[(299 * r + 587 * g + 114 * b) / 1000]++
        }
        val count = pixels.size.toDouble()
        red /= count * 255.0
        green /= count * 255.0
        blue /= count * 255.0
        chroma /= count * 255.0

        fun level(share: Double): Double {
            var seen = 0
            val wanted = share * pixels.size
            for (value in light.indices) {
                seen += light[value]
                if (seen >= wanted) return value / 255.0
            }
            return 1.0
        }
        val mean = 0.299 * red + 0.587 * green + 0.114 * blue
        val range = level(0.98) - level(0.02)
        // Each correction goes only part of the way, so that a night stays a night.
        val exposure = (log2(0.46 / mean.coerceAtLeast(0.05)) * 0.6).coerceIn(-0.6, 0.8)
        val contrast = ((0.8 - range) * 0.4).coerceIn(0.0, 0.25)
        val temperature = (-(red - blue) * 3.0).coerceIn(-0.5, 0.5)
        val tint = ((green - (red + blue) / 2.0) * 4.0).coerceIn(-0.4, 0.4)
        // A grey picture stays grey; a dull one gets a little colour.
        val saturation = if (chroma > 0.02 && chroma < 0.12) 15.0 else 0.0
        return Suggestion(
            rounded(exposure), rounded(contrast), rounded(temperature), rounded(tint), saturation.toFloat(),
        )
    }

    private fun rounded(value: Double): Float =
        if (abs(value) < 0.02) 0f else (Math.round(value * 100.0) / 100.0).toFloat()
}
