package uniffi.concat_mobile

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Where the thing worth watching is in a frame, as shares of its width and height. */
internal object Subject {
    /** The middle of the people in [mask], or null when they are hardly there. */
    fun ofPeople(mask: PersonMask): Pair<Float, Float>? {
        var sx = 0.0
        var sy = 0.0
        var count = 0
        for (i in mask.confidence.indices) {
            if (mask.confidence[i] < 0.6f) continue
            sx += i % mask.width + 0.5
            sy += i / mask.width + 0.5
            count++
        }
        if (count < mask.confidence.size / 100 + 1) return null
        return (sx / count / mask.width).toFloat() to (sy / count / mask.height).toFloat()
    }

    /** The middle of what changed between two frames, or null when nothing much did. */
    fun ofMotion(before: GreyFrame, after: GreyFrame): Pair<Float, Float>? {
        var sx = 0.0
        var sy = 0.0
        var count = 0
        for (i in after.pixels.indices) {
            if (abs(after.pixels[i] - before.pixels[i]) < 24) continue
            sx += i % after.width + 0.5
            sy += i / after.width + 0.5
            count++
        }
        if (count < after.pixels.size / 200 + 1) return null
        return (sx / count / after.width).toFloat() to (sy / count / after.height).toFloat()
    }

    /** A calm path through [seen]: gaps hold the last find, and [radius] neighbours are averaged. */
    fun path(seen: List<Pair<Float, Float>?>, radius: Int): List<Pair<Float, Float>> {
        var last = seen.firstOrNull { it != null } ?: (0.5f to 0.5f)
        val held = seen.map { found ->
            if (found != null) last = found
            last
        }
        return held.indices.map { i ->
            val from = max(0, i - radius)
            val to = min(held.lastIndex, i + radius)
            var x = 0f
            var y = 0f
            for (k in from..to) {
                x += held[k].first
                y += held[k].second
            }
            x / (to - from + 1) to y / (to - from + 1)
        }
    }
}
