package uniffi.concat_mobile

import kotlin.math.sqrt

/**
 * A colour picked for chroma keying, stored on a clip as "#RRGGBB:NN" with NN the tolerance in
 * percent. Only the hue and saturation are compared, so light and shade on a backdrop do not matter.
 */
internal data class ChromaKey(val rgb: Int, val tolerance: Int) {
    /** How far from the key, in chroma units of 0..255 colour, a pixel is still removed. */
    val radius: Double get() = 8.0 + tolerance * 0.8

    val red: Int get() = rgb shr 16 and 255
    val green: Int get() = rgb shr 8 and 255
    val blue: Int get() = rgb and 255

    fun removes(r: Int, g: Int, b: Int): Boolean {
        val dr = (r - red).toDouble()
        val dg = (g - green).toDouble()
        val db = (b - blue).toDouble()
        val u = -0.169 * dr - 0.331 * dg + 0.5 * db
        val v = 0.5 * dr - 0.419 * dg - 0.081 * db
        return sqrt(u * u + v * v) < radius
    }

    fun encode(): String = "#%06X:%d".format(java.util.Locale.US, rgb and 0xFFFFFF, tolerance.coerceIn(0, 100))

    companion object {
        const val DEFAULT_TOLERANCE = 40

        // Asked for once per pixel by the software paths.
        @Volatile private var last: Pair<String, ChromaKey?>? = null

        fun parse(value: String): ChromaKey? {
            if (!value.startsWith("#")) return null
            last?.let { (text, key) -> if (text == value) return key }
            val hex = value.substring(1).substringBefore(':')
            val rgb = if (hex.length == 6) hex.toIntOrNull(16) else null
            val tolerance = value.substringAfter(':', "$DEFAULT_TOLERANCE").toIntOrNull()
            val key = if (rgb == null || tolerance == null) null else ChromaKey(rgb, tolerance.coerceIn(0, 100))
            last = value to key
            return key
        }
    }
}
