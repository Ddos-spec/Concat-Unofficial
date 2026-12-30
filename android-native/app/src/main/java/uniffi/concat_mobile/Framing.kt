package uniffi.concat_mobile

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.ScaleAndRotateTransformation
import java.util.Locale
import kotlin.math.roundToInt

/** The part of a picture that is kept, as fractions of it from the top left corner. */
internal data class CropRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    val isFull: Boolean get() = left <= 0.001f && top <= 0.001f && width >= 0.999f && height >= 0.999f

    fun encode(): String =
        if (isFull) "" else "%.4f,%.4f,%.4f,%.4f".format(Locale.US, left, top, width, height)

    companion object {
        const val MIN_SIDE = 0.1f
        val FULL = CropRect(0f, 0f, 1f, 1f)

        /** A rectangle that stays inside the picture and is never thinner than [MIN_SIDE]. */
        fun of(left: Float, top: Float, width: Float, height: Float): CropRect {
            val w = width.coerceIn(MIN_SIDE, 1f)
            val h = height.coerceIn(MIN_SIDE, 1f)
            return CropRect(left.coerceIn(0f, 1f - w), top.coerceIn(0f, 1f - h), w, h)
        }

        fun parse(text: String): CropRect? {
            val parts = text.split(',').map { it.trim().toFloatOrNull() ?: return null }
            if (parts.size != 4 || parts.any { !it.isFinite() }) return null
            return of(parts[0], parts[1], parts[2], parts[3])
        }

        /** The largest centred rectangle of shape [aspect] inside a picture of shape [pictureAspect]. */
        fun centered(aspect: Float, pictureAspect: Float): CropRect {
            if (aspect <= 0f || pictureAspect <= 0f) return FULL
            val width = if (pictureAspect > aspect) aspect / pictureAspect else 1f
            val height = if (pictureAspect > aspect) 1f else pictureAspect / aspect
            return of((1f - width) / 2f, (1f - height) / 2f, width, height)
        }
    }
}

/**
 * What surrounds a main-track picture that is shown whole instead of being cropped to fill the
 * canvas: one colour, or a blurred copy of the picture itself ([blur] 1 to 3).
 */
internal data class CanvasBackground(val rgb: Int, val blur: Int) {
    fun encode(): String = if (blur > 0) "blur:$blur" else "#%06X".format(Locale.US, rgb and 0xFFFFFF)

    companion object {
        fun parse(text: String): CanvasBackground? {
            if (text.startsWith("blur:")) {
                val level = text.removePrefix("blur:").toIntOrNull() ?: return null
                return CanvasBackground(0, level.coerceIn(1, 3))
            }
            if (text.length != 7 || text[0] != '#') return null
            val rgb = text.substring(1).toIntOrNull(16) ?: return null
            return CanvasBackground(rgb, 0)
        }

        /** The largest size of shape [aspect] that fits the canvas. */
        fun fitted(aspect: Float, width: Int, height: Int): Pair<Int, Int> =
            if (aspect > width.toFloat() / height) {
                width to (width / aspect).roundToInt().coerceIn(1, height)
            } else {
                (height * aspect).roundToInt().coerceIn(1, width) to height
            }
    }
}

/**
 * How a clip's source picture is cut, mirrored and turned before it is laid on the canvas. A clip
 * stores its crop as the user sees the picture, after mirror and rotation; every renderer cuts the
 * source first, so [sourceCrop] maps the rectangle back.
 */
internal object Framing {
    fun mirrorX(clip: ClipView): Boolean =
        clip.mirror.equals("Horizontal", ignoreCase = true) || clip.mirror.equals("Both", ignoreCase = true)

    fun mirrorY(clip: ClipView): Boolean =
        clip.mirror.equals("Vertical", ignoreCase = true) || clip.mirror.equals("Both", ignoreCase = true)

    fun degrees(clip: ClipView): Int = ((clip.rotationDeg % 360) + 360) % 360

    /** The crop as the user set it, or null when the whole picture is kept. */
    fun crop(clip: ClipView): CropRect? = CropRect.parse(clip.crop)?.takeUnless { it.isFull }

    /** [crop] in the coordinates of the unrotated, unmirrored source. */
    fun sourceCrop(clip: ClipView): CropRect? =
        crop(clip)?.let { toSource(it, degrees(clip), mirrorX(clip), mirrorY(clip)) }

    /** Undoes a clockwise quarter turn and then the mirroring that preceded it. */
    fun toSource(shown: CropRect, degrees: Int, mirrorX: Boolean, mirrorY: Boolean): CropRect {
        val l = shown.left
        val t = shown.top
        val w = shown.width
        val h = shown.height
        val turned = when (degrees) {
            90 -> CropRect(t, 1f - l - w, h, w)
            180 -> CropRect(1f - l - w, 1f - t - h, w, h)
            270 -> CropRect(1f - t - h, l, h, w)
            else -> shown
        }
        return turned.copy(
            left = if (mirrorX) 1f - turned.left - turned.width else turned.left,
            top = if (mirrorY) 1f - turned.top - turned.height else turned.top,
        )
    }

    /** Shape of the source once it is cut; [sourceAspect] is width / height before rotation. */
    fun croppedAspect(clip: ClipView, sourceAspect: Float): Float =
        sourceCrop(clip)?.let { sourceAspect * it.width / it.height } ?: sourceAspect

    /** Crop, mirror and rotation as Media3 effects, in the order every renderer applies them. */
    @OptIn(UnstableApi::class)
    fun geometryEffects(clip: ClipView): List<Effect> = buildList {
        sourceCrop(clip)?.let {
            // Media3 counts from the centre with y pointing up, from -1 to 1.
            add(Crop(2f * it.left - 1f, 2f * (it.left + it.width) - 1f, 1f - 2f * (it.top + it.height), 1f - 2f * it.top))
        }
        val degrees = degrees(clip)
        if (mirrorX(clip) || mirrorY(clip) || degrees != 0) {
            val turn = ScaleAndRotateTransformation.Builder()
                .setScale(if (mirrorX(clip)) -1f else 1f, if (mirrorY(clip)) -1f else 1f)
            // Media3 turns counterclockwise.
            if (degrees != 0) turn.setRotationDegrees((-degrees).toFloat())
            add(turn.build())
        }
    }
}
