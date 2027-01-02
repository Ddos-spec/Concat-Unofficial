package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The desktop's Face Shape retouch: a face placed by its eyes (where they are, how far apart, how
 * tilted), then a slimmer lower face, larger eyes, blush and lip colour around it. Positions are
 * percentages of the frame. The sums are those of `concat.face-shape/effect.wgsl`.
 */
internal data class FaceShape(val values: List<Int> = Knob.entries.map { it.default }) {
    enum class Knob(val label: String, val min: Int, val max: Int, val default: Int) {
        X("Mata mendatar", 0, 100, 50),
        Y("Mata tegak", 0, 100, 38),
        SPREAD("Jarak mata", 2, 40, 12),
        TILT("Miring kepala", -45, 45, 0),
        SLIM("Tirus", 0, 100, 0),
        EYES("Mata besar", 0, 100, 0),
        BLUSH("Rona pipi", 0, 100, 0),
        LIPS("Warna bibir", 0, 100, 0),
    }

    operator fun get(knob: Knob): Int = values[knob.ordinal]

    fun with(knob: Knob, value: Int): FaceShape =
        FaceShape(values.toMutableList().also { it[knob.ordinal] = value.coerceIn(knob.min, knob.max) })

    /** False while the picture comes out as it went in. */
    val changes: Boolean get() = listOf(Knob.SLIM, Knob.EYES, Knob.BLUSH, Knob.LIPS).any { this[it] != 0 }

    fun tag(): String = "$NAME:" + values.joinToString(",")

    /** [FaceShape] as the shader and the software renderer take it: lengths in picture widths. */
    internal class Warp(shape: FaceShape) {
        val centreX = shape[Knob.X] / 100.0
        val centreY = shape[Knob.Y] / 100.0
        val spread = shape[Knob.SPREAD] / 100.0
        val turn = Math.toRadians(shape[Knob.TILT].toDouble())
        val slim = shape[Knob.SLIM] / 100.0
        val eyes = shape[Knob.EYES] / 100.0
        val blush = shape[Knob.BLUSH] / 100.0
        val lips = shape[Knob.LIPS] / 100.0
        private val c = cos(turn)
        private val s = sin(turn)

        /**
         * For the output point ([u], [v]) of a frame [aspect] wide to one high: into [out] go the
         * point the picture is read from, then how much blush and lip colour belongs there.
         */
        fun locate(u: Double, v: Double, aspect: Double, out: DoubleArray) {
            val d = spread
            val qx = u - centreX
            val qy = (v - centreY) / aspect
            var fx = c * qx + s * qy
            var fy = c * qy - s * qx
            // Slimming: the lower face is read from further out, so it draws in.
            fx += fx * 0.22 * slim * fall(fx, fy - 0.9 * d, 1.6 * d, 1.6 * d)
            // Each eye is read from nearer its own middle, so it grows.
            for (side in intArrayOf(-1, 1)) {
                val eye = side * 0.5 * d
                val px = fx - eye
                val scale = 1.0 - 0.4 * eyes * fall(px, fy, 0.48 * d, 0.48 * d)
                fx = eye + px * scale
                fy *= scale
            }
            out[0] = centreX + c * fx - s * fy
            out[1] = centreY + (s * fx + c * fy) * aspect
            val cheeks = disc(fx + 0.75 * d, fy - 0.75 * d, 0.45 * d, 0.45 * d) +
                disc(fx - 0.75 * d, fy - 0.75 * d, 0.45 * d, 0.45 * d)
            out[2] = blush * cheeks.coerceAtMost(1.0)
            out[3] = lips * disc(fx, fy - 1.05 * d, 0.45 * d, 0.2 * d)
        }

        // 1 at the middle of an ellipse, falling smoothly to 0 at its edge.
        private fun fall(x: Double, y: Double, rx: Double, ry: Double): Double {
            val inside = max(1.0 - (x / rx) * (x / rx) - (y / ry) * (y / ry), 0.0)
            return inside * inside
        }

        // 1 over most of an ellipse, with a soft edge: for colour.
        private fun disc(x: Double, y: Double, rx: Double, ry: Double): Double {
            val t = (((x / rx) * (x / rx) + (y / ry) * (y / ry) - 0.5) / 0.5).coerceIn(0.0, 1.0)
            return 1.0 - t * t * (3.0 - 2.0 * t)
        }
    }

    companion object {
        const val NAME = "FaceShape"
        private val BLUSH_TINT = doubleArrayOf(1.12, 0.82, 0.86)
        private val LIP_TINT = doubleArrayOf(1.15, 0.75, 0.8)

        fun parse(tag: String): FaceShape? {
            if (EffectStrength.name(tag) != NAME) return null
            val stored = tag.substringBefore('@').substringAfter(':', "").split(',')
            return FaceShape(
                Knob.entries.map { stored.getOrNull(it.ordinal)?.toIntOrNull()?.coerceIn(it.min, it.max) ?: it.default },
            )
        }

        fun of(effects: List<String>): FaceShape? = effects.firstNotNullOfOrNull(::parse)

        /** [project] with its face set to [shape]; null, or one back at the defaults, takes it off. */
        fun set(project: EditProject, shape: FaceShape?): EditProject {
            val others = project.effects.filterNot { EffectStrength.name(it) == NAME }
            return project.copy(effects = if (shape == null || shape == FaceShape()) others else others + shape.tag())
        }

        private fun linear(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

        private fun encoded(v: Double) = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1.0 / 2.4) - 0.055

        /**
         * Applies [shape] to a frame of [width] by [height] stored as RGB bytes less 128, the
         * software renderer's form. Colour is mixed in linear light, as the shader does.
         */
        fun apply(data: ByteArray, width: Int, height: Int, shape: FaceShape) {
            if (!shape.changes) return
            val warp = Warp(shape)
            val source = data.copyOf()
            val aspect = width.toDouble() / height
            val at = DoubleArray(4)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    warp.locate((x + 0.5) / width, (y + 0.5) / height, aspect, at)
                    val sx = (at[0] * width - 0.5).coerceIn(0.0, width - 1.0)
                    val sy = (at[1] * height - 0.5).coerceIn(0.0, height - 1.0)
                    val x0 = sx.toInt()
                    val y0 = sy.toInt()
                    val x1 = (x0 + 1).coerceAtMost(width - 1)
                    val y1 = (y0 + 1).coerceAtMost(height - 1)
                    val wx = sx - x0
                    val wy = sy - y0
                    for (channel in 0..2) {
                        fun read(px: Int, py: Int) = source[(py * width + px) * 3 + channel] + 128
                        var value = (read(x0, y0) * (1 - wx) + read(x1, y0) * wx) * (1 - wy) +
                            (read(x0, y1) * (1 - wx) + read(x1, y1) * wx) * wy
                        if (at[2] > 0.0 || at[3] > 0.0) {
                            var light = linear(value / 255.0)
                            light *= 1.0 + (BLUSH_TINT[channel] - 1.0) * at[2]
                            light *= 1.0 + (LIP_TINT[channel] - 1.0) * at[3]
                            value = encoded(light.coerceIn(0.0, 1.0)) * 255.0
                        }
                        data[(y * width + x) * 3 + channel] = (value.roundToInt().coerceIn(0, 255) - 128).toByte()
                    }
                }
            }
        }

        /**
         * [shape] moved onto the face the phone finds in [frame], or null when it finds none. The
         * phone's own detector reads upright, front-facing faces; tilt stays as the person set it.
         */
        fun find(frame: Bitmap, shape: FaceShape): FaceShape? {
            // The detector takes 16-bit pictures of even width only.
            val width = frame.width and 1.inv()
            val picture = Bitmap.createBitmap(frame, 0, 0, width, frame.height).copy(Bitmap.Config.RGB_565, false)
            val faces = arrayOfNulls<FaceDetector.Face>(1)
            if (FaceDetector(width, picture.height, 1).findFaces(picture, faces) < 1) return null
            val face = faces[0] ?: return null
            val middle = PointF().also(face::getMidPoint)
            return shape
                .with(Knob.X, (middle.x / frame.width * 100f).roundToInt())
                .with(Knob.Y, (middle.y / frame.height * 100f).roundToInt())
                .with(Knob.SPREAD, (face.eyesDistance() / frame.width * 100f).roundToInt())
        }
    }
}
