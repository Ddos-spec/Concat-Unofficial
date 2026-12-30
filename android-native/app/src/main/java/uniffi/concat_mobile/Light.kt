package uniffi.concat_mobile

import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * A lamp placed in the picture, lighting what is near it and dimming the rest. [x] and [y] are
 * shares of the picture from its top left, [radius] a share of its short side, [strength] 0..1,
 * [warmth] -1 (blue) to 1 (orange).
 */
internal data class Lamp(
    val x: Float = 0.5f,
    val y: Float = 0.35f,
    val radius: Float = 0.6f,
    val strength: Float = 0.6f,
    val warmth: Float = 0.3f,
) {
    fun format(): String = String.format(Locale.US, "lampu:%.3f,%.3f,%.3f,%.3f,%.3f", x, y, radius, strength, warmth)

    /** Multiplies [rgb] by the light falling on the pixel centre ([px], [py]). */
    fun shade(rgb: FloatArray, px: Float, py: Float, width: Int, height: Int) {
        val reach = radius * min(width, height)
        val dx = (px - x * width) / reach
        val dy = (py - y * height) / reach
        val near = exp(-1.5f * (dx * dx + dy * dy))
        val base = 1f - 0.45f * strength + 1.3f * strength * near
        val tint = 0.18f * warmth * strength * near
        rgb[0] = (rgb[0] * (base + tint)).coerceIn(0f, 1f)
        rgb[1] = (rgb[1] * base).coerceIn(0f, 1f)
        rgb[2] = (rgb[2] * (base - tint)).coerceIn(0f, 1f)
    }

    companion object {
        fun parse(text: String): Lamp? {
            if (!text.startsWith("lampu:")) return null
            val v = text.removePrefix("lampu:").split(',').map { it.toFloatOrNull() ?: return null }
            if (v.size != 5 || v.any { !it.isFinite() }) return null
            return Lamp(
                v[0].coerceIn(0f, 1f), v[1].coerceIn(0f, 1f), v[2].coerceIn(0.1f, 2f),
                v[3].coerceIn(0f, 1f), v[4].coerceIn(-1f, 1f),
            )
        }
    }
}

/** Evens out brightness that jumps from frame to frame, as lamps on mains power make it. */
internal object Flicker {
    const val MAX_RANGE_SEC = 120.0
    private const val WINDOW_SEC = 0.5

    /** A change this large between frames is the scene changing, not the light flickering. */
    private const val SCENE_STEP = 40f

    /** For each (second, mean brightness 0..255): what to multiply that frame by. */
    fun gains(frames: List<Pair<Double, Float>>): List<Pair<Double, Double>> {
        var first = 0
        return frames.map { (at, mean) ->
            while (frames[first].first < at - WINDOW_SEC) first++
            var sum = 0.0
            var count = 0
            var i = first
            while (i < frames.size && frames[i].first <= at + WINDOW_SEC) {
                if (abs(frames[i].second - mean) <= SCENE_STEP) {
                    sum += frames[i].second
                    count++
                }
                i++
            }
            at to if (mean < 4f || count == 0) 1.0 else (sum / count / mean).coerceIn(0.6, 1.6)
        }
    }

    /** The gain at [second] of the source, straight between the measured frames. */
    fun at(keys: List<Pair<Double, Double>>, second: Double): Float {
        if (keys.isEmpty()) return 1f
        val found = keys.binarySearch { it.first.compareTo(second) }
        if (found >= 0) return keys[found].second.toFloat()
        val next = -found - 1
        if (next == 0) return keys.first().second.toFloat()
        if (next == keys.size) return keys.last().second.toFloat()
        val (t0, g0) = keys[next - 1]
        val (t1, g1) = keys[next]
        return (g0 + (g1 - g0) * (second - t0) / (t1 - t0)).toFloat()
    }

    /** Reads every frame of [source] in the range and returns the gains, keyed by source second. */
    fun measure(source: File, fromSec: Double, untilSec: Double, shouldCancel: () -> Boolean): List<Pair<Double, Double>> {
        require(untilSec - fromSec <= MAX_RANGE_SEC) { "Hilangkan kedip bekerja maksimal 2 menit per klip. Bagi klipnya dulu." }
        val frames = SceneCutDetector.decode(
            source,
            (fromSec * 1_000_000).toLong(),
            (untilSec * 1_000_000).toLong(),
            shouldCancel,
            intervalUs = 0L,
            timeoutNs = 120_000_000_000L,
        ).map { frame ->
            var sum = 0
            for (value in frame.luma) sum += value.toInt() and 0xFF
            frame.timeUs / 1_000_000.0 to sum.toFloat() / frame.luma.size.coerceAtLeast(1)
        }
        require(frames.size >= 3) { "Video tidak menghasilkan cukup frame untuk diukur." }
        return gains(frames)
    }
}

/** Whether [clip] has a lamp or a flicker correction to draw. */
internal fun hasLight(clip: ClipView): Boolean = clip.deflicker.isNotEmpty() || Lamp.parse(clip.light) != null

/** The flicker correction of [clip] at [local] seconds from its start. */
internal fun flickerGain(clip: ClipView, local: Double): Float =
    if (clip.deflicker.isEmpty()) 1f else Flicker.at(clip.deflicker, EditOps.sampleSourceTime(clip, local))

/** The flicker correction and the lamp of one pixel, after grading. Twin of the shader in [LightEffect]. */
internal fun lightPixel(rgb: FloatArray, lamp: Lamp?, gain: Float, px: Float, py: Float, width: Int, height: Int) {
    if (gain != 1f) for (c in 0..2) rgb[c] = (rgb[c] * gain).coerceIn(0f, 1f)
    lamp?.shade(rgb, px, py, width, height)
}
