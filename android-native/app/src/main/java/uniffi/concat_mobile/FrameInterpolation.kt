package uniffi.concat_mobile

import kotlin.math.max
import kotlin.math.roundToInt

/** A picture between two video frames, made by moving blocks along the way they travel. */
internal object FrameInterpolation {
    private const val SHRINK = 4
    private const val BLOCK = 8
    private const val RANGE = 6

    private class Field(val across: Int, val down: Int, val dx: FloatArray, val dy: FloatArray)

    /** How far each block of [a] moved to reach [b], in full-size pixels. */
    private fun field(a: IntArray, b: IntArray, width: Int, height: Int): Field {
        val w = max(1, width / SHRINK)
        val h = max(1, height / SHRINK)
        fun small(source: IntArray) = MotionAnalysis.grey(w, h, IntArray(w * h) { i ->
            source[(i / w) * height / h * width + (i % w) * width / w]
        })
        val from = small(a)
        val to = small(b)
        val across = max(1, w / BLOCK)
        val down = max(1, h / BLOCK)
        val dx = FloatArray(across * down)
        val dy = FloatArray(across * down)
        for (row in 0 until down) for (column in 0 until across) {
            val left = column * w / across
            val top = row * h / down
            val moved = MotionAnalysis.shift(from, to, left, top, (column + 1) * w / across, (row + 1) * h / down, RANGE)
            // A block that is found nowhere is only cross-faded.
            if (moved.error > 30f) continue
            dx[row * across + column] = moved.dx * width / w
            dy[row * across + column] = moved.dy * height / h
        }
        return Field(across, down, dx, dy)
    }

    /** The ARGB picture [t] of the way (0 to 1) from [a] to [b]. */
    fun between(a: IntArray, b: IntArray, width: Int, height: Int, t: Float): IntArray {
        val field = field(a, b, width, height)
        val out = IntArray(width * height)
        fun sample(values: FloatArray, x0: Int, x1: Int, y0: Int, y1: Int, tx: Float, ty: Float): Float {
            val top = values[y0 * field.across + x0] * (1 - tx) + values[y0 * field.across + x1] * tx
            val bottom = values[y1 * field.across + x0] * (1 - tx) + values[y1 * field.across + x1] * tx
            return top * (1 - ty) + bottom * ty
        }
        val keep = 1f - t
        for (y in 0 until height) {
            // Vectors are blended between block centres, so blocks do not show as edges.
            val gy = ((y + 0.5f) * field.down / height - 0.5f).coerceIn(0f, field.down - 1f)
            val y0 = gy.toInt()
            val y1 = (y0 + 1).coerceAtMost(field.down - 1)
            val ty = gy - y0
            for (x in 0 until width) {
                val gx = ((x + 0.5f) * field.across / width - 0.5f).coerceIn(0f, field.across - 1f)
                val x0 = gx.toInt()
                val x1 = (x0 + 1).coerceAtMost(field.across - 1)
                val tx = gx - x0
                val vx = sample(field.dx, x0, x1, y0, y1, tx, ty)
                val vy = sample(field.dy, x0, x1, y0, y1, tx, ty)
                val ax = (x - vx * t).roundToInt().coerceIn(0, width - 1)
                val ay = (y - vy * t).roundToInt().coerceIn(0, height - 1)
                val bx = (x + vx * keep).roundToInt().coerceIn(0, width - 1)
                val by = (y + vy * keep).roundToInt().coerceIn(0, height - 1)
                val p = a[ay * width + ax]
                val q = b[by * width + bx]
                var color = 0
                for (shift in 0..24 step 8) {
                    val mixed = ((p ushr shift and 255) * keep + (q ushr shift and 255) * t).roundToInt()
                    color = color or (mixed.coerceIn(0, 255) shl shift)
                }
                out[y * width + x] = color
            }
        }
        return out
    }
}
