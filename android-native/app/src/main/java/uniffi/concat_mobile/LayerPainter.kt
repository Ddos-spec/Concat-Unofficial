package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A rotated rectangle on the canvas, used to hit-test drags in the preview. */
internal data class LayerBox(val cx: Float, val cy: Float, val halfW: Float, val halfH: Float, val angle: Float = 0f) {
    fun contains(x: Float, y: Float, slop: Float = 0f): Boolean {
        val rad = Math.toRadians(angle.toDouble())
        val dx = x - cx
        val dy = y - cy
        val localX = (cos(rad) * dx + sin(rad) * dy).toFloat()
        val localY = (-sin(rad) * dx + cos(rad) * dy).toFloat()
        return abs(localX) <= halfW + slop && abs(localY) <= halfH + slop
    }
}

internal data class TextFont(val key: String, val label: String, val family: String, val style: Int)

/**
 * Everything that is composited over the main picture: the transition partner, overlay
 * (picture-in-picture) clips, stickers and captions. The preview, the hardware exporter and the
 * software exporter all call [draw], so what you see is what is written.
 */
internal class LayerPainter(private val frames: FrameSource) {
    private val graded = HashMap<String, Triple<Bitmap, String, Bitmap>>()
    private val cuts = HashMap<String, Triple<Bitmap, CropRect, Bitmap>>()
    private val backdrops = HashMap<String, Triple<Bitmap, String, Bitmap>>()

    /** [includeTransition] is off when the caller composites the transition itself. */
    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        project: EditProject,
        time: Double,
        includeTransition: Boolean = true,
        /** The main clip on screen, when the caller drew it: its people go over the texts behind them. */
        base: ClipView? = null,
        /** True when the caller has put the texts behind people in place itself. */
        behindDone: Boolean = false,
    ) {
        if (includeTransition) drawTransitionPartner(canvas, width, height, project, time)
        val between = base != null && !behindDone && project.texts.any { it.behind && EditOps.textOpacity(it, time) > 0.0 }
        if (between && base != null) {
            drawBehind(canvas, width, height, project, time)
            val local = (time - base.start).coerceIn(0.0, base.duration)
            var pose = ClipMotion.sample(base, local)
            pose = pose.copy(alpha = pose.alpha * ClipMotion.opacity(base, local))
            val person = base.copy(cutout = PersonCutout.KEY)
            drawPicture(canvas, width, height, person, local, pose, fill = CanvasBackground.parse(base.background) == null)
        }
        activeOverlays(project, time).forEach { drawOverlay(canvas, width, height, AdjustLayer.applied(project, it, time), time) }
        project.texts.forEach {
            // An adjustment layer grades what is under it; it has no picture of its own.
            if (it.isAdjust) return@forEach
            val item = EditOps.posedText(it, time)
            if (item.stickerPlacement != null) drawSticker(canvas, width, height, item, time)
            else if (!item.behind || !(between || behindDone)) drawText(canvas, width, height, item, time)
        }
    }

    /** Only the texts that people stand in front of. */
    fun drawBehind(canvas: Canvas, width: Int, height: Int, project: EditProject, time: Double) {
        project.texts.filter { it.behind && it.stickerPlacement == null }
            .forEach { drawText(canvas, width, height, EditOps.posedText(it, time), time) }
    }

    /** The main-track frame under the layers, for a preview that has to mix with it. */
    fun drawBase(canvas: Canvas, width: Int, height: Int, clip: ClipView, time: Double) {
        val local = (time - clip.start).coerceIn(0.0, clip.duration)
        var pose = ClipMotion.sample(clip, local)
        pose = pose.copy(alpha = pose.alpha * ClipMotion.opacity(clip, local))
        val backdrop = CanvasBackground.parse(clip.background) != null
        if (backdrop) {
            val side = max(width, height).coerceAtMost(1920)
            drawBackdrop(canvas, width, height, clip, frames.frame(clip.sourcePath, EditOps.sampleSourceTime(clip, local), side))
        }
        drawPicture(canvas, width, height, clip, local, pose, fill = !backdrop)
    }

    fun drawTransitionPartner(canvas: Canvas, width: Int, height: Int, project: EditProject, time: Double) {
        val transition = ClipMotion.activeTransition(project, time) ?: return
        if (!transition.style.usesPartner) return
        val clip = AdjustLayer.applied(project, transition.partner, time)
        val local = (time - clip.start).coerceIn(0.0, max(0.0, clip.duration - 0.04))
        var pose = ClipMotion.sample(clip, local) + ClipMotion.transitionPose(transition, clip.id)
        pose = pose.copy(alpha = pose.alpha * transition.partnerAlpha * ClipMotion.opacity(clip, local))
        val save = canvas.save()
        clipToTransition(canvas, width.toFloat(), height.toFloat(), transition)
        if (CanvasBackground.parse(clip.background) == null) {
            drawPicture(canvas, width, height, clip, local, pose, fill = true)
        } else {
            // The transition moves the whole frame; the clip's own pose moves only the picture.
            val moved = ClipMotion.transitionPose(transition, clip.id)
            val shown = moved.alpha * transition.partnerAlpha
            canvas.translate(width * (0.5f + moved.tx), height * (0.5f + moved.ty))
            canvas.rotate(moved.angle)
            canvas.scale(moved.scale, moved.scale)
            canvas.translate(-width / 2f, -height / 2f)
            val frame = frames.frame(clip.sourcePath, EditOps.sampleSourceTime(clip, local), max(width, height).coerceAtMost(1920))
            drawBackdrop(canvas, width, height, clip, frame, shown)
            val own = ClipMotion.sample(clip, local)
            val picture = own.copy(alpha = own.alpha * shown * ClipMotion.opacity(clip, local), white = moved.white)
            drawPicture(canvas, width, height, clip, local, picture, fill = false)
        }
        canvas.restoreToCount(save)
    }

    /**
     * The canvas background of [clip]: its colour, or a soft copy of [frame] scaled to cover the
     * canvas. Draws nothing for a clip that fills the canvas itself.
     */
    fun drawBackdrop(canvas: Canvas, width: Int, height: Int, clip: ClipView, frame: Bitmap?, alpha: Float = 1f) {
        val background = CanvasBackground.parse(clip.background) ?: return
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val whole = RectF(0f, 0f, width.toFloat(), height.toFloat())
        if (background.blur == 0 || frame == null) {
            paint.color = background.rgb or 0xFF000000.toInt()
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
            canvas.drawRect(whole, paint)
            return
        }
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
        canvas.drawBitmap(softened(clip, frame, width, height, background.blur), null, whole, paint)
    }

    /** [frame] cut, turned and cropped to the canvas shape, then averaged down to a few pixels. */
    private fun softened(clip: ClipView, frame: Bitmap, width: Int, height: Int, level: Int): Bitmap {
        val key = "${frame.hashCode()}:$width:$height:$level:${clip.crop}:${clip.mirror}:${clip.rotationDeg}"
        backdrops[clip.id]?.let { (from, cached, result) -> if (from === frame && cached == key) return result }
        val kept = cut(clip, frame)
        val turn = Matrix().apply {
            postScale(if (Framing.mirrorX(clip)) -1f else 1f, if (Framing.mirrorY(clip)) -1f else 1f)
            postRotate(Framing.degrees(clip).toFloat())
        }
        val upright = Bitmap.createBitmap(kept, 0, 0, kept.width, kept.height, turn, true)
        val scale = max(width.toFloat() / upright.width, height.toFloat() / upright.height)
        val cropW = (width / scale).roundToInt().coerceIn(1, upright.width)
        val cropH = (height / scale).roundToInt().coerceIn(1, upright.height)
        var small = Bitmap.createBitmap(upright, (upright.width - cropW) / 2, (upright.height - cropH) / 2, cropW, cropH)
        val long = 64 shr (level - 1)
        // Halving keeps every pixel in the average; one big step would only pick a few.
        while (max(small.width, small.height) > long * 2) {
            small = Bitmap.createScaledBitmap(small, (small.width / 2).coerceAtLeast(1), (small.height / 2).coerceAtLeast(1), true)
        }
        val down = long.toFloat() / max(small.width, small.height)
        if (down < 1f) {
            small = Bitmap.createScaledBitmap(
                small,
                (small.width * down).roundToInt().coerceAtLeast(1),
                (small.height * down).roundToInt().coerceAtLeast(1),
                true,
            )
        }
        backdrops[clip.id] = Triple(frame, key, small)
        return small
    }

    fun drawOverlay(canvas: Canvas, width: Int, height: Int, clip: ClipView, time: Double) {
        val local = (time - clip.start).coerceIn(0.0, clip.duration)
        var pose = ClipMotion.sample(clip, local)
        pose = pose.copy(alpha = pose.alpha * ClipMotion.opacity(clip, local))
        drawPicture(canvas, width, height, clip, local, pose, fill = false)
    }

    /**
     * Draw one clip's frame. [fill] centre-crops to the canvas like the main track; otherwise the
     * picture is fitted inside it (overlays), and [pose] moves and scales that box.
     */
    fun drawPicture(
        canvas: Canvas,
        width: Int,
        height: Int,
        clip: ClipView,
        local: Double,
        pose: Pose,
        fill: Boolean,
    ) {
        if (pose.alpha <= 0.004f) return
        @Suppress("NAME_SHADOWING")
        val clip = EditOps.reframedAt(clip, local)
        val at = EditOps.sampleSourceTime(clip, local)
        val side = max(width, height).coerceAtMost(1920)
        val source = when {
            clip.cutout == PersonCutout.KEY -> frames.cutout(clip.sourcePath, at, side)
            clip.bodyFx.isNotEmpty() -> frames.body(clip.sourcePath, at, side, clip.bodyFx)
            clip.smooth && EditOps.isSlowed(clip) && !MediaKind.isPhoto(clip.sourcePath) ->
                frames.between(clip.sourcePath, at, side)
            else -> frames.frame(clip.sourcePath, at, side)
        } ?: return
        // Stepped, so frames with the same correction share one graded bitmap.
        val gain = (flickerGain(clip, local) * 200f).roundToInt() / 200f
        val bitmap = grade(clip, cut(clip, source), gain)
        val turned = ((clip.rotationDeg % 180) + 180) % 180 != 0
        val orientedW = if (turned) bitmap.height else bitmap.width
        val orientedH = if (turned) bitmap.width else bitmap.height
        val sx = width.toFloat() / orientedW
        val sy = height.toFloat() / orientedH
        val base = if (fill) max(sx, sy) else min(sx, sy)
        val save = canvas.save()
        canvas.translate(width * (0.5f + pose.tx), height * (0.5f + pose.ty))
        canvas.rotate(pose.angle)
        canvas.scale(pose.scale, pose.scale)
        if (fill) canvas.clipRect(-width / 2f, -height / 2f, width / 2f, height / 2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = (pose.alpha.coerceIn(0f, 1f) * 255).roundToInt()
        canvas.save()
        canvas.rotate(clip.rotationDeg.toFloat())
        val flipX = clip.mirror.equals("Horizontal", true) || clip.mirror.equals("Both", true)
        val flipY = clip.mirror.equals("Vertical", true) || clip.mirror.equals("Both", true)
        canvas.scale(if (flipX) -1f else 1f, if (flipY) -1f else 1f)
        val drawW = bitmap.width * base
        val drawH = bitmap.height * base
        val box = RectF(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
        val mode = Blend.of(clip)
        if (mode == PorterDuff.Mode.MULTIPLY) {
            // Android's MULTIPLY also multiplies the alphas. Laying the picture over white first
            // makes see-through parts leave what is below as it was.
            canvas.saveLayer(box, Paint().apply { xfermode = PorterDuffXfermode(mode) })
            canvas.drawRect(box, Paint().apply { color = Color.WHITE })
            canvas.drawBitmap(bitmap, null, box, paint)
            canvas.restore()
        } else {
            if (mode != null) paint.xfermode = PorterDuffXfermode(mode)
            canvas.drawBitmap(bitmap, null, box, paint)
        }
        canvas.restore()
        if (pose.white > 0f) {
            val flash = Paint().apply {
                color = Color.WHITE
                alpha = (pose.white.coerceIn(0f, 1f) * pose.alpha.coerceIn(0f, 1f) * 255).roundToInt()
            }
            val w = if (fill) width.toFloat() else orientedW * base
            val h = if (fill) height.toFloat() else orientedH * base
            canvas.drawRect(-w / 2f, -h / 2f, w / 2f, h / 2f, flash)
        }
        canvas.restoreToCount(save)
    }

    /** The clip's crop of a decoded frame, cached so the grade cache below keeps hitting. */
    private fun cut(clip: ClipView, source: Bitmap): Bitmap {
        val rect = Framing.sourceCrop(clip) ?: return source
        cuts[clip.id]?.let { (from, cached, result) -> if (from === source && cached == rect) return result }
        val w = (source.width * rect.width).roundToInt().coerceIn(1, source.width)
        val h = (source.height * rect.height).roundToInt().coerceIn(1, source.height)
        val left = (source.width * rect.left).roundToInt().coerceIn(0, source.width - w)
        val top = (source.height * rect.top).roundToInt().coerceIn(0, source.height - h)
        val result = Bitmap.createBitmap(source, left, top, w, h)
        cuts[clip.id] = Triple(source, rect, result)
        return result
    }

    /** Adjust sliders, filter, mask and chroma key for a layer frame, cached per clip. */
    private fun grade(clip: ClipView, source: Bitmap, gain: Float): Bitmap {
        val params = ColorGrade.params(clip)
        val look = PackArt.table(clip.filterName)
        val tool = ColorTools.table(clip.curves, clip.hsl)
        val plain = look == null && tool == null && params.isIdentity && clip.brightness == 0f && clip.contrast == 0f &&
            clip.saturation == 0f && clip.mask.isEmpty() && clip.chroma.isEmpty()
        val lamp = Lamp.parse(clip.light)
        if (plain && lamp == null && gain == 1f) return source
        val key = "${clip.filterName}:${clip.filterIntensity}:${params.hashCode()}:${clip.brightness}:${clip.contrast}:${clip.saturation}:${clip.mask}:${clip.chroma}:${clip.curves}:${clip.hsl}:${clip.light}:$gain"
        graded[clip.id]?.let { (from, cachedKey, result) -> if (from === source && cachedKey == key) return result }
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val rgb = FloatArray(3)
        val shape = MaskShape.parse(clip.mask)
        val sat = 1f + clip.saturation / 100f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val color = pixels[i]
                val red = Color.red(color)
                val green = Color.green(color)
                val blue = Color.blue(color)
                if (!EditOps.keepPixel(clip, x, y, w, h, red, green, blue)) {
                    pixels[i] = 0
                    continue
                }
                var r = red / 255f
                var g = green / 255f
                var b = blue / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                r = lum + (r - lum) * sat
                g = lum + (g - lum) * sat
                b = lum + (b - lum) * sat
                val contrast = 1f + clip.contrast
                rgb[0] = ((r - 0.5f) * contrast + 0.5f + clip.brightness).coerceIn(0f, 1f)
                rgb[1] = ((g - 0.5f) * contrast + 0.5f + clip.brightness).coerceIn(0f, 1f)
                rgb[2] = ((b - 0.5f) * contrast + 0.5f + clip.brightness).coerceIn(0f, 1f)
                if (look != null) PackArt.apply(look, clip.filterIntensity, rgb)
                if (tool != null) PackArt.apply(tool, 1f, rgb)
                if (!params.isIdentity) ColorGrade.pixel(rgb, params, (x + 0.5f) / w, (y + 0.5f) / h)
                lightPixel(rgb, lamp, gain, x + 0.5f, y + 0.5f, w, h)
                val covered = shape?.coverage(x + 0.5f, y + 0.5f, w, h) ?: 1f
                pixels[i] = Color.argb(
                    (Color.alpha(color) * covered).roundToInt(),
                    (rgb[0] * 255f).roundToInt(),
                    (rgb[1] * 255f).roundToInt(),
                    (rgb[2] * 255f).roundToInt(),
                )
            }
        }
        val result = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        graded[clip.id] = Triple(source, key, result)
        return result
    }

    private fun drawSticker(canvas: Canvas, width: Int, height: Int, item: TextOverlayItem, time: Double) {
        val placement = item.stickerPlacement ?: return
        var opacity = EditOps.textOpacity(item, time).toFloat()
        if (opacity <= 0f) return
        val motion = kinetic(item, time)
        var edge = min(width, height) * placement.scale
        var cy = height * placement.y
        if (motion != null) {
            opacity *= motion.alpha
            edge *= motion.scale
            cy += motion.offsetYEm * edge * 0.5f
        }
        val cx = width * placement.x
        val since = max(0.0, time - item.startSec)
        edge *= StickerMotion.scale(item.animation, since)
        val save = canvas.save()
        canvas.rotate(item.rotation.toFloat() + StickerMotion.turn(item.animation, since), cx, cy)
        StickerAssets.draw(canvas, placement, cx, cy, edge, opacity, since)
        canvas.restoreToCount(save)
    }

    private fun drawText(canvas: Canvas, width: Int, height: Int, item: TextOverlayItem, time: Double) {
        var opacity = EditOps.textOpacity(item, time).toFloat()
        if (opacity <= 0f || item.text.isEmpty()) return
        val motion = kinetic(item, time)
        if (motion != null) opacity *= motion.alpha
        if (opacity <= 0.004f) return
        val preset = preset(item)
        val paint = textPaint(item, height)
        val size = paint.textSize
        val text = SpannableString(item.text)
        if (preset == KineticPreset.TYPEWRITER && motion != null && motion.revealFraction < 1f) {
            val shown = ceil(item.text.length * motion.revealFraction).toInt().coerceIn(0, item.text.length)
            if (shown < item.text.length) {
                text.setSpan(ForegroundColorSpan(Color.TRANSPARENT), shown, item.text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val layout = layout(text, paint, width)
        val textWidth = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
        val textHeight = layout.height.toFloat()
        val curve = item.curve.coerceIn(-1f, 1f)
        val sag = arcSag(textWidth, curve)
        // Typed-out text stops here; a bent line is drawn from the plain string, without spans.
        val visible = if (preset == KineticPreset.TYPEWRITER && motion != null) {
            ceil(item.text.length * motion.revealFraction).toInt().coerceIn(0, item.text.length)
        } else {
            item.text.length
        }
        fun words() {
            if (curve == 0f) layout.draw(canvas) else drawArc(canvas, layout, item.text, visible, paint, curve)
        }
        val save = canvas.save()
        canvas.translate(
            (width * item.x).toFloat(),
            (height * item.y).toFloat() + (motion?.offsetYEm ?: 0f) * size,
        )
        canvas.rotate(item.rotation.toFloat())
        val zoom = motion?.scale ?: 1f
        canvas.scale(zoom, zoom)
        val plate = RectF(
            -textWidth / 2f - size * 0.35f, -textHeight / 2f - sag / 2f - size * 0.12f,
            textWidth / 2f + size * 0.35f, textHeight / 2f + sag / 2f + size * 0.12f,
        )
        if (Color.alpha(item.backgroundColor) > 0) {
            val back = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = item.backgroundColor
                alpha = (Color.alpha(item.backgroundColor) * opacity).roundToInt()
            }
            canvas.drawRoundRect(plate, size * 0.25f, size * 0.25f, back)
        }
        if (motion != null && motion.plateAlpha > 0f) {
            val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFC400.toInt()
                alpha = (motion.plateAlpha * opacity * 190).roundToInt()
            }
            canvas.drawRect(plate, mark)
        }
        // An arch drops its ends, so the whole is lifted by half of that drop to stay centred.
        canvas.translate(-layout.width / 2f, -textHeight / 2f - if (curve > 0f) sag / 2f else -sag / 2f)
        val fill = item.colorArgb
        val fillAlpha = (Color.alpha(fill) * opacity).roundToInt().coerceIn(0, 255)
        if (item.glow > 0f) {
            val strength = item.glow.coerceIn(0f, 1f)
            val tint = (if (item.glowColor != 0) item.glowColor else fill) or 0xFF000000.toInt()
            paint.color = tint
            paint.alpha = (255 * opacity).roundToInt().coerceIn(0, 255)
            paint.setShadowLayer(size * (0.12f + 0.4f * strength), 0f, 0f, tint)
            repeat(if (strength > 0.5f) 3 else 2) { words() }
            paint.clearShadowLayer()
        }
        if (item.strokeWidth > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = size * 0.28f * item.strokeWidth.coerceIn(0f, 1f)
            paint.color = item.strokeColor
            paint.alpha = (Color.alpha(item.strokeColor) * opacity).roundToInt().coerceIn(0, 255)
            words()
            paint.style = Paint.Style.FILL
        }
        paint.color = fill
        paint.alpha = fillAlpha
        if (motion != null && motion.glow > 0f) {
            paint.setShadowLayer(size * 0.45f * motion.glow, 0f, 0f, fill)
        } else if (item.shadow > 0f) {
            val s = item.shadow.coerceIn(0f, 1f)
            paint.setShadowLayer(size * (0.04f + 0.10f * s), size * 0.08f * s, size * 0.08f * s, Color.argb((220 * opacity).roundToInt(), 0, 0, 0))
        }
        words()
        if (preset == KineticPreset.KARAOKE && motion != null && curve == 0f) {
            paint.clearShadowLayer()
            paint.color = 0xFFFFD400.toInt()
            paint.alpha = fillAlpha
            val chars = SoftwareText.karaokeChars(item.text, item.wordStarts, time - item.startSec)
            var remaining = (0 until layout.lineCount).sumOf { layout.getLineWidth(it).toDouble() }.toFloat() * motion.revealFraction
            if (chars != null) {
                // Transcribed captions light up with the words themselves.
                remaining = 0f
                for (line in 0 until layout.lineCount) {
                    if (layout.getLineStart(line) >= chars) break
                    val left = layout.getLineLeft(line)
                    val right = if (chars >= layout.getLineEnd(line)) left + layout.getLineWidth(line) else layout.getPrimaryHorizontal(chars)
                    canvas.save()
                    canvas.clipRect(left, layout.getLineTop(line).toFloat(), right, layout.getLineBottom(line).toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                }
            }
            for (line in 0 until layout.lineCount) {
                if (remaining <= 0f) break
                val lineWidth = layout.getLineWidth(line)
                val left = layout.getLineLeft(line)
                canvas.save()
                canvas.clipRect(left, layout.getLineTop(line).toFloat(), left + min(remaining, lineWidth), layout.getLineBottom(line).toFloat())
                layout.draw(canvas)
                canvas.restore()
                remaining -= lineWidth
            }
        }
        canvas.restoreToCount(save)
    }

    companion object {
        val fonts = listOf(
            TextFont("sans", "Tebal", "sans-serif", Typeface.BOLD),
            TextFont("black", "Hitam", "sans-serif-black", Typeface.NORMAL),
            TextFont("light", "Tipis", "sans-serif-light", Typeface.NORMAL),
            TextFont("condensed", "Ramping", "sans-serif-condensed", Typeface.BOLD),
            TextFont("serif", "Serif", "serif", Typeface.BOLD),
            TextFont("italic", "Miring", "serif", Typeface.BOLD_ITALIC),
            TextFont("mono", "Mesin tik", "monospace", Typeface.BOLD),
            TextFont("cursive", "Sambung", "cursive", Typeface.BOLD),
            TextFont("casual", "Santai", "casual", Typeface.NORMAL),
            TextFont("caps", "Kapital kecil", "sans-serif-smallcaps", Typeface.BOLD),
        )

        /** How much lower the ends of a bent line of [width] sit than its middle. */
        fun arcSag(width: Float, curve: Float): Float {
            val sweep = abs(curve) * PI.toFloat()
            return if (sweep < 0.001f) 0f else width / sweep * (1f - cos(sweep / 2f))
        }

        /** Each line of [layout] on its own arc, showing only the first [visible] characters. */
        private fun drawArc(canvas: Canvas, layout: StaticLayout, text: String, visible: Int, paint: Paint, curve: Float) {
            val sweep = abs(curve) * PI.toFloat()
            val degrees = abs(curve) * 180f
            for (line in 0 until layout.lineCount) {
                val start = layout.getLineStart(line)
                val whole = text.substring(start, layout.getLineEnd(line)).trimEnd()
                val shown = whole.take((visible - start).coerceAtLeast(0))
                if (shown.isEmpty()) continue
                // The arc is as long as the whole line, so typed-out words stay where they will be.
                val radius = paint.measureText(whole) / sweep
                val x = layout.width / 2f
                val baseline = layout.getLineBaseline(line).toFloat()
                val y = if (curve > 0f) baseline + radius else baseline - radius
                val path = Path()
                val circle = RectF(x - radius, y - radius, x + radius, y + radius)
                if (curve > 0f) path.addArc(circle, -90f - degrees / 2f, degrees)
                else path.addArc(circle, 90f + degrees / 2f, -degrees)
                canvas.drawTextOnPath(shown, path, 0f, 0f, paint)
            }
        }

        fun typeface(key: String): Typeface {
            PackArt.typeface(key)?.let { return it }
            val font = fonts.firstOrNull { it.key == key } ?: fonts.first()
            return Typeface.create(font.family, font.style)
        }

        fun preset(item: TextOverlayItem): KineticPreset? =
            KineticPreset.entries.firstOrNull { it.name == item.animation }

        private fun kinetic(item: TextOverlayItem, time: Double): KineticSample? {
            val preset = preset(item) ?: return null
            return SoftwareText.sampleKinetic(preset, max(0.0, time - item.startSec), item.durationSec, item.text.length)
        }

        private fun textPaint(item: TextOverlayItem, height: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = (height * 0.045f * item.scale.toFloat()).coerceAtLeast(8f)
            typeface = typeface(item.font)
            color = item.colorArgb
        }

        private fun layout(text: CharSequence, paint: TextPaint, width: Int): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, (width * 0.9f).roundToInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(true)
                .build()

        fun activeOverlays(project: EditProject, time: Double): List<ClipView> =
            TimelineOps.overlayClips(project.clips).filter { time >= it.start && time < it.start + it.duration }

        fun textBox(item: TextOverlayItem, width: Int, height: Int): LayerBox {
            item.stickerPlacement?.let {
                val half = min(width, height) * it.scale / 2f
                return LayerBox(width * it.x, height * it.y, half, half, item.rotation.toFloat())
            }
            val layout = layout(item.text.ifEmpty { " " }, textPaint(item, height), width)
            val textWidth = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
            return LayerBox(
                (width * item.x).toFloat(), (height * item.y).toFloat(),
                textWidth / 2f, (layout.height + arcSag(textWidth, item.curve.coerceIn(-1f, 1f))) / 2f, item.rotation.toFloat(),
            )
        }

        /** The box of an overlay whose source is [aspect] (width / height) before crop and rotation. */
        fun overlayBox(clip: ClipView, aspect: Float, width: Int, height: Int): LayerBox {
            val turned = ((clip.rotationDeg % 180) + 180) % 180 != 0
            val kept = Framing.croppedAspect(clip, aspect)
            val oriented = if (turned) 1f / kept else kept
            val canvasAspect = width.toFloat() / height
            val w = if (oriented > canvasAspect) width.toFloat() else height * oriented
            val h = if (oriented > canvasAspect) width / oriented else height.toFloat()
            val zoom = clip.zoom.toFloat()
            return LayerBox(
                width * (0.5f + clip.posX.toFloat()), height * (0.5f + clip.posY.toFloat()),
                w * zoom / 2f, h * zoom / 2f, clip.angle.toFloat(),
            )
        }
    }
}

/** Composites [LayerPainter] output onto the software exporter's signed RGB frames. */
/** How an overlay mixes with what is under it; the empty key lays it over normally. */
internal object Blend {
    val modes = listOf(
        "" to "Normal", "multiply" to "Kali", "screen" to "Layar", "overlay" to "Overlay",
        "darken" to "Gelapkan", "lighten" to "Terangkan", "add" to "Tambah",
    )

    /** Only overlays mix; the main track is the bottom of the stack. */
    fun of(clip: ClipView): PorterDuff.Mode? = if (clip.lane == 0u) null else when (clip.blend.lowercase()) {
        "multiply" -> PorterDuff.Mode.MULTIPLY
        "screen" -> PorterDuff.Mode.SCREEN
        "overlay" -> PorterDuff.Mode.OVERLAY
        "darken" -> PorterDuff.Mode.DARKEN
        "lighten" -> PorterDuff.Mode.LIGHTEN
        "add" -> PorterDuff.Mode.ADD
        else -> null
    }

    /** True when a layer showing at [time] needs the picture under it to be drawn. */
    fun active(project: EditProject, time: Double): Boolean =
        LayerPainter.activeOverlays(project, time).any { of(it) != null }
}

internal class LayerCompositor(private val painter: LayerPainter) {
    private var bitmap: Bitmap? = null

    fun apply(picture: org.jcodec.common.model.Picture, project: EditProject, time: Double) {
        val hasLayers = LayerPainter.activeOverlays(project, time).isNotEmpty() ||
            project.texts.any { EditOps.textOpacity(it, time) > 0.0 }
        if (!hasLayers) return
        val width = picture.width
        val height = picture.height
        if (width < 2 || height < 2) return
        val raster = bitmap?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        val overlay = IntArray(width * height)
        val rgb = picture.getPlaneData(0)
        val behind = project.texts.any { it.behind && it.stickerPlacement == null && EditOps.textOpacity(it, time) > 0.0 }
        if (behind) {
            // The people are found on the finished frame, so their outline matches it exactly.
            for (i in overlay.indices) {
                overlay[i] = Color.rgb(rgb[i * 3].toInt() + 128, rgb[i * 3 + 1].toInt() + 128, rgb[i * 3 + 2].toInt() + 128)
            }
            raster.setPixels(overlay, 0, width, 0, 0, width, height)
            val person = PersonCutout.mask(raster)
            raster.eraseColor(Color.TRANSPARENT)
            painter.drawBehind(Canvas(raster), width, height, project, time)
            raster.getPixels(overlay, 0, width, 0, 0, width, height)
            for (i in overlay.indices) {
                val alpha = Color.alpha(overlay[i])
                if (alpha == 0) continue
                val kept = (alpha * (1f - person.alpha(i % width, i / width, width, height))).roundToInt()
                overlay[i] = (overlay[i] and 0x00FFFFFF) or (kept shl 24)
            }
            lay(overlay, rgb)
        }
        // A mixing layer has to see the frame it mixes with, so that frame goes into the raster first.
        if (Blend.active(project, time)) {
            for (i in overlay.indices) {
                overlay[i] = Color.rgb(rgb[i * 3].toInt() + 128, rgb[i * 3 + 1].toInt() + 128, rgb[i * 3 + 2].toInt() + 128)
            }
            raster.setPixels(overlay, 0, width, 0, 0, width, height)
        } else {
            raster.eraseColor(Color.TRANSPARENT)
        }
        painter.draw(Canvas(raster), width, height, project, time, includeTransition = false, behindDone = behind)
        raster.getPixels(overlay, 0, width, 0, 0, width, height)
        lay(overlay, rgb)
    }

    /** Alpha-composites ARGB [overlay] onto the frame's signed RGB bytes. */
    private fun lay(overlay: IntArray, rgb: ByteArray) {
        for (i in overlay.indices) {
            val pixel = overlay[i]
            val alpha = Color.alpha(pixel)
            if (alpha == 0) continue
            val offset = i * 3
            val inverse = 255 - alpha
            for (channel in 0..2) {
                val background = rgb[offset + channel].toInt() + 128
                val foreground = when (channel) { 0 -> Color.red(pixel); 1 -> Color.green(pixel); else -> Color.blue(pixel) }
                rgb[offset + channel] = (((background * inverse + foreground * alpha + 127) / 255) - 128).toByte()
            }
        }
    }
}

/** The region of the canvas where a shaped transition shows the incoming picture; see [TransitionStyle.reveals]. */
internal fun transitionShape(style: TransitionStyle, mix: Float, width: Float, height: Float): Path {
    val path = Path()
    fun rect(left: Float, top: Float, right: Float, bottom: Float) {
        if (right > left && bottom > top) path.addRect(left, top, right, bottom, Path.Direction.CW)
    }
    val cx = width / 2f
    val cy = height / 2f
    val reach = hypot(width, height) / 2f
    when (style) {
        TransitionStyle.WIPE -> rect(width * (1f - mix), 0f, width, height)
        TransitionStyle.WIPE_RIGHT -> rect(0f, 0f, width * mix, height)
        TransitionStyle.WIPE_UP -> rect(0f, height * (1f - mix), width, height)
        TransitionStyle.WIPE_DOWN -> rect(0f, 0f, width, height * mix)
        TransitionStyle.CIRCLE -> if (mix > 0f) path.addCircle(cx, cy, reach * mix, Path.Direction.CW)
        TransitionStyle.CIRCLE_CLOSE -> {
            path.fillType = Path.FillType.EVEN_ODD
            rect(0f, 0f, width, height)
            if (mix < 1f) path.addCircle(cx, cy, reach * (1f - mix), Path.Direction.CW)
        }
        TransitionStyle.DIAMOND -> if (mix > 0f) {
            path.moveTo(cx - mix * width, cy)
            path.lineTo(cx, cy - mix * height)
            path.lineTo(cx + mix * width, cy)
            path.lineTo(cx, cy + mix * height)
            path.close()
        }
        TransitionStyle.SPLIT -> rect(width * (0.5f - mix / 2f), 0f, width * (0.5f + mix / 2f), height)
        TransitionStyle.SPLIT_UP -> rect(0f, height * (0.5f - mix / 2f), width, height * (0.5f + mix / 2f))
        TransitionStyle.SLATS -> for (i in 0 until TransitionStyle.BLIND_COUNT) {
            val slat = height / TransitionStyle.BLIND_COUNT
            rect(0f, i * slat, width, (i + mix) * slat)
        }
        TransitionStyle.ZIGZAG -> if (mix > 0f) {
            // Twice as many points as teeth: the edge is farthest back where a tooth begins.
            val points = TransitionStyle.ZIGZAG_TEETH * 2
            path.moveTo(-width, 0f)
            for (i in 0..points) {
                val back = if (i % 2 == 0) TransitionStyle.ZIGZAG_DEPTH else 0f
                path.lineTo((mix * (1f + TransitionStyle.ZIGZAG_DEPTH) - back) * width, height * i / points)
            }
            path.lineTo(-width, height)
            path.close()
        }
        TransitionStyle.CORNER_CIRCLE -> if (mix > 0f) path.addCircle(0f, 0f, reach * 2f * mix, Path.Direction.CW)
        TransitionStyle.DIAMONDS -> if (mix > 0f) {
            val across = width / TransitionStyle.CHECKER_COUNT
            val down = height / TransitionStyle.CHECKER_COUNT
            for (row in 0 until TransitionStyle.CHECKER_COUNT) {
                for (column in 0 until TransitionStyle.CHECKER_COUNT) {
                    val x = (column + 0.5f) * across
                    val y = (row + 0.5f) * down
                    path.moveTo(x - mix * across, y)
                    path.lineTo(x, y - mix * down)
                    path.lineTo(x + mix * across, y)
                    path.lineTo(x, y + mix * down)
                    path.close()
                }
            }
        }
        TransitionStyle.STAIRS -> for (i in 0 until TransitionStyle.BLIND_COUNT) {
            val step = height / TransitionStyle.BLIND_COUNT
            val reached = (mix * 2f - i.toFloat() / TransitionStyle.BLIND_COUNT).coerceAtMost(1f)
            rect(0f, i * step, width * reached, (i + 1) * step)
        }
        TransitionStyle.SQUARES -> {
            val across = width / TransitionStyle.CHECKER_COUNT
            val down = height / TransitionStyle.CHECKER_COUNT
            for (row in 0 until TransitionStyle.CHECKER_COUNT) {
                for (column in 0 until TransitionStyle.CHECKER_COUNT) {
                    val x = (column + 0.5f) * across
                    val y = (row + 0.5f) * down
                    rect(x - mix * across / 2f, y - mix * down / 2f, x + mix * across / 2f, y + mix * down / 2f)
                }
            }
        }
        TransitionStyle.FRAME -> {
            rect(0f, 0f, width * mix / 2f, height)
            rect(width * (1f - mix / 2f), 0f, width, height)
            rect(0f, 0f, width, height * mix / 2f)
            rect(0f, height * (1f - mix / 2f), width, height)
        }
        TransitionStyle.COMB -> for (i in 0 until TransitionStyle.BLIND_COUNT) {
            val tooth = width / TransitionStyle.BLIND_COUNT
            if (i % 2 == 0) rect(i * tooth, 0f, (i + 1) * tooth, height * mix)
            else rect(i * tooth, height * (1f - mix), (i + 1) * tooth, height)
        }
        TransitionStyle.BLINDS -> for (i in 0 until TransitionStyle.BLIND_COUNT) {
            val slat = width / TransitionStyle.BLIND_COUNT
            rect(i * slat, 0f, (i + mix) * slat, height)
        }
        TransitionStyle.DIAGONAL -> if (mix > 0f) {
            path.moveTo(0f, 0f)
            path.lineTo(2f * mix * width, 0f)
            path.lineTo(0f, 2f * mix * height)
            path.close()
        }
        TransitionStyle.CLOCK -> if (mix >= 0.999f) {
            rect(0f, 0f, width, height)
        } else if (mix > 0f) {
            path.moveTo(cx, cy)
            path.arcTo(cx - reach, cy - reach, cx + reach, cy + reach, -90f, 360f * mix, false)
            path.close()
        }
        TransitionStyle.CHECKER -> {
            val count = TransitionStyle.CHECKER_COUNT
            for (row in 0 until count) {
                for (column in 0 until count) {
                    val open = TransitionStyle.checkerProgress(column + row, mix)
                    rect(
                        column * width / count, row * height / count,
                        (column + open) * width / count, (row + 1) * height / count,
                    )
                }
            }
        }
        TransitionStyle.HEART, TransitionStyle.STAR, TransitionStyle.HEXAGON -> {
            val outline = style.outline()!!
            val scale = mix * style.outlineScale * reach
            if (scale > 0f) {
                path.moveTo(cx + outline[0] * scale, cy + outline[1] * scale)
                for (i in 1 until outline.size / 2) {
                    path.lineTo(cx + outline[2 * i] * scale, cy + outline[2 * i + 1] * scale)
                }
                path.close()
            }
        }
        TransitionStyle.CROSS -> {
            rect(width * (0.5f - mix / 2f), 0f, width * (0.5f + mix / 2f), height)
            rect(0f, height * (0.5f - mix / 2f), width, height * (0.5f + mix / 2f))
        }
        TransitionStyle.CORNERS -> {
            val w = width * mix / 2f
            val h = height * mix / 2f
            rect(0f, 0f, w, h)
            rect(width - w, 0f, width, h)
            rect(0f, height - h, w, height)
            rect(width - w, height - h, width, height)
        }
        TransitionStyle.BARS -> for (i in 0 until TransitionStyle.BLIND_COUNT) {
            val top = i * height / TransitionStyle.BLIND_COUNT
            val bottom = (i + 1) * height / TransitionStyle.BLIND_COUNT
            if (i % 2 == 0) rect(0f, top, width * mix, bottom) else rect(width * (1f - mix), top, width, bottom)
        }
        TransitionStyle.RINGS -> {
            // Circles inside one another: with even-odd filling every other band is left open.
            path.fillType = Path.FillType.EVEN_ODD
            for (i in 0 until TransitionStyle.RING_COUNT) {
                val step = reach / TransitionStyle.RING_COUNT
                if (i > 0) path.addCircle(cx, cy, i * step, Path.Direction.CW)
                if (mix > 0f) path.addCircle(cx, cy, (i + mix) * step, Path.Direction.CW)
            }
            if (mix <= 0f) path.reset()
        }
        TransitionStyle.FAN -> if (mix >= 0.999f) {
            rect(0f, 0f, width, height)
        } else if (mix > 0f) {
            val blade = 360f / TransitionStyle.FAN_COUNT
            for (i in 0 until TransitionStyle.FAN_COUNT) {
                path.moveTo(cx, cy)
                path.arcTo(cx - reach, cy - reach, cx + reach, cy + reach, -90f + i * blade, blade * mix, false)
                path.close()
            }
        }
        TransitionStyle.DOTS -> if (mix > 0f) {
            val cellW = width / TransitionStyle.CHECKER_COUNT
            val cellH = height / TransitionStyle.CHECKER_COUNT
            val radius = mix * hypot(cellW, cellH) / 2f
            for (row in 0 until TransitionStyle.CHECKER_COUNT) {
                for (column in 0 until TransitionStyle.CHECKER_COUNT) {
                    path.addCircle((column + 0.5f) * cellW, (row + 0.5f) * cellH, radius, Path.Direction.CW)
                }
            }
        }
        else -> Unit
    }
    return path
}

/** Before the cut the partner is the incoming picture, inside the shape; after it, the outgoing one around it. */
internal fun clipToTransition(canvas: Canvas, width: Float, height: Float, transition: ActiveTransition) {
    if (!transition.style.shaped) return
    val shape = transitionShape(transition.style, transition.mix.coerceIn(0f, 1f), width, height)
    if (transition.beforeCut) canvas.clipPath(shape) else canvas.clipOutPath(shape)
}
