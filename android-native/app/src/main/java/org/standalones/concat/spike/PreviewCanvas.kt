package org.standalones.concat.spike

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.Blend
import uniffi.concat_mobile.BodyFx
import uniffi.concat_mobile.ClipMotion
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.FrameSource
import uniffi.concat_mobile.LayerBox
import uniffi.concat_mobile.LayerPainter
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.PersonCutout
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.stickerPlacement
import uniffi.concat_mobile.isAdjust

/**
 * Frames for the editor preview. Decoding runs off the UI thread; until a frame arrives the last
 * one of the same file is drawn, and [generation] changes so the canvas draws again.
 */
internal class PreviewFrames(private val scope: CoroutineScope) : FrameSource {
    private val cache = FrameCache(capacity = 4)
    private val ready = object : LinkedHashMap<Pair<String, Long>, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Long>, Bitmap>) = size > 12
    }
    private val latest = HashMap<String, Bitmap>()
    private val busy = HashSet<String>()
    var generation by mutableIntStateOf(0)
        private set

    override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap? {
        val step = if (MediaKind.isPhoto(path)) 0L else (sourceSec * 10.0).roundToLong()
        val key = path to step
        ready[key]?.let { return it }
        if (busy.add(path)) {
            scope.launch {
                val bitmap = withContext(Dispatchers.Default) { cache.frame(path, step / 10.0, min(maxSide, 720)) }
                busy.remove(path)
                if (bitmap != null) {
                    ready[key] = bitmap
                    latest[path] = bitmap
                    generation++
                }
            }
        }
        return latest[path]
    }

    private val derived = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>) = size > 12
    }
    private val latestDerived = HashMap<String, Bitmap>()

    /** A picture made from decoded frames off the main thread; the last one made while it is. */
    private fun derive(of: String, key: String, make: () -> Bitmap?): Bitmap? {
        derived[key]?.let { return it }
        if (busy.add(of)) {
            scope.launch {
                val bitmap = withContext(Dispatchers.Default) { make() }
                busy.remove(of)
                if (bitmap != null) {
                    derived[key] = bitmap
                    latestDerived[of] = bitmap
                    generation++
                }
            }
        }
        return latestDerived[of]
    }

    override fun cutout(path: String, sourceSec: Double, maxSide: Int): Bitmap? {
        val step = if (MediaKind.isPhoto(path)) 0L else (sourceSec * 10.0).roundToLong()
        return derive("cutout:$path", "cutout:$path:$step") {
            cache.frame(path, step / 10.0, min(maxSide, 720))?.let { frame ->
                // A phone the model cannot run on still shows the whole picture.
                runCatching { PersonCutout.apply(frame) }.getOrDefault(frame)
            }
        }
    }

    override fun body(path: String, sourceSec: Double, maxSide: Int, style: String): Bitmap? {
        val step = if (MediaKind.isPhoto(path)) 0L else (sourceSec * 10.0).roundToLong()
        return derive("body:$path:$style", "body:$path:$style:$step") {
            cache.frame(path, step / 10.0, min(maxSide, 540))?.let { frame ->
                runCatching { BodyFx.apply(frame, style, step / 10.0) }.getOrDefault(frame)
            }
        }
    }

    override fun between(path: String, sourceSec: Double, maxSide: Int): Bitmap? {
        val step = (sourceSec * 120.0).roundToLong()
        return derive("between:$path", "between:$path:$step") { cache.between(path, step / 120.0, min(maxSide, 360)) }
    }

    fun close() = cache.close()
}

/** What a finger is holding on the preview. The values are those at the start of the gesture. */
private sealed interface Held {
    data class Element(val item: TextOverlayItem) : Held
    data class Picture(val clip: ClipView) : Held
}

private fun snapTo(value: Double, target: Double, tolerance: Double) =
    if (abs(value - target) <= tolerance) target else value

private fun snapAngle(degrees: Double): Double {
    var angle = ((degrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    val quarter = (angle / 90.0).roundToInt() * 90.0
    if (abs(angle - quarter) <= 3.0) angle = quarter
    return angle
}

/**
 * The project after moving [held] by a fraction of the canvas, scaling and turning it. [time] is
 * the playhead: a keyframed value changes there, any other changes for the whole clip.
 */
private fun transformed(
    project: EditProject,
    held: Held,
    time: Double,
    dx: Double,
    dy: Double,
    zoom: Double,
    turn: Double,
): EditProject {
    fun move(start: Double, delta: Double, centre: Double, low: Double, high: Double) =
        if (delta == 0.0) start else snapTo((start + delta).coerceIn(low, high), centre, 0.015)
    fun turned(start: Double) = if (turn == 0.0) start else snapAngle(start + turn)
    return when (held) {
        is Held.Element -> {
            val start = held.item
            val sticker = start.stickerPlacement
            // A tracked element is dragged by shifting its whole path.
            val followed = start.trackX.isNotEmpty()
            val px = if (followed) 0.0 else dx
            val py = if (followed) 0.0 else dy
            TimelineOps.updateText(project, start.id) { item ->
                val changed = if (sticker != null) {
                    item.copy(
                        stylePreset = sticker.copy(
                            x = move(sticker.x.toDouble(), px, 0.5, 0.0, 1.0).toFloat(),
                            y = move(sticker.y.toDouble(), py, 0.5, 0.0, 1.0).toFloat(),
                            scale = (sticker.scale * zoom).toFloat().coerceIn(0.1f, 0.65f),
                        ).encode(),
                        rotation = turned(start.rotation),
                    )
                } else {
                    item.copy(
                        x = move(start.x, px, 0.5, 0.0, 1.0),
                        y = move(start.y, py, 0.5, 0.0, 1.0),
                        scale = (start.scale * zoom).coerceIn(0.3, 6.0),
                        rotation = turned(start.rotation),
                    )
                }
                if (!followed) changed
                else changed.copy(
                    trackX = start.trackX.map { it.first to it.second + dx },
                    trackY = start.trackY.map { it.first to it.second + dy },
                )
            }
        }
        is Held.Picture -> {
            val start = held.clip
            var next = project
            fun set(channel: String, value: Double) {
                next = EditOps.setMotionValue(next, start.id, channel, time - start.start, value)
            }
            if (dx != 0.0) set("x", move(start.posX, dx, 0.0, -1.0, 1.0))
            if (dy != 0.0) set("y", move(start.posY, dy, 0.0, -1.0, 1.0))
            if (zoom != 1.0) set("scale", (start.zoom * zoom).coerceIn(0.1, 4.0))
            if (turn != 0.0) set("rotation", turned(start.angle))
            next
        }
    }
}

/**
 * The closures of the latest composition. Not a data class on purpose: references to local functions
 * compare equal across compositions, so holding them directly would keep the first ones forever.
 */
private class Hits(
    val at: (Float, Float, Int, Int, Float) -> Held?,
    val selected: () -> Held?,
    val tap: (Held?) -> Unit,
)

/**
 * Everything over the video, drawn by the same [LayerPainter] the exporters use, plus direct
 * manipulation: tap selects (tap again edits), drag moves, two fingers scale and rotate.
 */
@Composable
internal fun PreviewCanvas(
    project: EditProject,
    time: Double,
    baseClip: ClipView?,
    baseFlash: Float,
    selectedElementId: String?,
    selectedClipId: String?,
    onSelectElement: (String?) -> Unit,
    onSelectClip: (String) -> Unit,
    onOpenElement: (TextOverlayItem) -> Unit,
    onGestureStart: () -> Unit,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val frames = remember { PreviewFrames(scope) }
    val painter = remember(frames) { LayerPainter(frames) }
    DisposableEffect(frames) { onDispose { frames.close() } }
    // Where a frame with mixing layers is put together before it is shown.
    val mixed = remember { arrayOfNulls<Bitmap>(1) }

    fun visibleElements() = project.texts.filter { !it.isAdjust && time >= it.startSec && time <= it.startSec + it.durationSec }

    fun overlayBox(clip: ClipView, width: Int, height: Int): LayerBox {
        val local = (time - clip.start).coerceIn(0.0, clip.duration)
        val frame = frames.frame(clip.sourcePath, EditOps.sampleSourceTime(clip, local), max(width, height))
        val aspect = if (frame != null) frame.width.toFloat() / frame.height else width.toFloat() / height
        return LayerPainter.overlayBox(ClipMotion.posed(clip, local), aspect, width, height)
    }

    fun picture(clip: ClipView) = Held.Picture(ClipMotion.posed(clip, time - clip.start))

    fun hit(x: Float, y: Float, width: Int, height: Int, slop: Float): Held? {
        val elements = visibleElements()
        // The selected element wins over whatever is stacked above it.
        val ordered = elements.filter { it.id == selectedElementId } + elements.asReversed()
        ordered.firstOrNull { LayerPainter.textBox(it.posed(time), width, height).contains(x, y, slop) }
            ?.let { return Held.Element(it) }
        LayerPainter.activeOverlays(project, time).asReversed()
            .firstOrNull { overlayBox(it, width, height).contains(x, y) }
            ?.let { return picture(it) }
        return baseClip?.let { picture(it) }
    }

    fun selected(): Held? =
        visibleElements().firstOrNull { it.id == selectedElementId }?.let { Held.Element(it) }
            ?: LayerPainter.activeOverlays(project, time).firstOrNull { it.id == selectedClipId }?.let { picture(it) }

    fun tap(held: Held?) {
        when (held) {
            is Held.Element -> if (held.item.id == selectedElementId) onOpenElement(held.item) else onSelectElement(held.item.id)
            is Held.Picture -> {
                onSelectElement(null)
                onSelectClip(held.clip.id)
            }
            null -> onSelectElement(null)
        }
    }

    // The gesture loop outlives recompositions, so it must call the newest closures.
    val hits by rememberUpdatedState(Hits(::hit, ::selected, ::tap))
    val projectNow by rememberUpdatedState(project)
    val editNow by rememberUpdatedState(onEdit)
    val selectNow by rememberUpdatedState(onSelectElement)
    val startNow by rememberUpdatedState(onGestureStart)
    val timeNow by rememberUpdatedState(time)

    Canvas(
        modifier
            .clipToBounds()
            .semantics { contentDescription = "Kanvas pratinjau" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var held = hits.at(down.position.x, down.position.y, size.width, size.height, 12.dp.toPx())
                    var pan = Offset.Zero
                    var zoom = 1f
                    var turn = 0f
                    var moved = false
                    var recorded = false
                    var twoFingers = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) break
                        pan += event.calculatePan()
                        zoom *= event.calculateZoom()
                        turn += event.calculateRotation()
                        if (pressed > 1 && !twoFingers) {
                            twoFingers = true
                            // A pinch that missed a small caption still belongs to the selected item.
                            val main = held as? Held.Picture
                            if (!recorded && (held == null || main?.clip?.lane == 0u)) hits.selected()?.let { held = it }
                        }
                        if (!moved && (pan.getDistance() > viewConfiguration.touchSlop || twoFingers)) {
                            moved = true
                            startNow()
                            (held as? Held.Element)?.let { selectNow(it.item.id) }
                        }
                        val target = held
                        if (moved && target != null) {
                            val dx = (pan.x / size.width).toDouble()
                            val dy = (pan.y / size.height).toDouble()
                            val z = zoom.toDouble()
                            val r = turn.toDouble()
                            val before = projectNow
                            val at = timeNow
                            // One undo step per gesture: recorded by the first change that does something.
                            if (recorded || transformed(before, target, at, dx, dy, z, r) != before) {
                                editNow(!recorded) { transformed(it, target, at, dx, dy, z, r) }
                                recorded = true
                            }
                            event.changes.forEach { it.consume() }
                        }
                    }
                    if (!moved) hits.tap(held)
                }
            },
    ) {
        @Suppress("UNUSED_VARIABLE")
        val redraw = frames.generation
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width < 2 || height < 2) return@Canvas
        if (baseFlash > 0f) drawRect(Color.White, alpha = baseFlash.coerceIn(0f, 1f))
        drawIntoCanvas {
            val behindPeople = project.texts.any { text -> text.behind && EditOps.textOpacity(text, time) > 0.0 }
            val redrawn = baseClip != null &&
                (baseClip.cutout.isNotEmpty() || baseClip.bodyFx.isNotEmpty() || baseClip.focusX.isNotEmpty() || (baseClip.smooth && EditOps.isSlowed(baseClip)))
            if (Blend.active(project, time) || behindPeople || redrawn) {
                // The video view cannot be mixed with, cut out, panned or interpolated, so its frame is drawn here.
                val raster = mixed[0]?.takeIf { old -> old.width == width && old.height == height }
                    ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { made -> mixed[0] = made }
                val canvas = android.graphics.Canvas(raster)
                canvas.drawColor(android.graphics.Color.BLACK)
                baseClip?.let { base -> painter.drawBase(canvas, width, height, base, time) }
                painter.draw(canvas, width, height, project, time, base = baseClip)
                it.nativeCanvas.drawBitmap(raster, 0f, 0f, null)
            } else {
                painter.draw(it.nativeCanvas, width, height, project, time)
            }
        }

        val box = visibleElements().firstOrNull { it.id == selectedElementId }
            ?.let { LayerPainter.textBox(it.posed(time), width, height) }
            ?: LayerPainter.activeOverlays(project, time).firstOrNull { it.id == selectedClipId }
                ?.let { overlayBox(it, width, height) }
        if (box != null) {
            val pad = 4.dp.toPx()
            val topLeft = Offset(box.cx - box.halfW - pad, box.cy - box.halfH - pad)
            val outline = Size(2 * (box.halfW + pad), 2 * (box.halfH + pad))
            rotate(box.angle, Offset(box.cx, box.cy)) {
                drawRect(Color.White, topLeft, outline, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}
