package uniffi.concat_mobile

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture

internal enum class ClipAnimationPreset(val key: String, val label: String) {
    NONE("", "Tanpa animasi"),
    FADE_IN("fade-in", "Pudar masuk"),
    FADE_OUT("fade-out", "Pudar keluar"),
    FADE_BOTH("fade-both", "Pudar masuk & keluar"),
    SLIDE_IN("slide-in", "Geser masuk"),
    SLIDE_OUT("slide-out", "Geser keluar"),
    ZOOM_IN("zoom-in", "Perbesar masuk"),
    ZOOM_OUT("zoom-out", "Perkecil keluar");

    companion object {
        fun fromKey(key: String): ClipAnimationPreset = entries.firstOrNull { it.key == key } ?: NONE
    }
}

internal data class ClipAnimationTransform(
    val scale: Float = 1f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val opacity: Float = 1f,
)

/** Preset animation in canvas coordinates, shared by the live view and MP4 renderer. */
internal object ClipAnimation {
    private val identity = ClipAnimationTransform()

    fun sample(key: String, durationSec: Double, localSec: Double): ClipAnimationTransform {
        if (!durationSec.isFinite() || durationSec <= 0.0 || !localSec.isFinite()) return identity
        val window = min(0.55, durationSec / 2.0)
        val entry = 1f - ease((localSec / window).toFloat())
        val exit = 1f - ease(((durationSec - localSec) / window).toFloat())
        return when (ClipAnimationPreset.fromKey(key)) {
            ClipAnimationPreset.NONE -> identity
            ClipAnimationPreset.FADE_IN -> ClipAnimationTransform(opacity = 1f - entry)
            ClipAnimationPreset.FADE_OUT -> ClipAnimationTransform(opacity = 1f - exit)
            ClipAnimationPreset.FADE_BOTH -> ClipAnimationTransform(opacity = (1f - entry) * (1f - exit))
            ClipAnimationPreset.SLIDE_IN -> ClipAnimationTransform(translationX = -entry, opacity = 1f - entry * 0.35f)
            ClipAnimationPreset.SLIDE_OUT -> ClipAnimationTransform(translationX = exit, opacity = 1f - exit * 0.35f)
            ClipAnimationPreset.ZOOM_IN -> ClipAnimationTransform(scale = 1f - entry * 0.38f, opacity = 1f - entry * 0.35f)
            ClipAnimationPreset.ZOOM_OUT -> ClipAnimationTransform(scale = 1f - exit * 0.38f, opacity = 1f - exit * 0.35f)
        }
    }

    private fun ease(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return p * p * (3f - 2f * p)
    }

    fun render(source: Picture, key: String, durationSec: Double, localSec: Double): Picture {
        val t = sample(key, durationSec, localSec)
        return render(source, Pose(tx = t.translationX, ty = t.translationY, scale = t.scale, alpha = t.opacity))
    }

    /** Draw [source] over black with any [Pose]: move, scale, turn, fade and flash. */
    fun render(source: Picture, pose: Pose): Picture {
        if (pose.isIdentity) return source
        require(source.color == ColorSpace.RGB) { "Animasi memerlukan frame RGB." }
        val width = source.width
        val height = source.height
        val input = source.getPlaneData(0)
        if (pose.white > 0f) {
            val white = pose.white.coerceIn(0f, 1f)
            for (i in input.indices) input[i] = (input[i] + (127 - input[i]) * white).roundToInt().toByte()
        }
        if (pose.scale == 1f && pose.tx == 0f && pose.ty == 0f && pose.angle == 0f) {
            // Export owns this frame. Opacity-only presets do not need an extra frame allocation.
            if (pose.alpha < 1f) for (i in input.indices) input[i] = weighted(input[i], pose.alpha)
            return source
        }
        val output = Picture.create(width, height, ColorSpace.RGB)
        val data = output.getPlaneData(0)
        data.fill(-128)
        val centerX = (width - 1) / 2f
        val centerY = (height - 1) / 2f
        val offsetX = pose.tx * width
        val offsetY = pose.ty * height
        val invScale = 1f / pose.scale.coerceAtLeast(0.001f)
        val radians = Math.toRadians(pose.angle.toDouble())
        val cosine = kotlin.math.cos(radians).toFloat()
        val sine = kotlin.math.sin(radians).toFloat()
        for (y in 0 until height) {
            val dy = y - centerY - offsetY
            for (x in 0 until width) {
                val dx = x - centerX - offsetX
                val sx = (cosine * dx + sine * dy) * invScale + centerX
                val sy = (-sine * dx + cosine * dy) * invScale + centerY
                if (sx < -0.5f || sx > width - 0.5f || sy < -0.5f || sy > height - 0.5f) continue
                sampleRgb(input, data, width, height, sx, sy, (y * width + x) * 3, pose.alpha)
            }
        }
        return output
    }

    private fun sampleRgb(
        input: ByteArray, output: ByteArray, width: Int, height: Int,
        x: Float, y: Float, index: Int, opacity: Float,
    ) {
        val x0 = floor(x).toInt().coerceIn(0, width - 1)
        val y0 = floor(y).toInt().coerceIn(0, height - 1)
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val dx = (x - x0).coerceIn(0f, 1f)
        val dy = (y - y0).coerceIn(0f, 1f)
        val offset00 = (y0 * width + x0) * 3
        val offset10 = (y0 * width + x1) * 3
        val offset01 = (y1 * width + x0) * 3
        val offset11 = (y1 * width + x1) * 3
        for (c in 0..2) {
            val top = input[offset00 + c] * (1f - dx) + input[offset10 + c] * dx
            val bottom = input[offset01 + c] * (1f - dx) + input[offset11 + c] * dx
            val channel = top * (1f - dy) + bottom * dy
            output[index + c] = ((channel + 128) * opacity - 128).roundToInt().coerceIn(-128, 127).toByte()
        }
    }

    private fun weighted(channel: Byte, opacity: Float): Byte =
        ((channel.toInt() + 128) * opacity - 128).roundToInt().coerceIn(-128, 127).toByte()
}
