package uniffi.concat_mobile

import kotlin.math.log2

/**
 * One-tap correction measured from a frame: exposure, contrast, colour cast and a little
 * sharpness, written into the clip's ordinary sliders so that they can be tuned or reset. It
 * does not add resolution.
 */
internal object AutoEnhance {
    fun apply(clip: ClipView, pixels: IntArray): ClipView {
        if (pixels.isEmpty()) return clip
        val luma = FloatArray(pixels.size)
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var chroma = 0.0
        for (i in pixels.indices) {
            val r = (pixels[i] shr 16 and 255) / 255f
            val g = (pixels[i] shr 8 and 255) / 255f
            val b = (pixels[i] and 255) / 255f
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
            red += r
            green += g
            blue += b
            chroma += maxOf(r, g, b) - minOf(r, g, b)
        }
        luma.sort()
        fun at(share: Double) = luma[(share * (luma.size - 1)).toInt()]
        val dark = at(0.02)
        val middle = at(0.5)
        val bright = at(0.98)
        val n = pixels.size
        // Half of a colour cast is taken out; a scene that is meant to be one colour keeps most of it.
        val warmer = ((blue - red) / n * 2.5).toFloat().coerceIn(-0.3f, 0.3f)
        val cast = ((green - (red + blue) / 2.0) / n * 3.3).toFloat().coerceIn(-0.3f, 0.3f)
        return clip.copy(
            exposure = (log2(0.46f / middle.coerceAtLeast(0.05f)) * 0.6f).coerceIn(-0.5f, 0.8f),
            contrast = ((0.8f - (bright - dark)) * 0.5f).coerceIn(0f, 0.3f),
            saturation = if (chroma / n < 0.14) 14f else 6f,
            temperature = warmer,
            tint = cast,
            shadows = if (dark < 0.04f && middle < 0.35f) 0.3f else 0f,
            highlights = if (bright > 0.96f && middle > 0.6f) -0.3f else 0f,
            sharpen = 0.35f,
        )
    }
}
