package uniffi.concat_mobile

import kotlin.math.roundToInt

/** Reads a `.cube` 3D LUT and resamples it to the pack looks' 17-point table. */
object CubeLut {
    private const val SIZE = 17

    /** The table as [PackArt] keeps it: RGB bytes, red fastest. */
    fun parse(text: String): ByteArray {
        var size = 0
        var low = floatArrayOf(0f, 0f, 0f)
        var high = floatArrayOf(1f, 1f, 1f)
        var values = FloatArray(0)
        var count = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"))
            when (parts[0]) {
                "TITLE" -> Unit
                "LUT_1D_SIZE" -> throw IllegalArgumentException("LUT 1D belum didukung; pilih LUT 3D.")
                "LUT_3D_SIZE" -> {
                    size = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    require(size in 2..65) { "Ukuran LUT tidak didukung." }
                    values = FloatArray(size * size * size * 3)
                }
                "DOMAIN_MIN" -> low = triple(parts, 1)
                "DOMAIN_MAX" -> high = triple(parts, 1)
                else -> {
                    require(size > 0) { "Berkas ini bukan LUT .cube." }
                    require(count + 3 <= values.size) { "Isi LUT lebih banyak dari ukurannya." }
                    triple(parts, 0).forEach { values[count++] = it }
                }
            }
        }
        require(size > 0 && count == values.size) { "Berkas LUT tidak lengkap." }

        val out = ByteArray(SIZE * SIZE * SIZE * 3)
        // Where the 17-point grid step [step] of channel [axis] falls in the file's grid.
        fun position(step: Int, axis: Int): Float {
            val span = high[axis] - low[axis]
            require(span > 0f) { "Rentang LUT tidak valid." }
            return ((step / (SIZE - 1f) - low[axis]) / span).coerceIn(0f, 1f) * (size - 1)
        }
        var at = 0
        for (b in 0 until SIZE) for (g in 0 until SIZE) for (r in 0 until SIZE) {
            val x = position(r, 0)
            val y = position(g, 1)
            val z = position(b, 2)
            val x0 = x.toInt().coerceAtMost(size - 2)
            val y0 = y.toInt().coerceAtMost(size - 2)
            val z0 = z.toInt().coerceAtMost(size - 2)
            for (channel in 0 until 3) {
                var mixed = 0f
                for (corner in 0 until 8) {
                    val dx = corner and 1
                    val dy = (corner shr 1) and 1
                    val dz = corner shr 2
                    val weight = (if (dx == 1) x - x0 else 1f - (x - x0)) *
                        (if (dy == 1) y - y0 else 1f - (y - y0)) *
                        (if (dz == 1) z - z0 else 1f - (z - z0))
                    mixed += weight * values[(((z0 + dz) * size + y0 + dy) * size + x0 + dx) * 3 + channel]
                }
                out[at++] = (mixed * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    private fun triple(parts: List<String>, from: Int): FloatArray = FloatArray(3) {
        parts.getOrNull(from + it)?.toFloatOrNull()?.takeIf { value -> value.isFinite() }
            ?: throw IllegalArgumentException("Berkas ini bukan LUT .cube.")
    }
}
