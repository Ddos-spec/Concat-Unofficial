package uniffi.concat_mobile

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jcodec.api.FrameGrab
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.jcodec.scale.ColorUtil
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Software frame compositor + encoder for spatial/temporal ops (reverse, freeze, speed curves,
 * masks, transitions, opacity/fades), paired with Media3 audio muxing when run via [export].
 */
internal object TimelineExporter {
    fun exportToFile(
        project: EditProject,
        dest: File,
        maxHeight: Int,
        requestedFps: Int? = null,
        onProgress: (Float) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): File {
        require(!project.watermark)
        require(project.clips.isNotEmpty()) { "Tidak ada klip untuk diekspor." }
        val cap = maxHeight.coerceIn(2, 2160)
        val ordered = TimelineOps.mainClips(project.clips)
        require(ordered.isNotEmpty()) { "Trek utama kosong." }
        val renderer = Renderer(project, cap, frames = FrameCache(4))
        try {
            require(renderer.height in 2..cap)
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            val fps = requestedFps?.coerceIn(1, 60) ?: renderer.sourceFps
            val encoder = SequenceEncoder.createSequenceEncoder(dest, fps)
            val total = (TimelineOps.duration(project.clips) * fps).roundToInt().coerceAtLeast(1)
            for (i in 0 until total) {
                if (cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Ekspor dibatalkan.")
                val whenSec = i.toDouble() / fps
                project.audios.forEach { item ->
                    check(EditOps.audioGain(item, whenSec).isFinite())
                }
                encoder.encodeNativeFrame(renderer.frame(whenSec))
                onProgress((i + 1f) / total)
            }
            encoder.finish()
        } finally {
            renderer.close()
        }
        require(dest.isFile && dest.length() > 32L) { "Encoder tidak menghasilkan video." }
        return dest
    }

    /** Paints the finished picture at any moment; an export, a still and a GIF are all made of these. */
    internal class Renderer(
        private val project: EditProject,
        cap: Int,
        private val frames: FrameCache = FrameCache(4),
    ) : java.io.Closeable {
        private val ordered = TimelineOps.mainClips(project.clips)
        private val sources = mutableListOf<SourceClip?>()
        private val byId: Map<String, SourceClip?>
        private val layers = LayerCompositor(LayerPainter(frames))
        val width: Int
        val height: Int
        val sourceFps: Int

        init {
            require(ordered.isNotEmpty()) { "Trek utama kosong." }
            try {
                for (c in ordered) sources.add(if (MediaKind.isPhoto(c.sourcePath)) null else openClip(c))
                val first = sources.first()
                val (baseW, baseH) = if (first != null) first.width to first.height else
                    requireNotNull(FrameCache.photoSize(ordered.first().sourcePath)) { "Foto tidak terbaca." }
                val firstRot = (((first?.rotationDeg ?: 0) + ordered.first().rotationDeg) % 360 + 360) % 360
                val rotW = if (firstRot == 90 || firstRot == 270) baseH else baseW
                val rotH = if (firstRot == 90 || firstRot == 270) baseW else baseH
                val size = aspectOutputSize(rotW, rotH, project.video, cap)
                width = size.first
                height = size.second
                sourceFps = sources.firstNotNullOfOrNull { it }?.framesPerSecond ?: 30
                byId = ordered.indices.associate { ordered[it].id to sources[it] }
            } catch (error: Throwable) {
                close()
                throw error
            }
        }

        fun frame(whenSec: Double): Picture {
            val transition = ClipMotion.activeTransition(project, whenSec)
            fun paint(clip: ClipView) =
                paintClip(
                    byId[clip.id], frames, AdjustLayer.applied(project, clip, whenSec), whenSec, width, height,
                    project.effects, transition,
                )
            val shown = if (transition == null) {
                paint(EditOps.topClip(ordered, whenSec) ?: ordered.last())
            } else when (transition.style) {
                TransitionStyle.DISSOLVE, TransitionStyle.ZOOM, TransitionStyle.ZOOM_OUT ->
                    blend(paint(transition.outgoing), paint(transition.incoming), transition.mix.toDouble())
                TransitionStyle.SLIDE_LEFT, TransitionStyle.SLIDE_UP,
                TransitionStyle.SLIDE_RIGHT, TransitionStyle.SLIDE_DOWN, TransitionStyle.SLIDE_CORNER ->
                    lighten(paint(transition.outgoing), paint(transition.incoming))
                else -> if (transition.style.shaped) {
                    reveal(paint(transition.outgoing), paint(transition.incoming), transition.style, transition.mix)
                } else {
                    paint(if (transition.beforeCut) transition.outgoing else transition.incoming)
                }
            }
            layers.apply(shown, project, whenSec)
            return shown
        }

        override fun close() {
            sources.forEach { it?.close() }
            frames.close()
        }
    }

    /** The two halves of a push never overlap and are black elsewhere, so the brighter one wins. */
    private fun lighten(a: Picture, b: Picture): Picture {
        val data = a.getPlaneData(0)
        val other = b.getPlaneData(0)
        for (i in data.indices) if (other[i] > data[i]) data[i] = other[i]
        return a
    }

    internal fun reveal(outgoing: Picture, incoming: Picture, style: TransitionStyle, mix: Float): Picture {
        val data = outgoing.getPlaneData(0)
        val next = incoming.getPlaneData(0)
        val width = outgoing.width
        val height = outgoing.height
        val aspect = width.toFloat() / height
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!style.reveals((x + 0.5f) / width, (y + 0.5f) / height, mix, aspect)) continue
                val at = (y * width + x) * 3
                next.copyInto(data, at, at, at + 3)
            }
        }
        return outgoing
    }

    /** These speed edits cannot yet be matched by the audio mixer; refuse rather than drift. */
    suspend fun requireMixableSound(project: EditProject) {
        // Never publish a successful-looking export with missing or out-of-sync sound.
        withContext(Dispatchers.IO) {
            for (clip in project.clips) {
                if (EditOps.peakVolume(clip) <= 0.001 || !HardwareExporter.hasAudioTrack(clip.sourcePath)) continue
                require(clip.speedCurve.size < 2 || clip.pitchPreserve) {
                    "Audio kurva tanpa menjaga nada belum didukung. Matikan volume klip atau ubah efek sebelum ekspor."
                }
                require(!clip.reversed || clip.speedCurve.size < 2 ||
                    EditOps.integrateCurve(clip.speedCurve, clip.duration) <= EditOps.sourceSpan(clip) + 0.0001) {
                    "Kurva kecepatan klip terbalik melebihi durasi sumber. Atur ulang kurva sebelum ekspor."
                }
            }
        }
    }

    suspend fun export(
        context: Context,
        project: EditProject,
        maxHeight: Int,
        fps: Int,
        onProgress: (Float) -> Unit = {},
    ): Uri {
        val finished = render(context, project, maxHeight, fps, onProgress)
        return try {
            withContext(Dispatchers.IO) { publish(context, finished) }
        } finally {
            runCatching { finished.delete() }
        }
    }

    /** The finished video, sound included, as a file in the cache. */
    suspend fun render(
        context: Context,
        project: EditProject,
        maxHeight: Int,
        fps: Int,
        onProgress: (Float) -> Unit = {},
    ): File {
        requireMixableSound(project)
        val rawOut = File(context.cacheDir, "concat-export-${System.currentTimeMillis()}.mp4")
        val rendered = try {
            withContext(Dispatchers.Default) {
                val job = coroutineContext
                // Rendering is most of the work; the audio mux takes the last tenth.
                exportToFile(project, rawOut, maxHeight, fps, { onProgress(it * 0.9f) }) { !job.isActive }
            }
        } catch (e: Throwable) {
            rawOut.delete()
            throw e
        }
        return try {
            // The mux writes a new file and removes the silent one; without sound it hands it back.
            HardwareExporter.muxProjectAudioOverRenderedVideo(context, rendered, project)
        } catch (e: Throwable) {
            rendered.delete()
            throw e
        }
    }

    private fun openClip(clip: ClipView): SourceClip {
        val file = File(clip.sourcePath)
        require(file.isFile) { "Video sumber tidak ditemukan: ${clip.name}" }
        return SourceClip(file)
    }

    private fun readVideoRotationDeg(file: File): Int {
        return try {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally {
                runCatching { mmr.release() }
            }
        } catch (_: Throwable) {
            0
        }
    }

    private class SourceClip(file: File) {
        private val channel = NIOUtils.readableChannel(file)
        private val grab = FrameGrab.createFrameGrab(channel)
        val width: Int
        val height: Int
        val framesPerSecond: Int
        val rotationDeg: Int = readVideoRotationDeg(file)
        private val duration: Double
        private val frameCount: Int
        /** The frame the decoder reads next, and the one it read last. */
        private var next = -1
        private var last: Picture? = null
        /** The two frames slow motion is mixing from, as RGB. */
        private val converted = LinkedHashMap<Int, Picture>()

        init {
            val meta = grab.videoTrack.meta
            val dim = grab.mediaInfo.dim
            width = dim.width
            height = dim.height
            if (meta.totalFrames < 1 || meta.totalDuration <= 0.0 || width < 2 || height < 2) {
                close()
                throw IllegalArgumentException("Sumber bukan video.")
            }
            duration = meta.totalDuration
            frameCount = meta.totalFrames
            framesPerSecond = (frameCount / duration).roundToInt().coerceIn(8, 60)
        }

        fun frameAt(second: Double): Picture =
            frame((second.coerceIn(0.0, duration) * frameCount / duration).roundToInt())

        /** Where [second] falls, in frames; between two of them unless it is whole. */
        fun position(second: Double): Double =
            (second.coerceIn(0.0, duration) * frameCount / duration).coerceIn(0.0, frameCount - 1.0)

        /**
         * A seek decodes everything from the keyframe before it, so a frame just ahead is reached by
         * reading on; an export or a GIF then decodes each source frame once.
         */
        fun frame(index: Int): Picture {
            val wanted = index.coerceIn(0, frameCount - 1)
            last?.let { if (wanted == next - 1) return it }
            if (next < 0 || wanted < next || wanted - next > READ_ON) {
                grab.seekToFramePrecise(wanted)
                next = wanted
            }
            while (next < wanted) {
                read()
            }
            return read().also { last = it }
        }

        /** Frame [index] as RGB, in a picture the caller may change. */
        fun rgb(index: Int): Picture {
            val wanted = index.coerceIn(0, frameCount - 1)
            val kept = converted[wanted] ?: frame(wanted).let { decoded ->
                val out = Picture.create(decoded.width, decoded.height, ColorSpace.RGB)
                ColorUtil.getTransform(decoded.color, ColorSpace.RGB).transform(decoded, out)
                if (converted.size >= 2) converted.remove(converted.keys.first())
                converted[wanted] = out
                out
            }
            val copy = Picture.create(kept.width, kept.height, ColorSpace.RGB)
            kept.getPlaneData(0).copyInto(copy.getPlaneData(0))
            return copy
        }

        private fun read(): Picture {
            val picture = grab.nativeFrame ?: throw IllegalArgumentException("Sumber bukan video.")
            next++
            return picture
        }

        fun close() {
            channel.close()
        }

        private companion object {
            const val READ_ON = 90
        }
    }

    private fun toRgb(
        src: Picture,
        width: Int,
        height: Int,
        sourceRotDeg: Int = 0,
        clip: ClipView? = null,
        inside: Boolean = false,
    ): Picture {
        val rawRgb = Picture.create(src.width, src.height, ColorSpace.RGB)
        ColorUtil.getTransform(src.color, ColorSpace.RGB).transform(src, rawRgb)
        return fitRgb(rawRgb, width, height, sourceRotDeg, clip, inside)
    }

    /** The clip's frame at [second], made from its neighbours when it falls between two. */
    private fun smoothFrame(
        source: SourceClip,
        second: Double,
        width: Int,
        height: Int,
        clip: ClipView,
        inside: Boolean,
    ): Picture {
        val position = source.position(second)
        val index = position.toInt()
        val t = (position - index).toFloat()
        if (t < 0.05f || t > 0.95f) {
            return fitRgb(source.rgb(position.roundToInt()), width, height, source.rotationDeg, clip, inside)
        }
        val first = fitRgb(source.rgb(index), width, height, source.rotationDeg, clip, inside)
        val second2 = fitRgb(source.rgb(index + 1), width, height, source.rotationDeg, clip, inside)
        fun argb(picture: Picture): IntArray {
            val data = picture.getPlaneData(0)
            return IntArray(picture.width * picture.height) { i ->
                android.graphics.Color.rgb(data[i * 3] + 128, data[i * 3 + 1] + 128, data[i * 3 + 2] + 128)
            }
        }
        val mixed = FrameInterpolation.between(argb(first), argb(second2), first.width, first.height, t)
        val data = first.getPlaneData(0)
        for (i in mixed.indices) {
            data[i * 3] = ((mixed[i] shr 16 and 255) - 128).toByte()
            data[i * 3 + 1] = ((mixed[i] shr 8 and 255) - 128).toByte()
            data[i * 3 + 2] = ((mixed[i] and 255) - 128).toByte()
        }
        return first
    }

    private fun photoRgb(bitmap: android.graphics.Bitmap): Picture {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val picture = Picture.create(w, h, ColorSpace.RGB)
        val data = picture.getPlaneData(0)
        for (i in pixels.indices) {
            val color = pixels[i]
            val alpha = color ushr 24
            data[i * 3] = ((color shr 16 and 255) * alpha / 255 - 128).toByte()
            data[i * 3 + 1] = ((color shr 8 and 255) * alpha / 255 - 128).toByte()
            data[i * 3 + 2] = ((color and 255) * alpha / 255 - 128).toByte()
        }
        return picture
    }

    /** Crops to fill [canvasW] x [canvasH], or with [inside] keeps the whole picture, sized to fit. */
    private fun fitRgb(
        rawRgb: Picture,
        canvasW: Int,
        canvasH: Int,
        sourceRotDeg: Int,
        clip: ClipView?,
        inside: Boolean = false,
    ): Picture {
        var oriented = rotateRgb(rawRgb, sourceRotDeg)
        if (clip != null) {
            Framing.sourceCrop(clip)?.let { oriented = cropRgb(oriented, it) }
            transformRgb(oriented, clip)
            oriented = rotateRgb(oriented, clip.rotationDeg)
        }
        val (width, height) = if (inside) {
            CanvasBackground.fitted(oriented.width.toFloat() / oriented.height, canvasW, canvasH)
        } else {
            canvasW to canvasH
        }
        if (oriented.width == width && oriented.height == height) return oriented
        val out = Picture.create(width, height, ColorSpace.RGB)
        val from = oriented.getPlaneData(0)
        val into = out.getPlaneData(0)
        // Center-crop scale (LAYOUT_SCALE_TO_FIT_WITH_CROP) so aspect changes never stretch frames.
        val srcRatio = oriented.width.toDouble() / oriented.height.toDouble().coerceAtLeast(1.0)
        val dstRatio = width.toDouble() / height.toDouble().coerceAtLeast(1.0)
        val cropW: Int
        val cropH: Int
        if (srcRatio > dstRatio) {
            cropH = oriented.height
            cropW = (cropH * dstRatio).roundToInt().coerceIn(1, oriented.width)
        } else {
            cropW = oriented.width
            cropH = (cropW / dstRatio).roundToInt().coerceIn(1, oriented.height)
        }
        val offX = ((oriented.width - cropW) / 2).coerceAtLeast(0)
        val offY = ((oriented.height - cropH) / 2).coerceAtLeast(0)
        for (y in 0 until height) {
            val sy = offY + (y * cropH / height).coerceIn(0, oriented.height - 1)
            for (x in 0 until width) {
                val sx = offX + (x * cropW / width).coerceIn(0, oriented.width - 1)
                val si = (sy * oriented.width + sx) * 3
                val di = (y * width + x) * 3
                into[di] = from[si]
                into[di + 1] = from[si + 1]
                into[di + 2] = from[si + 2]
            }
        }
        return out
    }

    internal fun cropRgb(pic: Picture, rect: CropRect): Picture {
        val w = (pic.width * rect.width).roundToInt().coerceIn(1, pic.width)
        val h = (pic.height * rect.height).roundToInt().coerceIn(1, pic.height)
        val left = (pic.width * rect.left).roundToInt().coerceIn(0, pic.width - w)
        val top = (pic.height * rect.top).roundToInt().coerceIn(0, pic.height - h)
        if (w == pic.width && h == pic.height) return pic
        val out = Picture.create(w, h, ColorSpace.RGB)
        val from = pic.getPlaneData(0)
        val into = out.getPlaneData(0)
        for (y in 0 until h) {
            System.arraycopy(from, ((top + y) * pic.width + left) * 3, into, y * w * 3, w * 3)
        }
        return out
    }

    private fun rotateRgb(pic: Picture, rawDeg: Int): Picture {
        val deg = ((rawDeg % 360) + 360) % 360
        if (deg == 0) return pic
        val sw = pic.width
        val sh = pic.height
        val dw = if (deg == 90 || deg == 270) sh else sw
        val dh = if (deg == 90 || deg == 270) sw else sh
        val out = Picture.create(dw, dh, ColorSpace.RGB)
        val src = pic.getPlaneData(0)
        val dst = out.getPlaneData(0)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val nx: Int
                val ny: Int
                when (deg) {
                    90 -> { nx = sh - 1 - y; ny = x }
                    180 -> { nx = sw - 1 - x; ny = sh - 1 - y }
                    else -> { nx = y; ny = sw - 1 - x }
                }
                val si = (y * sw + x) * 3
                val di = (ny * dw + nx) * 3
                dst[di] = src[si]
                dst[di + 1] = src[si + 1]
                dst[di + 2] = src[si + 2]
            }
        }
        return out
    }

    private fun aspectOutputSize(srcW: Int, srcH: Int, video: VideoInfo, cap: Int): Pair<Int, Int> {
        val targetW = if (video.width >= 2u && video.height >= 2u) {
            val targetAspect = video.width.toDouble() / video.height.toDouble()
            val curAspect = srcW.toDouble() / srcH.toDouble().coerceAtLeast(1.0)
            if (abs(targetAspect - curAspect) < 0.05) {
                srcW to srcH
            } else if (curAspect > targetAspect) {
                (srcH * targetAspect).roundToInt().coerceAtLeast(2) to srcH
            } else {
                srcW to (srcW / targetAspect).roundToInt().coerceAtLeast(2)
            }
        } else {
            srcW to srcH
        }
        return outputSize(targetW.first, targetW.second, cap)
    }

    fun outputSize(srcW: Int, srcH: Int, maxHeight: Int): Pair<Int, Int> {
        val cap = maxHeight.coerceIn(2, 2160)
        val safeH = srcH.coerceAtLeast(2)
        val safeW = srcW.coerceAtLeast(2)
        var height = min(safeH, cap).coerceAtLeast(2)
        var width = max(2, (safeW.toDouble() * height / safeH).roundToInt())
        val longLimit = when {
            cap >= 2160 -> 3840
            cap >= 1440 -> 2560
            else -> 1920
        }
        val longSide = max(width, height)
        if (longSide > longLimit) {
            val scale = longLimit.toDouble() / longSide
            width = max(2, (width * scale).roundToInt())
            height = max(2, (height * scale).roundToInt())
        }
        if (width % 2 != 0) width -= 1
        if (height % 2 != 0) height -= 1
        return width.coerceAtLeast(2) to height.coerceAtLeast(2)
    }

    fun limitFor(label: String): Int = when {
        label.contains("720") -> 720
        label.contains("4K", ignoreCase = true) -> 2160
        label.contains("2K") -> 1440
        else -> 1080
    }

    private fun mixWindow(cut: TransitionCut): ClosedFloatingPointRange<Double> {
        val start = cut.atSec - cut.duration / 2.0
        val end = cut.atSec + cut.duration / 2.0
        return start..end
    }

    private fun paintClip(
        source: SourceClip?,
        frames: FrameSource,
        clip: ClipView,
        time: Double,
        width: Int,
        height: Int,
        effects: List<String>,
        transition: ActiveTransition?,
    ): Picture {
        val local = (time - clip.start).coerceAtLeast(0.0)
        @Suppress("NAME_SHADOWING")
        val clip = EditOps.reframedAt(clip, local)
        val background = CanvasBackground.parse(clip.background)
        val whole = background != null
        val shown = if (source == null) {
            val bitmap = requireNotNull(frames.frame(clip.sourcePath, 0.0, (max(width, height) * 2).coerceAtMost(2560))) {
                "Foto tidak terbaca: ${clip.name}"
            }
            fitRgb(photoRgb(bitmap), width, height, 0, clip, whole)
        } else if (clip.smooth && EditOps.isSlowed(clip)) {
            smoothFrame(source, EditOps.sampleSourceTime(clip, local), width, height, clip, whole)
        } else {
            toRgb(source.frameAt(EditOps.sampleSourceTime(clip, local)), width, height, source.rotationDeg, clip, whole)
        }
        // The model looks at the picture before it is graded.
        val person = if (clip.cutout == PersonCutout.KEY) personIn(shown) else null
        if (clip.bodyFx.isNotEmpty()) bodyEffect(shown, clip.bodyFx, EditOps.sampleSourceTime(clip, local))
        // Over a background the mask and key leave holes instead of black, and opacity blends.
        var kept = if (whole && (clip.mask.isNotEmpty() || clip.chroma.isNotEmpty())) keptPixels(shown, clip) else null
        if (whole && person != null) {
            val others = kept
            kept = BooleanArray(shown.width * shown.height) { i ->
                others?.get(i) != false && person.alpha(i % shown.width, i / shown.width, shown.width, shown.height) >= 0.5f
            }
        }
        // Over a background a shaped mask lets the background through its soft edge instead.
        val shape = if (whole) MaskShape.parse(clip.mask) else null
        val soft = shape?.let {
            FloatArray(shown.width * shown.height) { i ->
                it.coverage(i % shown.width + 0.5f, i / shown.width + 0.5f, shown.width, shown.height)
            }
        }
        val shaded = if (whole) {
            clip.copy(opacity = 1.0, fadeIn = 0.0, fadeOut = 0.0, motionOpacity = emptyList(), mask = if (shape == null) clip.mask else "")
        } else {
            clip
        }
        ColorGrade.apply(shown, clip)
        if (hasLight(clip)) light(shown, clip, local)
        shade(shown, shaded, local, effects.filter { EffectStrength.activeAt(it, time) })
        if (!whole && person != null) blackOut(shown, person)
        SoftwareEffects.apply(shown, effects, time)
        if (background != null) {
            val canvas = composeOnCanvas(
                shown, width, height, background,
                ClipMotion.sample(clip, local, fades = false),
                EditOps.pictureWeight(clip, local).toFloat(),
                kept,
                soft,
            )
            val moved = transition?.let { ClipMotion.transitionPose(it, clip.id) } ?: Pose.IDENTITY
            return ClipAnimation.render(canvas, moved)
        }
        var pose = ClipMotion.sample(clip, local, fades = false)
        if (transition != null) pose += ClipMotion.transitionPose(transition, clip.id)
        return ClipAnimation.render(shown, pose)
    }

    private fun personIn(pic: Picture): PersonMask {
        val data = pic.getPlaneData(0)
        val pixels = IntArray(pic.width * pic.height) { i ->
            android.graphics.Color.rgb(data[i * 3] + 128, data[i * 3 + 1] + 128, data[i * 3 + 2] + 128)
        }
        val bitmap = android.graphics.Bitmap.createBitmap(pixels, pic.width, pic.height, android.graphics.Bitmap.Config.ARGB_8888)
        return try {
            PersonCutout.mask(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    /** Draws a body effect on the finished frame, as the preview does on the decoded one. */
    private fun bodyEffect(pic: Picture, style: String, sourceSec: Double) {
        val data = pic.getPlaneData(0)
        val pixels = IntArray(pic.width * pic.height) { i ->
            android.graphics.Color.rgb(data[i * 3] + 128, data[i * 3 + 1] + 128, data[i * 3 + 2] + 128)
        }
        val drawn = BodyFx.apply(pixels, pic.width, pic.height, personIn(pic), style, sourceSec)
        for (i in drawn.indices) {
            data[i * 3] = ((drawn[i] shr 16 and 255) - 128).toByte()
            data[i * 3 + 1] = ((drawn[i] shr 8 and 255) - 128).toByte()
            data[i * 3 + 2] = ((drawn[i] and 255) - 128).toByte()
        }
    }

    /** The flicker correction and lamp of [clip] on its picture. */
    private fun light(pic: Picture, clip: ClipView, local: Double) {
        val lamp = Lamp.parse(clip.light)
        val gain = flickerGain(clip, local)
        val data = pic.getPlaneData(0)
        val rgb = FloatArray(3)
        for (y in 0 until pic.height) {
            for (x in 0 until pic.width) {
                val i = (y * pic.width + x) * 3
                for (c in 0..2) rgb[c] = (data[i + c] + 128) / 255f
                lightPixel(rgb, lamp, gain, x + 0.5f, y + 0.5f, pic.width, pic.height)
                for (c in 0..2) data[i + c] = ((rgb[c] * 255f + 0.5f).toInt().coerceIn(0, 255) - 128).toByte()
            }
        }
    }

    /** Fades everything but the person to black. */
    private fun blackOut(pic: Picture, person: PersonMask) {
        val data = pic.getPlaneData(0)
        for (i in 0 until pic.width * pic.height) {
            val keep = person.alpha(i % pic.width, i / pic.width, pic.width, pic.height)
            for (c in 0..2) data[i * 3 + c] = (((data[i * 3 + c] + 128) * keep).roundToInt() - 128).toByte()
        }
    }

    private fun keptPixels(pic: Picture, clip: ClipView): BooleanArray {
        val data = pic.getPlaneData(0)
        return BooleanArray(pic.width * pic.height) { i ->
            EditOps.keepPixel(
                clip, i % pic.width, i / pic.width, pic.width, pic.height,
                data[i * 3] + 128, data[i * 3 + 1] + 128, data[i * 3 + 2] + 128,
            )
        }
    }

    /** The software twin of [CanvasFillEffect]: [picture] is already fitted to the canvas. */
    internal fun composeOnCanvas(
        picture: Picture,
        width: Int,
        height: Int,
        background: CanvasBackground,
        pose: Pose,
        opacity: Float,
        kept: BooleanArray? = null,
        soft: FloatArray? = null,
    ): Picture {
        val out = Picture.create(width, height, ColorSpace.RGB)
        val data = out.getPlaneData(0)
        val from = picture.getPlaneData(0)
        if (background.blur > 0) {
            blurredCover(picture, out, background.blur)
        } else {
            for (i in 0 until width * height) {
                data[i * 3] = ((background.rgb shr 16 and 255) - 128).toByte()
                data[i * 3 + 1] = ((background.rgb shr 8 and 255) - 128).toByte()
                data[i * 3 + 2] = ((background.rgb and 255) - 128).toByte()
            }
        }
        val alpha = (pose.alpha * opacity).coerceIn(0f, 1f)
        if (alpha <= 0f) return out
        val white = pose.white.coerceIn(0f, 1f)
        val inverse = 1f / pose.scale.coerceAtLeast(0.001f)
        val radians = Math.toRadians(pose.angle.toDouble())
        val cosine = kotlin.math.cos(radians).toFloat()
        val sine = kotlin.math.sin(radians).toFloat()
        for (y in 0 until height) {
            val dy = y + 0.5f - height * (0.5f + pose.ty)
            for (x in 0 until width) {
                val dx = x + 0.5f - width * (0.5f + pose.tx)
                val sx = kotlin.math.floor((cosine * dx + sine * dy) * inverse + picture.width / 2f).toInt()
                val sy = kotlin.math.floor((-sine * dx + cosine * dy) * inverse + picture.height / 2f).toInt()
                if (sx < 0 || sy < 0 || sx >= picture.width || sy >= picture.height) continue
                val source = sy * picture.width + sx
                if (kept != null && !kept[source]) continue
                val covered = if (soft == null) alpha else alpha * soft[source]
                val target = (y * width + x) * 3
                for (channel in 0..2) {
                    var value = from[source * 3 + channel].toFloat()
                    value += (127f - value) * white
                    val behind = data[target + channel].toFloat()
                    data[target + channel] = (behind + (value - behind) * covered).roundToInt().coerceIn(-128, 127).toByte()
                }
            }
        }
        return out
    }

    /** Fills [out] with [picture] scaled to cover it, averaged down first so that it is soft. */
    private fun blurredCover(picture: Picture, out: Picture, level: Int) {
        val long = 64 shr (level - 1)
        val wide = out.width >= out.height
        val smallW = (if (wide) long else long * out.width / out.height).coerceAtLeast(2)
        val smallH = (if (wide) long * out.height / out.width else long).coerceAtLeast(2)
        val scale = max(out.width.toFloat() / picture.width, out.height.toFloat() / picture.height)
        val cropW = out.width / scale
        val cropH = out.height / scale
        val left = (picture.width - cropW) / 2f
        val top = (picture.height - cropH) / 2f
        val from = picture.getPlaneData(0)
        val small = FloatArray(smallW * smallH * 3)
        for (y in 0 until smallH) {
            for (x in 0 until smallW) {
                // Sixteen samples per cell stand in for the average of all its pixels.
                for (j in 0..3) {
                    for (i in 0..3) {
                        val sx = (left + (x + (i + 0.5f) / 4f) * cropW / smallW).toInt().coerceIn(0, picture.width - 1)
                        val sy = (top + (y + (j + 0.5f) / 4f) * cropH / smallH).toInt().coerceIn(0, picture.height - 1)
                        val at = (sy * picture.width + sx) * 3
                        for (c in 0..2) small[(y * smallW + x) * 3 + c] += from[at + c] / 16f
                    }
                }
            }
        }
        val data = out.getPlaneData(0)
        for (y in 0 until out.height) {
            val v = ((y + 0.5f) * smallH / out.height - 0.5f).coerceIn(0f, smallH - 1f)
            val y0 = v.toInt()
            val y1 = min(y0 + 1, smallH - 1)
            val fy = v - y0
            for (x in 0 until out.width) {
                val u = ((x + 0.5f) * smallW / out.width - 0.5f).coerceIn(0f, smallW - 1f)
                val x0 = u.toInt()
                val x1 = min(x0 + 1, smallW - 1)
                val fx = u - x0
                for (c in 0..2) {
                    val above = small[(y0 * smallW + x0) * 3 + c] * (1f - fx) + small[(y0 * smallW + x1) * 3 + c] * fx
                    val below = small[(y1 * smallW + x0) * 3 + c] * (1f - fx) + small[(y1 * smallW + x1) * 3 + c] * fx
                    data[(y * out.width + x) * 3 + c] =
                        (above * (1f - fy) + below * fy).roundToInt().coerceIn(-128, 127).toByte()
                }
            }
        }
    }

    private fun transformRgb(pic: Picture, clip: ClipView) {
        val flipH = clip.mirror.equals("Horizontal", ignoreCase = true) || clip.mirror.equals("Both", ignoreCase = true)
        val flipV = clip.mirror.equals("Vertical", ignoreCase = true) || clip.mirror.equals("Both", ignoreCase = true)
        if (!flipH && !flipV) return
        val w = pic.width
        val h = pic.height
        val src = pic.getPlaneData(0)
        val copy = src.copyOf()
        for (y in 0 until h) {
            val sy = if (flipV) (h - 1 - y) else y
            for (x in 0 until w) {
                val sx = if (flipH) (w - 1 - x) else x
                val si = (sy * w + sx) * 3
                val di = (y * w + x) * 3
                src[di] = copy[si]
                src[di + 1] = copy[si + 1]
                src[di + 2] = copy[si + 2]
            }
        }
    }

    fun blend(outgoing: Picture, incoming: Picture, mix: Double): Picture {
        val out = Picture.create(outgoing.width, outgoing.height, outgoing.color)
        val from = outgoing.getPlaneData(0)
        val into = incoming.getPlaneData(0)
        val data = out.getPlaneData(0)
        val keep = (1.0 - mix).coerceIn(0.0, 1.0)
        val take = mix.coerceIn(0.0, 1.0)
        for (i in data.indices) {
            // JCodec ColorSpace.RGB stores pixels as signed bytes (channel - 128 in -128..127).
            val a = (from[i].toInt() + 128).coerceIn(0, 255)
            val b = (into.getOrElse(i) { (-128).toByte() }.toInt() + 128).coerceIn(0, 255)
            val blended = (a * keep + b * take).roundToInt().coerceIn(0, 255)
            data[i] = (blended - 128).toByte()
        }
        return out
    }

    private fun shade(pic: Picture, clip: ClipView, local: Double, effects: List<String> = emptyList()) {
        val data = pic.getPlaneData(0)
        val weight = EditOps.pictureWeight(clip, local)
        val width = pic.width
        val height = pic.height
        val named = clip.filterName
            .takeUnless { ColorGrade.hasFilter(it) || it.startsWith(PackArt.LOOK_PREFIX) }.orEmpty()
        val look = PackArt.table(clip.filterName)
        val tool = ColorTools.table(clip.curves, clip.hsl)
        val shape = MaskShape.parse(clip.mask)
        val graded = FloatArray(3)
        val joined = "$named ${clip.adjust} ${effects.joinToString(" ")}"
        val hasGrade = clip.brightness != 0f || clip.contrast != 0f || clip.saturation != 0f || joined.isNotBlank()
        val bw = joined.contains("Mono", true) || joined.contains("B&W", true) || joined.contains("Hitam", true)
        val bwStrength = effects.firstOrNull { it.startsWith("Hitam Putih", true) }?.let(EffectStrength::of) ?: 1f
        val warm = joined.contains("Hangat", true) || joined.contains("Retro", true)
        val cool = joined.contains("Dingin", true) || joined.contains("Sinematik", true) || joined.contains("Film", true)
        val brightFx = joined.contains("Cerah", true) || joined.contains("Bloom", true)
        val neon = joined.contains("Neon", true)
        val satFactor = (1f + clip.saturation / 100f + if (brightFx || neon) 0.18f else 0f).coerceIn(0f, 2f)
        val contrastMul = (1f + clip.contrast * 0.9f + if (joined.contains("Kontras", true) || neon) 0.2f else 0f).coerceIn(0.4f, 2.0f)
        val brightOff = clip.brightness * 120f + if (brightFx) 18f else 0f
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 3
                var red = (data[i].toInt() + 128).coerceIn(0, 255)
                var green = (data[i + 1].toInt() + 128).coerceIn(0, 255)
                var blue = (data[i + 2].toInt() + 128).coerceIn(0, 255)
                if (weight <= 0.0 || !EditOps.keepPixel(clip, x, y, width, height, red, green, blue)) {
                    data[i] = (-128).toByte()
                    data[i + 1] = (-128).toByte()
                    data[i + 2] = (-128).toByte()
                    continue
                }
                if (look != null) {
                    graded[0] = red / 255f
                    graded[1] = green / 255f
                    graded[2] = blue / 255f
                    PackArt.apply(look, clip.filterIntensity, graded)
                    red = (graded[0] * 255f).roundToInt().coerceIn(0, 255)
                    green = (graded[1] * 255f).roundToInt().coerceIn(0, 255)
                    blue = (graded[2] * 255f).roundToInt().coerceIn(0, 255)
                }
                if (tool != null) {
                    graded[0] = red / 255f
                    graded[1] = green / 255f
                    graded[2] = blue / 255f
                    PackArt.apply(tool, 1f, graded)
                    red = (graded[0] * 255f).roundToInt().coerceIn(0, 255)
                    green = (graded[1] * 255f).roundToInt().coerceIn(0, 255)
                    blue = (graded[2] * 255f).roundToInt().coerceIn(0, 255)
                }
                if (hasGrade) {
                    if (bw) {
                        val lum = (red * 0.299 + green * 0.587 + blue * 0.114).roundToInt()
                        red += ((lum - red) * bwStrength).roundToInt()
                        green += ((lum - green) * bwStrength).roundToInt()
                        blue += ((lum - blue) * bwStrength).roundToInt()
                    } else {
                        if (abs(satFactor - 1f) > 0.02f) {
                            val lum = (red * 0.299f + green * 0.587f + blue * 0.114f)
                            red = (lum + (red - lum) * satFactor).roundToInt().coerceIn(0, 255)
                            green = (lum + (green - lum) * satFactor).roundToInt().coerceIn(0, 255)
                            blue = (lum + (blue - lum) * satFactor).roundToInt().coerceIn(0, 255)
                        }
                        if (warm) {
                            red = (red * 1.12f).roundToInt().coerceIn(0, 255)
                            blue = (blue * 0.88f).roundToInt().coerceIn(0, 255)
                        } else if (cool) {
                            red = (red * 0.92f).roundToInt().coerceIn(0, 255)
                            blue = (blue * 1.12f).roundToInt().coerceIn(0, 255)
                        }
                    }
                    if (abs(contrastMul - 1f) > 0.02f || abs(brightOff) > 0.5f) {
                        red = (((red - 128) * contrastMul + 128 + brightOff).roundToInt()).coerceIn(0, 255)
                        green = (((green - 128) * contrastMul + 128 + brightOff).roundToInt()).coerceIn(0, 255)
                        blue = (((blue - 128) * contrastMul + 128 + brightOff).roundToInt()).coerceIn(0, 255)
                    }
                }
                val shown = if (shape == null) weight else weight * shape.coverage(x + 0.5f, y + 0.5f, width, height)
                if (shown < 0.999) {
                    data[i] = ((red * shown).roundToInt().coerceIn(0, 255) - 128).toByte()
                    data[i + 1] = ((green * shown).roundToInt().coerceIn(0, 255) - 128).toByte()
                    data[i + 2] = ((blue * shown).roundToInt().coerceIn(0, 255) - 128).toByte()
                } else if (hasGrade || look != null) {
                    data[i] = (red - 128).toByte()
                    data[i + 1] = (green - 128).toByte()
                    data[i + 2] = (blue - 128).toByte()
                }
            }
        }
    }

    internal fun publish(context: Context, rendered: File): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, rendered.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CipCit")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return persistAppFileFallback(context, rendered)
            return try {
                resolver.openOutputStream(uri).use { sink ->
                    requireNotNull(sink)
                    rendered.inputStream().use { it.copyTo(sink) }
                }
                val changed = resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) },
                    null,
                    null,
                )
                if (changed == 1) uri else {
                    runCatching { resolver.delete(uri, null, null) }
                    persistAppFileFallback(context, rendered)
                }
            } catch (_: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                persistAppFileFallback(context, rendered)
            }
        }
        return try {
            @Suppress("DEPRECATION")
            val moviesDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CipCit")
            moviesDir.mkdirs()
            if (moviesDir.isDirectory && moviesDir.canWrite()) {
                val dest = File(moviesDir, rendered.name)
                rendered.copyTo(dest, overwrite = true)
                runCatching {
                    MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
                }
                Uri.fromFile(dest)
            } else {
                persistAppFileFallback(context, rendered)
            }
        } catch (_: Exception) {
            persistAppFileFallback(context, rendered)
        }
    }

    private fun persistAppFileFallback(context: Context, rendered: File): Uri {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "CipCit").apply {
            mkdirs()
        }
        val dest = File(dir, rendered.name)
        rendered.copyTo(dest, overwrite = true)
        return Uri.fromFile(dest)
    }
}
