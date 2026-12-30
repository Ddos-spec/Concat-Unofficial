package uniffi.concat_mobile

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A small grey copy of a frame. */
internal class GreyFrame(val width: Int, val height: Int, val pixels: IntArray)

/** Finding how pictures move, by comparing blocks of grey frames. */
internal object MotionAnalysis {
    fun grey(width: Int, height: Int, argb: IntArray) = GreyFrame(
        width,
        height,
        IntArray(width * height) { i ->
            val c = argb[i]
            (((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 150 + (c and 255) * 29) shr 8
        },
    )

    /** Where a block of [from] went in [to], in pixels, and the mean difference left there. */
    data class Shift(val dx: Float, val dy: Float, val error: Float)

    /**
     * The shift within [range] pixels that lays the block [left], [top], [right], [bottom] of
     * [from] best over [to]. [step] skips pixels of large blocks.
     */
    fun shift(
        from: GreyFrame, to: GreyFrame,
        left: Int, top: Int, right: Int, bottom: Int,
        range: Int, step: Int = 1,
    ): Shift {
        val width = from.width
        val side = 2 * range + 1
        val errors = FloatArray(side * side) { Float.MAX_VALUE }
        var best = range * side + range
        for (dy in -range..range) for (dx in -range..range) {
            // Only the pixels that stay inside the other frame are compared.
            val x0 = max(left, -dx).coerceAtLeast(0)
            val x1 = min(right, to.width - dx).coerceAtMost(width)
            val y0 = max(top, -dy).coerceAtLeast(0)
            val y1 = min(bottom, to.height - dy).coerceAtMost(from.height)
            if ((x1 - x0) * 2 < right - left || (y1 - y0) * 2 < bottom - top) continue
            var sum = 0L
            var count = 0
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    sum += abs(from.pixels[y * width + x] - to.pixels[(y + dy) * to.width + x + dx])
                    count++
                    x += step
                }
                y += step
            }
            val at = (dy + range) * side + dx + range
            errors[at] = sum.toFloat() / count
            val closer = dx * dx + dy * dy < (best % side - range).let { it * it } + (best / side - range).let { it * it }
            if (errors[at] < errors[best] || (errors[at] == errors[best] && closer)) best = at
        }
        val bx = best % side
        val by = best / side
        // A parabola through the neighbours places the minimum between pixels.
        fun refine(before: Float, here: Float, after: Float): Float {
            if (before == Float.MAX_VALUE || after == Float.MAX_VALUE) return 0f
            val bend = before - 2f * here + after
            return if (bend <= 0f) 0f else ((before - after) / (2f * bend)).coerceIn(-0.5f, 0.5f)
        }
        val fx = if (bx in 1 until side - 1) refine(errors[best - 1], errors[best], errors[best + 1]) else 0f
        val fy = if (by in 1 until side - 1) refine(errors[best - side], errors[best], errors[best + side]) else 0f
        return Shift(bx - range + fx, by - range + fy, errors[best])
    }

    /** Where the whole picture stands at each frame, compared with the first, in pixels. */
    fun path(frames: List<GreyFrame>): List<Pair<Float, Float>> {
        var x = 0f
        var y = 0f
        return frames.indices.map { i ->
            if (i > 0) {
                val w = frames[i].width
                val h = frames[i].height
                val moved = shift(frames[i - 1], frames[i], w / 8, h / 8, w - w / 8, h - h / 8, max(4, max(w, h) / 16), 2)
                x += moved.dx
                y += moved.dy
            }
            x to y
        }
    }

    data class Correction(val x: List<Float>, val y: List<Float>, val zoom: Float)

    /**
     * What to move each frame by, as a share of the picture, to turn the shaky [path] into a smooth
     * one, and the zoom that keeps the edges out of sight.
     */
    fun correction(path: List<Pair<Float, Float>>, width: Int, height: Int, radius: Int): Correction {
        fun smooth(values: List<Float>) = values.indices.map { i ->
            // The window shrinks evenly at both ends, so a steady pan stays where it is.
            val reach = min(radius, min(i, values.lastIndex - i))
            var sum = 0f
            for (k in i - reach..i + reach) sum += values[k]
            sum / (2 * reach + 1)
        }
        val xs = path.map { it.first }
        val ys = path.map { it.second }
        val cx = smooth(xs).zip(xs) { s, raw -> (s - raw) / width }
        val cy = smooth(ys).zip(ys) { s, raw -> (s - raw) / height }
        val worst = (cx + cy).maxOfOrNull { abs(it) }?.coerceAtMost(0.1f) ?: 0f
        val zoom = 1f / (1f - 2f * worst)
        return Correction(
            cx.map { it.coerceIn(-worst, worst) * zoom },
            cy.map { it.coerceIn(-worst, worst) * zoom },
            zoom,
        )
    }

    /**
     * Follows the block of half size [half] around ([x], [y]) through [frames], giving its centre in
     * each. It stays put where the block can no longer be found.
     */
    fun follow(frames: List<GreyFrame>, x: Float, y: Float, half: Int): List<Pair<Float, Float>> {
        var cx = x
        var cy = y
        return frames.indices.map { i ->
            if (i > 0) {
                val from = frames[i - 1]
                val px = cx.toInt().coerceIn(half, max(half, from.width - half - 1))
                val py = cy.toInt().coerceIn(half, max(half, from.height - half - 1))
                val moved = shift(from, frames[i], px - half, py - half, px + half + 1, py + half + 1, half)
                if (moved.error < 40f) {
                    cx = (cx + moved.dx).coerceIn(0f, from.width - 1f)
                    cy = (cy + moved.dy).coerceIn(0f, from.height - 1f)
                }
            }
            cx to cy
        }
    }
}
