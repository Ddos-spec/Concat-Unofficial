package uniffi.concat_mobile

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where a picture sits at one instant. tx/ty are fractions of the canvas, angle is degrees
 * clockwise, white mixes the picture toward white (flash transition).
 * The preview, both exporters and the overlay painter all read this, so they agree.
 */
internal data class Pose(
    val tx: Float = 0f,
    val ty: Float = 0f,
    val scale: Float = 1f,
    val angle: Float = 0f,
    val alpha: Float = 1f,
    val white: Float = 0f,
) {
    operator fun plus(o: Pose) = Pose(
        tx + o.tx, ty + o.ty, scale * o.scale, angle + o.angle, alpha * o.alpha, max(white, o.white),
    )

    val isIdentity: Boolean get() = this == IDENTITY

    companion object {
        val IDENTITY = Pose()
    }
}

/** A selectable motion preset; the key is what drafts store. */
internal data class MotionPreset(val key: String, val label: String)

internal enum class TransitionStyle(
    val key: String,
    val label: String,
    val usesPartner: Boolean,
    /** The incoming picture is revealed inside a growing shape, see [reveals]. */
    val shaped: Boolean = false,
) {
    DISSOLVE("dissolve", "Larut", true),
    FADE_BLACK("fade_black", "Pudar hitam", false),
    FADE_WHITE("fade_white", "Kilat putih", false),
    SLIDE_LEFT("slide_left", "Geser kiri", true),
    SLIDE_UP("slide_up", "Geser atas", true),
    WIPE("wipe", "Sapuan", true, shaped = true),
    ZOOM("zoom", "Perbesar", true),
    SPIN("spin", "Putar", false),
    SLIDE_RIGHT("slide_right", "Geser kanan", true),
    SLIDE_DOWN("slide_down", "Geser bawah", true),
    ZOOM_OUT("zoom_out", "Perkecil", true),
    WIPE_RIGHT("wipe_right", "Sapu kanan", true, shaped = true),
    WIPE_UP("wipe_up", "Sapu atas", true, shaped = true),
    WIPE_DOWN("wipe_down", "Sapu bawah", true, shaped = true),
    CIRCLE("circle", "Lingkaran", true, shaped = true),
    CIRCLE_CLOSE("circle_close", "Tutup bulat", true, shaped = true),
    DIAMOND("diamond", "Wajik", true, shaped = true),
    SPLIT("split", "Belah", true, shaped = true),
    BLINDS("blinds", "Tirai", true, shaped = true),
    DIAGONAL("diagonal", "Diagonal", true, shaped = true),
    CLOCK("clock", "Jarum jam", true, shaped = true),
    CHECKER("checker", "Kotak-kotak", true, shaped = true),
    HEART("heart", "Hati", true, shaped = true),
    STAR("star", "Bintang mekar", true, shaped = true),
    HEXAGON("hexagon", "Segi enam", true, shaped = true),
    CROSS("cross", "Palang", true, shaped = true),
    CORNERS("corners", "Empat sudut", true, shaped = true),
    BARS("bars", "Bilah silang", true, shaped = true),
    RINGS("rings", "Riak", true, shaped = true),
    FAN("fan", "Baling-baling", true, shaped = true),
    DOTS("dots", "Titik mekar", true, shaped = true),
    SLIDE_CORNER("slide_corner", "Geser serong", true),
    SPLIT_UP("split_up", "Belah datar", true, shaped = true),
    SLATS("slats", "Tirai datar", true, shaped = true),
    ZIGZAG("zigzag", "Gergaji", true, shaped = true),
    CORNER_CIRCLE("corner_circle", "Bulat sudut", true, shaped = true),
    DIAMONDS("diamonds", "Wajik banyak", true, shaped = true),
    STAIRS("stairs", "Tangga", true, shaped = true),
    SQUARES("squares", "Jendela", true, shaped = true),
    FRAME("frame", "Bingkai", true, shaped = true),
    COMB("comb", "Sisir", true, shaped = true);

    /**
     * Whether the incoming picture shows at ([x], [y]), both 0..1 across the canvas, when the
     * transition is [mix] of the way through. [aspect] is canvas width over height.
     * The software exporter asks this per pixel; [transitionShape] draws the same regions.
     */
    fun reveals(x: Float, y: Float, mix: Float, aspect: Float): Boolean {
        val dx = (x - 0.5f) * aspect
        val dy = y - 0.5f
        val corner = 0.25f * (aspect * aspect + 1f)
        return when (this) {
            WIPE -> x >= 1f - mix
            WIPE_RIGHT -> x < mix
            WIPE_UP -> y >= 1f - mix
            WIPE_DOWN -> y < mix
            CIRCLE -> dx * dx + dy * dy < mix * mix * corner
            CIRCLE_CLOSE -> dx * dx + dy * dy > (1f - mix) * (1f - mix) * corner
            DIAMOND -> abs(x - 0.5f) + abs(y - 0.5f) < mix
            SPLIT -> abs(x - 0.5f) < mix / 2f
            SPLIT_UP -> abs(y - 0.5f) < mix / 2f
            SLATS -> (y * BLIND_COUNT) % 1f < mix
            // Teeth along the leading edge, between nothing and ZIGZAG_DEPTH behind it.
            ZIGZAG -> x < mix * (1f + ZIGZAG_DEPTH) - ZIGZAG_DEPTH * abs((y * ZIGZAG_TEETH) % 1f * 2f - 1f)
            CORNER_CIRCLE -> x * x * aspect * aspect + y * y < mix * mix * (aspect * aspect + 1f)
            DIAMONDS -> abs((x * CHECKER_COUNT) % 1f - 0.5f) + abs((y * CHECKER_COUNT) % 1f - 0.5f) < mix
            BLINDS -> (x * BLIND_COUNT) % 1f < mix
            // Rows that set off one after another from the left.
            STAIRS -> x < mix * 2f - (y * BLIND_COUNT).toInt().toFloat() / BLIND_COUNT
            SQUARES -> mix > 0f && abs((x * CHECKER_COUNT) % 1f - 0.5f) <= mix / 2f &&
                abs((y * CHECKER_COUNT) % 1f - 0.5f) <= mix / 2f
            FRAME -> abs(x - 0.5f) >= (1f - mix) / 2f || abs(y - 0.5f) >= (1f - mix) / 2f
            COMB -> if ((x * BLIND_COUNT).toInt() % 2 == 0) y < mix else y >= 1f - mix
            DIAGONAL -> (x + y) / 2f < mix
            CLOCK -> ((atan2(dx, -dy) / (2f * PI.toFloat()) + 1f) % 1f) < mix
            CHECKER -> {
                val column = (x * CHECKER_COUNT).toInt()
                val row = (y * CHECKER_COUNT).toInt()
                (x * CHECKER_COUNT) % 1f < checkerProgress(column + row, mix)
            }
            HEART, STAR, HEXAGON -> {
                val scale = mix * outlineScale * sqrt(aspect * aspect + 1f) / 2f
                scale > 0f && TransitionOutline.holds(outline()!!, dx / scale, dy / scale)
            }
            CROSS -> abs(x - 0.5f) < mix / 2f || abs(y - 0.5f) < mix / 2f
            CORNERS -> (x <= mix / 2f || x >= 1f - mix / 2f) && (y <= mix / 2f || y >= 1f - mix / 2f) && mix > 0f
            BARS -> if ((y * BLIND_COUNT).toInt() % 2 == 0) x < mix else x >= 1f - mix
            RINGS -> (sqrt(dx * dx + dy * dy) / (sqrt(aspect * aspect + 1f) / 2f) * RING_COUNT) % 1f < mix
            FAN -> ((atan2(dx, -dy) / (2f * PI.toFloat()) + 1f) * FAN_COUNT) % 1f < mix
            DOTS -> {
                val u = (x * CHECKER_COUNT) % 1f - 0.5f
                val v = (y * CHECKER_COUNT) % 1f - 0.5f
                u * u * aspect * aspect + v * v < mix * mix * (aspect * aspect + 1f) / 4f
            }
            else -> false
        }
    }

    /** The outline of a shape that grows from the middle, or null for the other styles. */
    fun outline(): FloatArray? = when (this) {
        HEART -> TransitionOutline.heart
        STAR -> TransitionOutline.star
        HEXAGON -> TransitionOutline.hexagon
        else -> null
    }

    /** How far [outline] has to grow, in half diagonals, to take in the whole picture. */
    val outlineScale: Float by lazy { outline()?.let { 1.02f / TransitionOutline.inradius(it) } ?: 0f }

    companion object {
        const val BLIND_COUNT = 8
        const val CHECKER_COUNT = 6
        const val RING_COUNT = 5
        const val FAN_COUNT = 4
        const val ZIGZAG_TEETH = 6
        const val ZIGZAG_DEPTH = 0.15f

        /** Every other square opens in the first half, the rest in the second. */
        fun checkerProgress(cell: Int, mix: Float): Float =
            (if (cell % 2 == 0) mix * 2f else mix * 2f - 1f).coerceIn(0f, 1f)


        fun fromKey(key: String): TransitionStyle = entries.firstOrNull { it.key == key } ?: DISSOLVE
    }
}

/**
 * Outlines as x, y pairs round (0, 0), y downwards. Each can be seen whole from that point, so
 * growing it only ever takes more of the picture in.
 */
internal object TransitionOutline {
    val heart: FloatArray = FloatArray(80).also { out ->
        for (i in 0 until 40) {
            val t = 2.0 * PI * i / 40
            val s = sin(t)
            out[2 * i] = (16.0 * s * s * s / 17.0).toFloat()
            // Moved up by three units, so that the middle of the heart is at (0, 0).
            val up = 13.0 * cos(t) - 5.0 * cos(2 * t) - 2.0 * cos(3 * t) - cos(4 * t) + 3.0
            out[2 * i + 1] = (-up / 17.0).toFloat()
        }
    }

    private fun ringed(points: Int, radius: (Int) -> Double): FloatArray = FloatArray(points * 2).also { out ->
        for (i in 0 until points) {
            val t = 2.0 * PI * i / points
            out[2 * i] = (radius(i) * sin(t)).toFloat()
            out[2 * i + 1] = (-radius(i) * cos(t)).toFloat()
        }
    }

    val star: FloatArray = ringed(10) { if (it % 2 == 0) 1.0 else 0.5 }
    val hexagon: FloatArray = ringed(6) { 1.0 }

    /** The distance from (0, 0) to the nearest point of the outline. */
    fun inradius(outline: FloatArray): Float {
        var least = Float.MAX_VALUE
        val points = outline.size / 2
        for (i in 0 until points) {
            val ax = outline[2 * i]
            val ay = outline[2 * i + 1]
            val bx = outline[2 * ((i + 1) % points)] - ax
            val by = outline[2 * ((i + 1) % points) + 1] - ay
            val length = bx * bx + by * by
            val along = if (length > 0f) (-(ax * bx + ay * by) / length).coerceIn(0f, 1f) else 0f
            val px = ax + bx * along
            val py = ay + by * along
            least = minOf(least, sqrt(px * px + py * py))
        }
        return least
    }

    fun holds(outline: FloatArray, x: Float, y: Float): Boolean {
        var inside = false
        val points = outline.size / 2
        var j = points - 1
        for (i in 0 until points) {
            val yi = outline[2 * i + 1]
            val yj = outline[2 * j + 1]
            if ((yi > y) != (yj > y)) {
                val at = outline[2 * i] + (y - yi) / (yj - yi) * (outline[2 * j] - outline[2 * i])
                if (x < at) inside = !inside
            }
            j = i
        }
        return inside
    }
}

/** The transition running at one timeline instant; mix goes 0 (all outgoing) to 1 (all incoming). */
internal data class ActiveTransition(
    val style: TransitionStyle,
    val outgoing: ClipView,
    val incoming: ClipView,
    val mix: Float,
    val beforeCut: Boolean,
) {
    /** The clip that is not currently the base picture. */
    val partner: ClipView get() = if (beforeCut) incoming else outgoing

    /** Opacity of the partner drawn over the base picture. */
    val partnerAlpha: Float
        get() = when (style) {
            TransitionStyle.DISSOLVE, TransitionStyle.ZOOM, TransitionStyle.ZOOM_OUT -> if (beforeCut) mix else 1f - mix
            else -> 1f
        }
}

internal object ClipMotion {
    val inPresets = listOf(
        MotionPreset("fade", "Pudar"), MotionPreset("zoom_in", "Perbesar"), MotionPreset("zoom_out", "Perkecil"),
        MotionPreset("slide_left", "Ke kiri"), MotionPreset("slide_right", "Ke kanan"),
        MotionPreset("slide_up", "Ke atas"), MotionPreset("slide_down", "Ke bawah"),
        MotionPreset("rotate", "Miring"), MotionPreset("spin", "Berputar"), MotionPreset("bounce", "Pantul"),
    )
    val outPresets = inPresets
    val comboPresets = listOf(
        MotionPreset("pulse", "Denyut"), MotionPreset("shake", "Getar"), MotionPreset("swing", "Ayun"),
        MotionPreset("ken_burns_in", "Dorong masuk"), MotionPreset("ken_burns_out", "Tarik keluar"),
        MotionPreset("float", "Melayang"), MotionPreset("heartbeat", "Degup"), MotionPreset("spin_slow", "Putar pelan"),
    )

    private fun ease(p: Float): Float {
        val x = p.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** progress 0 = fully away, 1 = at rest. direction is +1 for entrances, -1 for exits. */
    private fun edge(key: String, progress: Float, direction: Float): Pose {
        val p = progress.coerceIn(0f, 1f)
        val away = 1f - ease(p)
        return when (key) {
            "fade" -> Pose(alpha = 1f - away)
            "zoom_in" -> Pose(scale = 1f - 0.5f * away, alpha = 1f - away)
            "zoom_out" -> Pose(scale = 1f + 0.5f * away, alpha = 1f - away)
            "slide_left" -> Pose(tx = away * direction)
            "slide_right" -> Pose(tx = -away * direction)
            "slide_up" -> Pose(ty = away * direction)
            "slide_down" -> Pose(ty = -away * direction)
            "rotate" -> Pose(angle = -90f * away * direction, alpha = 1f - away)
            "spin" -> Pose(angle = -360f * away * direction, scale = 1f - 0.8f * away, alpha = 1f - away * 0.5f)
            "bounce" -> Pose(
                scale = 1f - 0.6f * away + 0.18f * sin(p * PI.toFloat()),
                alpha = min(1f, p * 3f),
            )
            else -> Pose.IDENTITY
        }
    }

    private fun combo(key: String, local: Float, duration: Float): Pose {
        val tau = 2f * PI.toFloat()
        val progress = if (duration > 0f) (local / duration).coerceIn(0f, 1f) else 0f
        return when (key) {
            "pulse" -> Pose(scale = 1f + 0.06f * sin(tau * local))
            "shake" -> Pose(tx = 0.02f * sin(local * 40f), ty = 0.015f * sin(local * 33f))
            "swing" -> Pose(angle = 8f * sin(tau * local / 1.6f))
            "ken_burns_in" -> Pose(scale = 1f + 0.25f * progress)
            "ken_burns_out" -> Pose(scale = 1.25f - 0.25f * progress)
            "float" -> Pose(ty = 0.025f * sin(tau * local / 2f))
            "heartbeat" -> Pose(scale = 1f + 0.12f * max(0f, sin(tau * 1.2f * local)).pow(8))
            "spin_slow" -> Pose(angle = 360f * progress)
            else -> Pose.IDENTITY
        }
    }

    private fun legacy(clip: ClipView, local: Double): Pose {
        if (clip.animation.isEmpty()) return Pose.IDENTITY
        val t = ClipAnimation.sample(clip.animation, clip.duration, local)
        return Pose(tx = t.translationX, ty = t.translationY, scale = t.scale, alpha = t.opacity)
    }

    /** Fade-in/out envelope only; clip.opacity is applied separately by each renderer. */
    fun fadeEnvelope(clip: ClipView, local: Double): Float {
        val at = local.coerceAtLeast(0.0)
        val intro = if (clip.fadeIn <= 0.0) 1.0 else (at / clip.fadeIn).coerceIn(0.0, 1.0)
        val outro = if (clip.fadeOut <= 0.0) 1.0 else ((clip.duration - at) / clip.fadeOut).coerceIn(0.0, 1.0)
        return (intro * outro).toFloat()
    }

    /** User transform + presets + fades at [local] seconds into the clip (no transition). */
    fun sample(clip: ClipView, local: Double, fades: Boolean = true): Pose {
        val at = local.coerceIn(0.0, max(0.0, clip.duration))
        var pose = Pose(
            EditOps.motionAt(clip, "x", at).toFloat(), EditOps.motionAt(clip, "y", at).toFloat(),
            EditOps.motionAt(clip, "scale", at).toFloat(), EditOps.motionAt(clip, "rotation", at).toFloat(),
        )
        pose += legacy(clip, at)
        // In and out share the clip when their windows would overlap.
        val wantIn = if (clip.animIn.isEmpty()) 0.0 else clip.animInSec.coerceAtLeast(0.1)
        val wantOut = if (clip.animOut.isEmpty()) 0.0 else clip.animOutSec.coerceAtLeast(0.1)
        val fit = if (wantIn + wantOut > clip.duration && wantIn + wantOut > 0.0) clip.duration / (wantIn + wantOut) else 1.0
        val inWindow = wantIn * fit
        val outWindow = wantOut * fit
        if (inWindow > 0.0 && at < inWindow) pose += edge(clip.animIn, (at / inWindow).toFloat(), 1f)
        if (outWindow > 0.0 && at > clip.duration - outWindow) {
            pose += edge(clip.animOut, ((clip.duration - at) / outWindow).toFloat(), -1f)
        }
        if (clip.animCombo.isNotEmpty()) pose += combo(clip.animCombo, at.toFloat(), clip.duration.toFloat())
        if (fades) pose += Pose(alpha = fadeEnvelope(clip, at))
        return pose
    }

    /** The clip's own opacity at [local] seconds, keyframed or not; fades are separate. */
    fun opacity(clip: ClipView, local: Double): Float =
        EditOps.motionAt(clip, "opacity", local.coerceIn(0.0, max(0.0, clip.duration))).toFloat().coerceIn(0f, 1f)

    /** Keyframed opacity is applied with the pose, so the colour chain must not apply the plain one. */
    fun withoutKeyedOpacity(clip: ClipView): ClipView = if (clip.motionOpacity.isEmpty()) clip else clip.copy(opacity = 1.0)

    /** [clip] with its keyframed values at [local] seconds written into the plain fields. */
    fun posed(clip: ClipView, local: Double): ClipView {
        if (EditOps.keyframeTimes(clip).isEmpty()) return clip
        val at = local.coerceIn(0.0, max(0.0, clip.duration))
        return clip.copy(
            posX = EditOps.motionAt(clip, "x", at),
            posY = EditOps.motionAt(clip, "y", at),
            zoom = EditOps.motionAt(clip, "scale", at),
            angle = EditOps.motionAt(clip, "rotation", at),
            opacity = EditOps.motionAt(clip, "opacity", at),
            volume = EditOps.motionAt(clip, "volume", at),
        )
    }

    /** The extra pose a transition applies to [clipId] (outgoing or incoming). */
    fun transitionPose(active: ActiveTransition, clipId: String): Pose {
        val outgoing = clipId == active.outgoing.id
        if (!outgoing && clipId != active.incoming.id) return Pose.IDENTITY
        val m = active.mix.coerceIn(0f, 1f)
        return when (active.style) {
            TransitionStyle.FADE_BLACK -> Pose(alpha = abs(1f - 2f * m))
            TransitionStyle.FADE_WHITE -> Pose(white = 1f - abs(1f - 2f * m))
            TransitionStyle.SLIDE_LEFT -> Pose(tx = if (outgoing) -m else 1f - m)
            TransitionStyle.SLIDE_UP -> Pose(ty = if (outgoing) -m else 1f - m)
            TransitionStyle.ZOOM -> Pose(scale = 1f + 0.3f * if (outgoing) m else 1f - m)
            TransitionStyle.ZOOM_OUT -> Pose(scale = 1f - 0.3f * if (outgoing) m else 1f - m)
            TransitionStyle.SLIDE_RIGHT -> Pose(tx = if (outgoing) m else m - 1f)
            TransitionStyle.SLIDE_DOWN -> Pose(ty = if (outgoing) m else m - 1f)
            TransitionStyle.SLIDE_CORNER -> {
                val at = if (outgoing) -m else 1f - m
                Pose(tx = at, ty = at)
            }
            TransitionStyle.SPIN -> {
                val away = if (outgoing) m else 1f - m
                Pose(angle = (if (outgoing) 180f else -180f) * away, scale = max(0.05f, 1f - away))
            }
            // Dissolves and shapes leave both pictures where they are.
            else -> Pose.IDENTITY
        }
    }

    /** Full pose for a main-track picture at timeline second [time]. */
    fun at(clip: ClipView, time: Double, transition: ActiveTransition?): Pose {
        val base = sample(clip, time - clip.start)
        return if (transition == null) base else base + transitionPose(transition, clip.id)
    }

    fun activeTransition(project: EditProject, time: Double): ActiveTransition? {
        if (project.transitions.isEmpty()) return null
        for (boundary in EditOps.transitionBoundaries(project.clips)) {
            val cut = EditOps.transitionAt(project, boundary) ?: continue
            if (time < cut.atSec - cut.duration / 2.0 || time > cut.atSec + cut.duration / 2.0) continue
            return ActiveTransition(
                TransitionStyle.fromKey(cut.type), boundary.outgoing, boundary.incoming,
                EditOps.transitionMix(cut, time).toFloat(), time < boundary.atSec,
            )
        }
        return null
    }

    /** True when this clip's picture ever moves, fades, or changes because of a transition. */
    fun hasTransition(clip: ClipView, project: EditProject): Boolean =
        EditOps.transitionBoundaries(project.clips).any {
            (it.outgoing.id == clip.id || it.incoming.id == clip.id) && EditOps.transitionAt(project, it) != null
        }

    fun animates(clip: ClipView, project: EditProject): Boolean =
        clip.posX != 0.0 || clip.posY != 0.0 || clip.zoom != 1.0 || clip.angle != 0.0 ||
            clip.animation.isNotEmpty() || clip.animIn.isNotEmpty() || clip.animOut.isNotEmpty() ||
            clip.motionX.isNotEmpty() || clip.motionY.isNotEmpty() || clip.motionScale.isNotEmpty() ||
            clip.motionRotation.isNotEmpty() || clip.motionOpacity.isNotEmpty() ||
            clip.animCombo.isNotEmpty() || clip.fadeIn > 0.0 || clip.fadeOut > 0.0 ||
            hasTransition(clip, project)
}
