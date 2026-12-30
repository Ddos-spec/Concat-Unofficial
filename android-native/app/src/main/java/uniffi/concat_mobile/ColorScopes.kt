package uniffi.concat_mobile

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The colour scopes of one frame, each as ARGB pixels ready to show. Pixels are read as BT.709:
 * how many sit at every level of red, green and blue; how bright each column of the picture is; and
 * which way its colour leans.
 */
object ColorScopes {
    const val HISTOGRAM_WIDTH = 256
    const val HEIGHT = 96
    const val WAVE_WIDTH = 128
    const val VECTOR_SIZE = 96

    class Reading(val histogram: IntArray, val waveform: IntArray, val vector: IntArray)

    private fun luma(r: Int, g: Int, b: Int): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    /** How many of [pixels] hold each level: red, then green, then blue, 256 counts each. */
    fun levels(pixels: IntArray): IntArray {
        val counts = IntArray(768)
        for (pixel in pixels) {
            counts[pixel shr 16 and 255]++
            counts[256 + (pixel shr 8 and 255)]++
            counts[512 + (pixel and 255)]++
        }
        return counts
    }

    private fun histogram(pixels: IntArray): IntArray {
        val counts = levels(pixels)
        // The clipped ends would flatten everything between them, so they do not set the scale.
        var most = 1
        for (channel in 0 until 3) for (level in 1 until 255) most = max(most, counts[channel * 256 + level])
        val image = IntArray(HISTOGRAM_WIDTH * HEIGHT) { 0xFF000000.toInt() }
        for (channel in 0 until 3) {
            val bit = 0xD0 shl (16 - channel * 8)
            for (level in 0 until 256) {
                val tall = (counts[channel * 256 + level].toFloat() / most * HEIGHT).roundToInt().coerceAtMost(HEIGHT)
                for (y in HEIGHT - tall until HEIGHT) image[y * HISTOGRAM_WIDTH + level] = image[y * HISTOGRAM_WIDTH + level] or bit
            }
        }
        return image
    }

    /** A dot's brightness from how many pixels landed on it. */
    private fun shade(count: Int, most: Int): Int = (ln(1f + count) / ln(1f + most) * 255f).roundToInt().coerceIn(0, 255)

    private fun waveform(pixels: IntArray, width: Int): IntArray {
        val counts = IntArray(WAVE_WIDTH * HEIGHT)
        for (i in pixels.indices) {
            val p = pixels[i]
            val x = (i % width) * WAVE_WIDTH / width
            val level = luma(p shr 16 and 255, p shr 8 and 255, p and 255).roundToInt().coerceIn(0, 255)
            counts[(HEIGHT - 1 - level * (HEIGHT - 1) / 255) * WAVE_WIDTH + x]++
        }
        val most = max(counts.max(), 1)
        return IntArray(counts.size) {
            val v = shade(counts[it], most)
            (0xFF shl 24) or ((v * 3 / 4) shl 16) or (v shl 8) or (v * 3 / 4)
        }
    }

    /** Where a colour falls on the vectorscope: blue-difference across, red-difference up. */
    fun vectorPoint(r: Int, g: Int, b: Int): Pair<Int, Int> {
        val y = luma(r, g, b)
        val cb = (b - y) / 1.8556f
        val cr = (r - y) / 1.5748f
        val x = ((cb / 255f + 0.5f) * (VECTOR_SIZE - 1)).roundToInt().coerceIn(0, VECTOR_SIZE - 1)
        val up = ((0.5f - cr / 255f) * (VECTOR_SIZE - 1)).roundToInt().coerceIn(0, VECTOR_SIZE - 1)
        return x to up
    }

    private fun vector(pixels: IntArray): IntArray {
        val counts = IntArray(VECTOR_SIZE * VECTOR_SIZE)
        for (p in pixels) {
            val (x, y) = vectorPoint(p shr 16 and 255, p shr 8 and 255, p and 255)
            counts[y * VECTOR_SIZE + x]++
        }
        val most = max(counts.max(), 1)
        val middle = VECTOR_SIZE / 2
        return IntArray(counts.size) {
            val x = it % VECTOR_SIZE
            val y = it / VECTOR_SIZE
            val v = shade(counts[it], most)
            when {
                v > 0 -> (0xFF shl 24) or ((v * 3 / 4) shl 16) or (v shl 8) or (v * 3 / 4)
                // The cross marks neutral.
                x == middle || y == middle -> 0xFF333333.toInt()
                else -> 0xFF000000.toInt()
            }
        }
    }

    fun read(pixels: IntArray, width: Int): Reading {
        require(width > 0 && pixels.isNotEmpty() && pixels.size % width == 0) { "Bingkai tidak utuh." }
        return Reading(histogram(pixels), waveform(pixels, width), vector(pixels))
    }
}
