package org.standalones.concat.spike

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.CropRect
import uniffi.concat_mobile.Framing
import uniffi.concat_mobile.PersonCutout
import uniffi.concat_mobile.Subject
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.GreyFrame
import uniffi.concat_mobile.LayerPainter
import uniffi.concat_mobile.MotionAnalysis
import uniffi.concat_mobile.Pose
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.stickerPlacement

private const val STEP_SEC = 0.1
private const val MAX_FRAMES = 600
private const val LONG_SIDE = 192

/** Times [step] apart from [from] to [to], both ends included, at most [MAX_FRAMES]. */
private fun times(from: Double, to: Double, step: Double = STEP_SEC): List<Double> {
    val count = ((to - from) / step).roundToInt().coerceIn(1, MAX_FRAMES - 1)
    return List(count + 1) { from + (to - from) * it / count }
}

private fun canvasSize(aspect: Float): Pair<Int, Int> =
    if (aspect >= 1f) LONG_SIDE to (LONG_SIDE / aspect).roundToInt().coerceAtLeast(32)
    else (LONG_SIDE * aspect).roundToInt().coerceAtLeast(32) to LONG_SIDE

/** Draws one frame per time with [draw] and keeps it grey. Call it off the main thread. */
private fun render(
    at: List<Double>,
    width: Int,
    height: Int,
    inspect: (Bitmap) -> Unit = {},
    draw: (LayerPainter, Canvas, Double) -> Unit,
): List<GreyFrame> {
    val frames = FrameCache(2)
    try {
        val painter = LayerPainter(frames)
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val pixels = IntArray(width * height)
        return at.map { time ->
            canvas.drawColor(Color.BLACK)
            draw(painter, canvas, time)
            inspect(picture)
            picture.getPixels(pixels, 0, width, 0, 0, width, height)
            MotionAnalysis.grey(width, height, pixels)
        }
    } finally {
        frames.close()
    }
}

/**
 * [clip] with keyframes that hold its picture still, or null when it barely shakes. Reads every
 * frame, so call it off the main thread.
 */
internal fun stabilised(clip: ClipView, aspect: Float): ClipView? {
    val (width, height) = canvasSize(aspect)
    val plain = clip.copy(
        posX = 0.0, posY = 0.0, zoom = 1.0, angle = 0.0, motionX = emptyList(), motionY = emptyList(),
        motionScale = emptyList(), motionRotation = emptyList(), animIn = "", animOut = "", animCombo = "",
        cutout = "",
    )
    val at = times(0.0, max(STEP_SEC, clip.duration - 0.04))
    val grey = render(at, width, height) { painter, canvas, local ->
        painter.drawPicture(canvas, width, height, plain, local, Pose.IDENTITY, fill = true)
    }
    val fix = MotionAnalysis.correction(MotionAnalysis.path(grey), width, height, (0.8 / STEP_SEC).roundToInt())
    if (fix.zoom < 1.006f) return null
    return clip.copy(
        stabilize = true,
        motionX = at.indices.map { at[it] to clip.posX + fix.x[it] * clip.zoom },
        motionY = at.indices.map { at[it] to clip.posY + fix.y[it] * clip.zoom },
        motionScale = listOf(0.0 to clip.zoom * fix.zoom),
    )
}

/** The width over height of the picture [clip] shows, after its crop and turn; null if unreadable. */
private fun shownAspect(clip: ClipView): Float? {
    val frames = FrameCache(1)
    val frame = try {
        frames.frame(clip.sourcePath, EditOps.sampleSourceTime(clip, 0.0), LONG_SIDE)
    } finally {
        frames.close()
    } ?: return null
    val rect = Framing.sourceCrop(clip) ?: CropRect.FULL
    val w = frame.width * rect.width
    val h = frame.height * rect.height
    return if (Framing.degrees(clip) % 180 != 0) h / w else w / h
}

/**
 * [clip] with a window of the canvas's shape that follows its subject: the people in it, or else
 * what moves. Null when the picture already has that shape or cannot be read. Call it off the main
 * thread.
 */
internal fun reframed(clip: ClipView, canvasAspect: Float): ClipView? {
    val plain = clip.copy(
        posX = 0.0, posY = 0.0, zoom = 1.0, angle = 0.0, motionX = emptyList(), motionY = emptyList(),
        motionScale = emptyList(), motionRotation = emptyList(), animIn = "", animOut = "", animCombo = "",
        cutout = "", background = "", mask = "", chroma = "", focusX = emptyList(), focusY = emptyList(),
    )
    val aspect = shownAspect(plain) ?: return null
    val windowW = min(1f, canvasAspect / aspect)
    val windowH = min(1f, aspect / canvasAspect)
    if (windowW > 0.98f && windowH > 0.98f) return null
    val (width, height) = canvasSize(aspect)
    val at = times(0.0, max(0.1, clip.duration - 0.04), 0.3)
    val people = ArrayList<Pair<Float, Float>?>(at.size)
    val grey = render(at, width, height, { picture ->
        people.add(runCatching { Subject.ofPeople(PersonCutout.mask(picture)) }.getOrNull())
    }) { painter, canvas, local ->
        painter.drawPicture(canvas, width, height, plain, local, Pose.IDENTITY, fill = true)
    }
    val path = Subject.path(at.indices.map { i ->
        people[i] ?: if (i > 0) Subject.ofMotion(grey[i - 1], grey[i]) else null
    }, 2)
    return clip.copy(
        reframeW = windowW.toDouble(),
        reframeH = windowH.toDouble(),
        focusX = at.indices.map { at[it] to path[it].first.toDouble() },
        focusY = at.indices.map { at[it] to path[it].second.toDouble() },
    )
}

/** [clip] without the keyframes [stabilised] gave it. */
internal fun unstabilised(clip: ClipView): ClipView =
    clip.copy(stabilize = false, motionX = emptyList(), motionY = emptyList(), motionScale = emptyList())

/**
 * [item] following what the main picture shows under it at [fromSec]: keys for its place from then
 * until it ends. Null when no clip is there. Call it off the main thread.
 */
internal fun tracked(item: TextOverlayItem, clip: ClipView?, fromSec: Double, aspect: Float): TextOverlayItem? {
    if (clip == null) return null
    val start = fromSec.coerceIn(item.startSec, item.startSec + item.durationSec)
    val end = min(item.startSec + item.durationSec, clip.start + clip.duration - 0.04)
    if (end - start < 2 * STEP_SEC) return null
    val (width, height) = canvasSize(aspect)
    val at = times(start, end)
    val grey = render(at, width, height) { painter, canvas, time -> painter.drawBase(canvas, width, height, clip, time) }
    val placed = item.posed(start)
    val sticker = placed.stickerPlacement
    val x = sticker?.x ?: placed.x.toFloat()
    val y = sticker?.y ?: placed.y.toFloat()
    val path = MotionAnalysis.follow(grey, x * width, y * height, max(8, min(width, height) / 9))
    // The text keeps its own offset from the followed point.
    val keys = at.indices.map { i ->
        val time = at[i] - item.startSec
        Triple(time, (x + (path[i].first - path[0].first) / width).toDouble(), (y + (path[i].second - path[0].second) / height).toDouble())
    }
    return item.copy(
        trackX = keys.map { it.first to it.second },
        trackY = keys.map { it.first to it.third },
    )
}

/** [item] where its tracked path puts it at [time]; itself when it follows nothing. */
internal fun TextOverlayItem.posed(time: Double): TextOverlayItem = EditOps.posedText(this, time)
