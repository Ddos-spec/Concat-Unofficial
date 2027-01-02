package uniffi.concat_mobile

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.SingleColorLut
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Export through the phone's hardware codecs (Media3 Transformer / MediaCodec): audio is kept
 * and mixed across added audio tracks, color filters/retouch/effects run on GPU shaders, and text
 * overlays are real text. Motion, fades, transitions, photos and overlay (picture-in-picture)
 * clips are all rendered here; only speed curves, reverse, freeze, masks outside the matte set
 * and timeline gaps on the main track fall back to [TimelineExporter].
 */
internal object HardwareExporter {
    /**
     * The codec of the next export. Transformer falls back to H.264 on a phone without an HEVC
     * encoder. A software render is transcoded to it when its audio is muxed in.
     */
    @Volatile
    var videoMime: String = MimeTypes.VIDEO_H264

    fun supports(p: EditProject): Boolean {
        val main = TimelineOps.mainClips(p.clips)
        if (main.isEmpty()) return false
        var cursor = 0.0
        for (c in main) {
            if (abs(c.start - cursor) > 0.03) return false // gaps/overlaps need a compositor
            cursor = c.start + c.duration
            // A reversed clip is turned around into a file of its own first.
            val plain = GlShaderEffects.supportsMatte(c) && retimes(c) &&
                c.duration > 0.0 && File(c.sourcePath).isFile
            // Removing the background reads every frame's pixels, which the software path does.
            // So does a crop window that moves (auto reframe).
            if (!plain || c.cutout.isNotEmpty() || c.bodyFx.isNotEmpty() || c.focusX.isNotEmpty()) return false
            // In-between frames are made from pixels too.
            if (c.smooth && EditOps.isSlowed(c)) return false
        }
        // Overlay frames are decoded one by one into the layer bitmap, so any timing works there.
        if (!TimelineOps.overlayClips(p.clips).all { File(it.sourcePath).isFile }) return false
        // Text behind people needs the pixels of each finished frame.
        if (p.texts.any { it.behind }) return false
        // An adjustment layer changes a clip's grade part way through it.
        if (p.texts.any { it.isAdjust }) return false
        // The layer bitmap is laid over the video, so it cannot mix with it; the software path can.
        if (TimelineOps.overlayClips(p.clips).any { Blend.of(it) != null }) return false
        return p.audios.all { a -> a.duration > 0.0 && File(a.sourcePath).isFile }
    }

    /** Whether the hardware path can play [c] at its own speed: a held frame, a curve whose pitch
     * is kept, or a constant rate. */
    private fun retimes(c: ClipView): Boolean = when {
        c.frozen -> true
        c.speedCurve.size >= 2 -> c.pitchPreserve && runCatching { EditOps.audioSpeedSegments(c) }.isSuccess
        else -> c.playbackRate in 0.25..4.0
    }

    /** A speed curve as Media3 reads it: one speed for each stretch of source time. */
    internal fun speedProvider(segments: List<AudioSpeedSegment>): SpeedProvider = object : SpeedProvider {
        private fun segmentIndex(timeUs: Long): Int {
            var low = 0
            var high = segments.lastIndex
            while (low < high) {
                val mid = (low + high + 1) ushr 1
                if (segments[mid].sourceStartUs <= timeUs) low = mid else high = mid - 1
            }
            return low
        }
        override fun getSpeed(timeUs: Long): Float = segments[segmentIndex(timeUs)].speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
            segments.getOrNull(segmentIndex(timeUs) + 1)?.sourceStartUs ?: C.TIME_UNSET
    }

    /** [c] as a forward clip of a new file that holds its footage, picture and sound, backwards. */
    private suspend fun turnedAround(context: Context, c: ClipView, temps: MutableList<File>): ClipView {
        val span = if (c.speedCurve.size >= 2) {
            EditOps.audioSpeedSegments(c).last().sourceEndUs / 1_000_000.0
        } else EditOps.sourceSpan(c)
        fun temp(suffix: String) = File.createTempFile("concat-reverse-", suffix, context.cacheDir).also { temps.add(it) }
        val picture = temp(".mp4")
        var file = picture
        val sound = withContext(Dispatchers.IO) {
            VideoReverser.reverse(
                File(c.sourcePath), (c.sourceOffset * 1_000_000.0).roundToLong(),
                ((c.sourceOffset + span) * 1_000_000.0).roundToLong(), picture,
            )
            if (!hasAudioTrack(c.sourcePath)) null
            else ReverseAudio.render(File(c.sourcePath), c.sourceOffset, span, temp(".wav"))
        }
        if (sound != null) {
            // Put back together, so that speed, volume and voice treat it like any other clip.
            val composition = Composition.Builder(
                listOf(
                    EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(picture))).build()).build(),
                    EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(sound))).build()).build(),
                ),
            ).build()
            file = temp(".mp4")
            runTransformer(context, composition, file)
        }
        return c.copy(sourcePath = file.absolutePath, sourceOffset = 0.0, sourceDuration = span, reversed = false)
    }

    /**
     * Media3 loads no GIF as a picture. A GIF clip is a still everywhere else in the app (its
     * first frame), so the encoder is handed that frame as a PNG. Null for any other picture.
     */
    internal fun pictureForEncoder(context: Context, path: String): File? {
        if (!path.endsWith(".gif", ignoreCase = true)) return null
        val frame = android.graphics.BitmapFactory.decodeFile(path)
            ?: error("Gambar tidak bisa dibaca dari ${File(path).name}.")
        val file = File.createTempFile("concat-gif-", ".png", context.cacheDir)
        file.outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        frame.recycle()
        return file
    }

    /** The frame a frozen clip holds, as a picture file. */
    private fun freezeStill(context: Context, c: ClipView): File {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(c.sourcePath)
            val at = (EditOps.sampleSourceTime(c, 0.0) * 1_000_000.0).roundToLong().coerceAtLeast(0L)
            val frame = retriever.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: error("Bingkai beku tidak bisa dibaca dari ${File(c.sourcePath).name}.")
            val file = File.createTempFile("concat-freeze-", ".png", context.cacheDir)
            file.outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            frame.recycle()
            return file
        } finally {
            retriever.release()
        }
    }

    /** Sound of overlay clips, mixed like added audio tracks. */
    internal fun overlayAudio(p: EditProject): List<AudioItem> = TimelineOps.overlayClips(p.clips)
        .filter { !MediaKind.isPhoto(it.sourcePath) && EditOps.peakVolume(it) > 0.001 && !it.reversed && !it.frozen && hasAudioTrack(it.sourcePath) }
        .map {
            AudioItem(
                id = "overlay-${it.id}",
                sourcePath = it.sourcePath,
                start = it.start,
                duration = it.duration,
                sourceOffset = it.sourceOffset,
                volume = it.volume,
                volumeKeys = it.motionVolume,
                fadeIn = it.fadeIn,
                fadeOut = it.fadeOut,
                playbackRate = it.playbackRate,
                pitchPreserve = it.pitchPreserve,
                voice = it.voice,
            )
        }

    fun hasAudioTrack(path: String): Boolean {
        val f = File(path)
        if (!f.isFile || f.length() < 32L) return false
        if (f.extension.equals("wav", ignoreCase = true) || f.extension.equals("m4a", ignoreCase = true) ||
            f.extension.equals("mp3", ignoreCase = true) || f.extension.equals("aac", ignoreCase = true)
        ) {
            return true
        }
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(f.absolutePath)
            (0 until extractor.trackCount).any { idx ->
                extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun audioGainProcessors(volume: Double): List<AudioProcessor> {
        if (abs(volume - 1.0) <= 0.01) return emptyList()
        return listOf(GainAudioProcessor(volume.toFloat().coerceIn(0f, 4f)))
    }

    internal fun volumeProcessors(volume: Double, keys: List<Pair<Double, Double>>): List<AudioProcessor> =
        if (keys.isEmpty()) audioGainProcessors(volume) else listOf(VolumeKeysProcessor(keys))

    /** Gain that follows volume keyframes; runs after any speed change, so time is timeline time. */
    private class VolumeKeysProcessor(private val keys: List<Pair<Double, Double>>) : BaseAudioProcessor() {
        private var sampleRate = 44100
        private var channels = 2
        private var framesDone = 0L
        private var gain = 0f

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != 2) return AudioProcessor.AudioFormat.NOT_SET
            sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
            channels = inputAudioFormat.channelCount.coerceAtLeast(1)
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            val out = replaceOutputBuffer(remaining)
            out.order(ByteOrder.LITTLE_ENDIAN)
            val prevOrder = inputBuffer.order()
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            var first = true
            while (inputBuffer.remaining() >= channels * 2) {
                // Every few milliseconds is smooth enough and far cheaper than every frame.
                if (first || framesDone % 256L == 0L) {
                    gain = EditOps.keyed(keys, framesDone.toDouble() / sampleRate, 1.0).toFloat().coerceIn(0f, 4f)
                    first = false
                }
                for (channel in 0 until channels) {
                    val scaled = (inputBuffer.short * gain).roundToInt()
                    out.putShort(scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
                framesDone++
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            inputBuffer.order(prevOrder)
            out.flip()
        }

        override fun onFlush() {
            framesDone = 0L
        }

        override fun onReset() {
            framesDone = 0L
        }
    }

    private class GainAudioProcessor(private val gain: Float) : BaseAudioProcessor() {
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != 2) return AudioProcessor.AudioFormat.NOT_SET
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            val out = replaceOutputBuffer(remaining)
            out.order(ByteOrder.LITTLE_ENDIAN)
            val prevOrder = inputBuffer.order()
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            while (inputBuffer.remaining() >= 2) {
                val sample = inputBuffer.short
                val scaled = (sample * gain).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
                out.putShort(scaled)
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            inputBuffer.order(prevOrder)
            out.flip()
        }
    }

    private class FadeAudioProcessor(
        private val totalUs: Long,
        private val fadeInUs: Long,
        private val fadeOutUs: Long,
    ) : BaseAudioProcessor() {
        private var sampleRate = 44100
        private var channels = 2
        private var samplesProcessed = 0L

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != 2) return AudioProcessor.AudioFormat.NOT_SET
            sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
            channels = inputAudioFormat.channelCount.coerceAtLeast(1)
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            val out = replaceOutputBuffer(remaining)
            out.order(ByteOrder.LITTLE_ENDIAN)
            val prevOrder = inputBuffer.order()
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            val frameBytes = channels * 2
            val frames = remaining / frameBytes
            for (i in 0 until frames) {
                val timeUs = (samplesProcessed * 1_000_000L) / sampleRate
                val inGain = if (fadeInUs <= 0L) 1.0 else (timeUs.toDouble() / fadeInUs).coerceIn(0.0, 1.0)
                val outGain = if (fadeOutUs <= 0L || totalUs <= 0L) 1.0 else ((totalUs - timeUs).toDouble() / fadeOutUs).coerceIn(0.0, 1.0)
                val gain = (inGain * outGain).coerceIn(0.0, 1.0)
                for (ch in 0 until channels) {
                    val sample = inputBuffer.short
                    val scaled = (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    out.putShort(scaled)
                }
                samplesProcessed++
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            inputBuffer.order(prevOrder)
            out.flip()
        }

        override fun onFlush() {
            samplesProcessed = 0L
        }

        override fun onReset() {
            samplesProcessed = 0L
        }
    }

    private fun effectForName(raw: String, clock: (() -> Double)? = null): List<Effect> {
        val name = raw.trim()
        if (name.isBlank()) return emptyList()
        GlShaderEffects.named(name, clock)?.let { return listOf(it) }
        val strength = EffectStrength.of(name)
        if (name.startsWith("Hitam Putih", ignoreCase = true) && strength < 1f) {
            return listOf(GradeEffect(ColorGrade.Params(ColorGrade.matrix("Mono B&W", strength), 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
        }
        return when {
            name.contains("Mono", ignoreCase = true) ||
                name.contains("B&W", ignoreCase = true) ||
                name.contains("Hitam Putih", ignoreCase = true) -> listOf(
                RgbFilter.createGrayscaleFilter(),
            )
            name.contains("Dingin", ignoreCase = true) -> listOf(
                RgbAdjustment.Builder().setRedScale(0.90f).setGreenScale(1.02f).setBlueScale(1.14f).build(),
            )
            name.contains("Hangat", ignoreCase = true) ||
                name.contains("CineWarm", ignoreCase = true) -> listOf(
                RgbAdjustment.Builder().setRedScale(1.12f).setGreenScale(1.02f).setBlueScale(0.88f).build(),
            )
            name.contains("Sinematik", ignoreCase = true) ||
                name.contains("Film", ignoreCase = true) -> listOf(
                Contrast(0.16f),
                HslAdjustment.Builder().adjustSaturation(-8f).build(),
                RgbAdjustment.Builder().setRedScale(1.04f).setGreenScale(1.0f).setBlueScale(1.08f).build(),
            )
            name.contains("Cerah", ignoreCase = true) -> listOf(
                Brightness(0.08f),
                HslAdjustment.Builder().adjustSaturation(15f).build(),
            )
            name.contains("Retro", ignoreCase = true) -> listOf(
                Contrast(0.14f),
                RgbAdjustment.Builder().setRedScale(1.08f).setGreenScale(1.02f).setBlueScale(0.90f).build(),
            )
            name.contains("Kontras", ignoreCase = true) -> listOf(Contrast(0.25f))
            name.contains("Neon", ignoreCase = true) ||
                name.contains("Klub malam", ignoreCase = true) ||
                name.contains("Glitch", ignoreCase = true) -> listOf(
                Contrast(0.20f),
                HslAdjustment.Builder().adjustSaturation(25f).build(),
            )
            name.contains("Blur", ignoreCase = true) ||
                name.contains("Kabur", ignoreCase = true) -> listOf(GaussianBlur(6f))
            name.contains("Bloom", ignoreCase = true) -> listOf(Brightness(0.08f), Contrast(0.15f))
            name.contains("Jedag", ignoreCase = true) ||
                name.contains("Guncangan", ignoreCase = true) -> listOf(
                Contrast(0.18f),
                HslAdjustment.Builder().adjustSaturation(18f).build(),
            )
            else -> listOf(Contrast(0.08f))
        }
    }

    /** Same clip-local color transforms and order used by hardware export. */
    internal fun clipColorEffects(clip: ClipView): List<Effect> = buildList {
        if (abs(clip.brightness) > 0.01f) add(Brightness(clip.brightness.coerceIn(-0.95f, 0.95f)))
        if (abs(clip.contrast) > 0.01f) add(Contrast(clip.contrast.coerceIn(-0.95f, 0.95f)))
        if (abs(clip.saturation) > 0.5f) add(HslAdjustment.Builder().adjustSaturation(clip.saturation.coerceIn(-100f, 100f)).build())
        if (clip.adjust.isNotBlank()) addAll(effectForName(clip.adjust))
        // Library filters run in the grade shader (with intensity); unknown names keep the old mapping.
        if (clip.filterName.startsWith(PackArt.LOOK_PREFIX)) {
            // A look this APK does not carry draws nothing rather than a guess by its name.
            PackArt.table(clip.filterName)?.let {
                if (clip.filterIntensity > 0f) add(SingleColorLut.createFromCube(PackArt.cube(it, clip.filterIntensity)))
            }
        } else if (clip.filterName.isNotBlank() && !ColorGrade.hasFilter(clip.filterName)) {
            addAll(effectForName(clip.filterName))
        }
        ColorTools.table(clip.curves, clip.hsl)?.let { add(SingleColorLut.createFromCube(PackArt.cube(it, 1f))) }
        val grade = ColorGrade.params(clip)
        if (!grade.isIdentity) add(GradeEffect(grade))
    }

    /** Color-only effects common to a clip preview and the hardware pipeline.
     * Timeline overlays, masks and transitions require a composition renderer. */
    internal fun sharedColorEffects(clip: ClipView, effects: List<String>): List<Effect> =
        clipColorEffects(clip) + GlShaderEffects.matte(clip) + effects.distinct().flatMap { effectForName(it) }

    /** Colour, placement on the [w] x [h] canvas, matte and motion of one main-track clip. */
    internal fun canvasEffects(project: EditProject, c: ClipView, w: Int, h: Int): List<Effect> = buildList {
        val colors = clipColorEffects(c)
        val background = CanvasBackground.parse(c.background)
        addAll(colors.filterNot { it is GradeEffect })
        if (background == null) {
            add(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            addAll(colors.filterIsInstance<GradeEffect>())
            if (hasLight(c)) add(LightEffect(c))
            addAll(GlShaderEffects.matte(ClipMotion.withoutKeyedOpacity(c)))
            if (ClipMotion.animates(c, project)) add(MotionEffect(c, project))
        } else {
            // Grade and matte the picture alone; the canvas step blends its opacity over the background.
            addAll(colors.filterIsInstance<GradeEffect>())
            if (hasLight(c)) add(LightEffect(c))
            addAll(GlShaderEffects.matte(c.copy(opacity = 1.0)))
            add(CanvasFillEffect(w, h, background, c))
            if (ClipMotion.hasTransition(c, project)) add(MotionEffect(c, project, transitionOnly = true))
        }
    }

    /**
     * What the preview player runs on the main picture: the same steps, in the same order, as one
     * clip of the export. Pose, canvas background and overlays are drawn by the editor around it.
     */
    internal fun previewEffects(
        clip: ClipView,
        effects: List<String>,
        canvasAspect: Float,
        clock: (() -> Double)? = null,
    ): List<Effect> = buildList {
        val colors = clipColorEffects(clip)
        addAll(Framing.geometryEffects(clip))
        addAll(colors.filterNot { it is GradeEffect })
        // With a background the picture keeps its shape and the editor draws what surrounds it.
        val whole = CanvasBackground.parse(clip.background) != null
        if (canvasAspect > 0f && !whole) {
            add(Presentation.createForAspectRatio(canvasAspect, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        }
        addAll(colors.filterIsInstance<GradeEffect>())
        if (hasLight(clip)) add(LightEffect(clip, clock))
        addAll(GlShaderEffects.matte(if (whole) clip.copy(opacity = 1.0) else ClipMotion.withoutKeyedOpacity(clip)))
        addAll(effects.distinct().flatMap { effectForName(it, clock) })
    }

    suspend fun export(
        context: Context,
        project: EditProject,
        maxHeight: Int,
        fps: Int,
        onProgress: (Float) -> Unit = {},
    ): Uri {
        val out = render(context, project, maxHeight, fps, onProgress)
        return try {
            withContext(Dispatchers.IO) { TimelineExporter.publish(context, out) }
        } finally {
            runCatching { out.delete() }
        }
    }

    /** The finished video as a file in the cache, for the caller to keep or publish. */
    suspend fun render(
        context: Context,
        project: EditProject,
        maxHeight: Int,
        fps: Int,
        onProgress: (Float) -> Unit = {},
    ): File {
        val ordered = TimelineOps.mainClips(project.clips)
        val (w, h) = withContext(Dispatchers.IO) { targetSize(project, ordered.first(), maxHeight) }
        val videoTotalSec = TimelineOps.duration(project.clips)

        var hasAnyAudio = false
        val stills = ArrayList<File>()
        // Reversed clips are turned around before the timeline is put together, and from then on
        // are ordinary clips that start at the top of their own file.
        val turned = try {
            ordered.map { c ->
                if (!c.reversed || c.frozen || MediaKind.isPhoto(c.sourcePath)) c
                else turnedAround(context, c, stills)
            }
        } catch (error: Throwable) {
            stills.forEach { runCatching { it.delete() } }
            throw error
        }
        val items = withContext(Dispatchers.IO) {
            turned.map { c ->
                if (MediaKind.isPhoto(c.sourcePath)) {
                    val still = pictureForEncoder(context, c.sourcePath)?.also { stills.add(it) }
                        ?: return@map photoItem(project, c, w, h, fps)
                    return@map photoItem(project, c.copy(sourcePath = still.absolutePath), w, h, fps)
                }
                // A frozen clip is one picture held: taken from the video once, then like a photo.
                if (c.frozen) {
                    val still = freezeStill(context, c).also { stills.add(it) }
                    return@map photoItem(project, c.copy(sourcePath = still.absolutePath), w, h, fps)
                }
                val segments = if (c.speedCurve.size >= 2) EditOps.audioSpeedSegments(c) else emptyList()
                val span = segments.lastOrNull()?.let { it.sourceEndUs / 1_000_000.0 } ?: (c.duration * c.playbackRate)
                val startMs = (c.sourceOffset * 1000).toLong().coerceAtLeast(0L)
                val endMs = ((c.sourceOffset + span) * 1000).toLong().coerceAtLeast(startMs + 50L)
                val media = MediaItem.Builder()
                    .setUri(Uri.fromFile(File(c.sourcePath)))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .setEndPositionMs(endMs)
                            .build(),
                    )
                    .build()
                val clipHasAudio = hasAudioTrack(c.sourcePath)
                val video = ArrayList<Effect>()
                val audio = ArrayList<AudioProcessor>()
                val voicePitch = VoiceStyle.pitch(c.voice)
                if (segments.isNotEmpty()) {
                    val provider = speedProvider(segments)
                    video.add(SpeedChangeEffect(provider))
                    if (clipHasAudio) {
                        audio.add(SpeedChangingAudioProcessor(provider))
                        if (voicePitch != 1f) audio.add(SonicAudioProcessor().apply { setPitch(voicePitch) })
                    }
                } else if (abs(c.playbackRate - 1.0) > 0.001) {
                    val rate = c.playbackRate.toFloat()
                    video.add(SpeedChangeEffect(rate))
                    if (clipHasAudio) {
                        audio.add(
                            SonicAudioProcessor().apply {
                                setSpeed(rate)
                                setPitch((if (c.pitchPreserve) 1.0f else rate) * voicePitch)
                            }
                        )
                    }
                } else if (voicePitch != 1f && clipHasAudio) {
                    audio.add(SonicAudioProcessor().apply { setPitch(voicePitch) })
                }
                if (clipHasAudio) {
                    hasAnyAudio = true
                    // Always keep 0-gain audio stream if track exists so clip transitions never drop the audio graph.
                    audio.addAll(volumeProcessors(c.volume, c.motionVolume))
                }
                video.addAll(Framing.geometryEffects(c))
                video.addAll(canvasEffects(project, c, w, h))
                EditedMediaItem.Builder(media)
                    .setRemoveAudio(!clipHasAudio)
                    .setEffects(Effects(audio, video))
                    .build()
            }
        }

        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences.add(EditedMediaItemSequence.Builder().apply { items.forEach { addItem(it) } }.build())

        val extraAudioSeqs = withContext(Dispatchers.IO) {
            buildAudioSequences(project.audios + overlayAudio(project), videoTotalSec)
        }
        if (extraAudioSeqs.isNotEmpty()) {
            hasAnyAudio = true
            sequences.addAll(extraAudioSeqs)
        }

        val compositionVideo = ArrayList<Effect>()
        if (fps in 1..59) compositionVideo.add(FrameDropEffect.createDefaultFrameDropEffect(fps.toFloat()))
        project.effects.distinct().forEach { fx -> compositionVideo.addAll(effectForName(fx)) }
        val frames = FrameCache()
        val needsLayers = project.texts.isNotEmpty() || TimelineOps.overlayClips(project.clips).isNotEmpty() ||
            EditOps.transitionBoundaries(project.clips).any {
                EditOps.transitionAt(project, it)?.let { cut -> TransitionStyle.fromKey(cut.type).usesPartner } == true
            }
        if (needsLayers) {
            val overlays: List<TextureOverlay> = listOf(LayerBitmapOverlay(project, LayerPainter(frames)))
            compositionVideo.add(OverlayEffect(ImmutableList.copyOf(overlays)))
        }
        val composition = Composition.Builder(sequences)
            .experimentalSetForceAudioTrack(hasAnyAudio)
            .setEffects(Effects(emptyList(), compositionVideo))
            .build()

        val out = File(context.cacheDir, "concat-export-${System.currentTimeMillis()}.mp4")
        try {
            runTransformer(context, composition, out, onProgress)
            require(out.isFile && out.length() > 1024L) { "Encoder tidak menghasilkan video." }
            return out
        } catch (error: Throwable) {
            runCatching { out.delete() }
            throw error
        } finally {
            frames.close()
            stills.forEach { runCatching { it.delete() } }
        }
    }

    private fun photoItem(project: EditProject, c: ClipView, w: Int, h: Int, fps: Int): EditedMediaItem {
        val durationMs = (c.duration * 1000.0).roundToLong().coerceAtLeast(50L)
        val media = MediaItem.Builder()
            .setUri(Uri.fromFile(File(c.sourcePath)))
            .setImageDurationMs(durationMs)
            .build()
        val video = ArrayList<Effect>()
        video.addAll(Framing.geometryEffects(c))
        video.addAll(canvasEffects(project, c, w, h))
        return EditedMediaItem.Builder(media)
            .setDurationUs(durationMs * 1000L)
            .setFrameRate(fps.coerceIn(1, 60))
            .setEffects(Effects(emptyList(), video))
            .build()
    }

    /**
     * Attaches mixed source-clip + added audio tracks onto a software-rendered visual MP4
     * produced by [TimelineExporter] (used for reverse/freeze/mask/transition/fade projects).
     */
    suspend fun muxProjectAudioOverRenderedVideo(
        context: Context,
        renderedVideo: File,
        project: EditProject,
    ): File {
        if (project.clips.isEmpty()) return renderedVideo
        val reverseFiles = ArrayList<File>()
        try {
        val audioSeqs = projectAudio(context, project, reverseFiles)
        if (audioSeqs.isEmpty()) return renderedVideo

        val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(renderedVideo)))
            .setRemoveAudio(true)
            .build()
        val sequences = ArrayList<EditedMediaItemSequence>(1 + audioSeqs.size)
        sequences.add(EditedMediaItemSequence.Builder(videoItem).build())
        sequences.addAll(audioSeqs)
        val composition = Composition.Builder(sequences)
            .experimentalSetForceAudioTrack(true)
            .build()
        val muxed = File(context.cacheDir, "concat-muxed-${System.currentTimeMillis()}.mp4")
        return try {
            runTransformer(context, composition, muxed)
            require(muxed.isFile && muxed.length() > 1024L) { "Mux audio gagal." }
            renderedVideo.delete()
            muxed
        } catch (error: Throwable) {
            runCatching { muxed.delete() }
            throw error
        }
        } finally {
            reverseFiles.forEach { runCatching { it.delete() } }
        }
    }

    /** The sound of the whole timeline, as sequences laid over each other. */
    private suspend fun projectAudio(
        context: Context,
        project: EditProject,
        reverseFiles: MutableList<File>,
    ): List<EditedMediaItemSequence> {
        // Main-track sound is laid end to end; overlay sound joins the added audio tracks.
        val ordered = TimelineOps.mainClips(project.clips).filterNot { MediaKind.isPhoto(it.sourcePath) }
        val videoTotalSec = TimelineOps.duration(project.clips)
        return withContext(Dispatchers.IO) {
            val out = ArrayList<EditedMediaItemSequence>()
            val clipAudioSeq = EditedMediaItemSequence.Builder()
            var clipCursorUs = 0L
            var hasClipAudio = false
            for (c in ordered) {
                // A held frame is silent, as it is in the preview.
                if (c.frozen || EditOps.peakVolume(c) <= 0.001 || !hasAudioTrack(c.sourcePath)) continue
                val startUs = (c.start * 1_000_000.0).roundToLong().coerceAtLeast(clipCursorUs)
                val durUs = (c.duration * 1_000_000.0).roundToLong().coerceAtLeast(50_000L)
                if (startUs > clipCursorUs + 10_000L) clipAudioSeq.addGap(startUs - clipCursorUs)
                val speedSegments = if (c.speedCurve.size >= 2) EditOps.audioSpeedSegments(c) else emptyList()
                val sourceSpan = if (speedSegments.isNotEmpty()) speedSegments.last().sourceEndUs / 1_000_000.0 else c.duration * c.playbackRate
                val audioSource = if (c.reversed) {
                    val temp = File.createTempFile("concat-reverse-", ".wav", context.cacheDir)
                    reverseFiles.add(temp)
                    // The reverse starts at the end of the original clip span;
                    // the speed curve then consumes that WAV from its beginning.
                    ReverseAudio.render(File(c.sourcePath), c.sourceOffset, EditOps.sourceSpan(c), temp)
                } else File(c.sourcePath)
                val startMs = if (c.reversed) 0L else (c.sourceOffset * 1000.0).roundToLong().coerceAtLeast(0L)
                val endMs = ((if (c.reversed) 0.0 else c.sourceOffset) + sourceSpan).times(1000.0).roundToLong().coerceAtLeast(startMs + 50L)
                val media = MediaItem.Builder()
                    .setUri(Uri.fromFile(audioSource))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(startMs)
                            .setEndPositionMs(endMs)
                            .build(),
                    )
                    .build()
                val processors = ArrayList<AudioProcessor>()
                if (speedSegments.isNotEmpty()) {
                    processors.add(SpeedChangingAudioProcessor(speedProvider(speedSegments)))
                    if (VoiceStyle.pitch(c.voice) != 1f) {
                        processors.add(SonicAudioProcessor().apply { setPitch(VoiceStyle.pitch(c.voice)) })
                    }
                } else if (abs(c.playbackRate - 1.0) > 0.001) {
                    val rate = c.playbackRate.toFloat()
                    processors.add(
                        SonicAudioProcessor().apply {
                            setSpeed(rate)
                            setPitch((if (c.pitchPreserve) 1.0f else rate) * VoiceStyle.pitch(c.voice))
                        }
                    )
                } else if (VoiceStyle.pitch(c.voice) != 1f) {
                    processors.add(SonicAudioProcessor().apply { setPitch(VoiceStyle.pitch(c.voice)) })
                }
                processors.addAll(volumeProcessors(c.volume, c.motionVolume))
                clipAudioSeq.addItem(
                    EditedMediaItem.Builder(media)
                        .setRemoveVideo(true)
                        .setEffects(Effects(processors, emptyList()))
                        .build(),
                )
                clipCursorUs = startUs + durUs
                hasClipAudio = true
            }
            if (hasClipAudio) out.add(clipAudioSeq.build())
            out.addAll(buildAudioSequences(project.audios + overlayAudio(project), videoTotalSec))
            out
        }
    }

    /** Writes only the sound of the project, as AAC in an MP4 container (.m4a). */
    suspend fun renderAudio(context: Context, project: EditProject): File {
        require(project.clips.isNotEmpty()) { "Tidak ada klip untuk diekspor." }
        val reverseFiles = ArrayList<File>()
        try {
            val sequences = projectAudio(context, project, reverseFiles)
            require(sequences.isNotEmpty()) { "Proyek ini tidak punya suara." }
            val composition = Composition.Builder(sequences)
                .experimentalSetForceAudioTrack(true)
                .build()
            val out = File(context.cacheDir, "cipcit-audio-${System.currentTimeMillis()}.m4a")
            return try {
                runTransformer(context, composition, out)
                require(out.isFile && out.length() > 1024L) { "Ekspor audio gagal." }
                out
            } catch (error: Throwable) {
                runCatching { out.delete() }
                throw error
            }
        } finally {
            reverseFiles.forEach { runCatching { it.delete() } }
        }
    }

    private fun buildAudioSequences(
        audios: List<AudioItem>,
        videoTotalSec: Double,
    ): List<EditedMediaItemSequence> {
        val audioLanes = ArrayList<Pair<Long, EditedMediaItemSequence.Builder>>()
        for (a in audios.sortedBy { it.start }) {
            val loudest = a.volumeKeys.maxOfOrNull { it.second } ?: a.volume
            if (loudest <= 0.001 || a.duration <= 0.05 || !File(a.sourcePath).isFile) continue
            if (!hasAudioTrack(a.sourcePath)) continue
            if (a.start >= videoTotalSec - 0.02) continue
            val maxLenSec = min(a.duration, (videoTotalSec - a.start).coerceAtLeast(0.05))
            val startUs = (a.start * 1_000_000.0).roundToLong().coerceAtLeast(0L)
            val durUs = (maxLenSec * 1_000_000.0).roundToLong().coerceAtLeast(50_000L)
            val startMs = (a.sourceOffset * 1000.0).roundToLong().coerceAtLeast(0L)
            val endMs = ((a.sourceOffset + maxLenSec * a.playbackRate) * 1000.0).roundToLong().coerceAtLeast(startMs + 50L)
            val media = MediaItem.Builder()
                .setUri(Uri.fromFile(File(a.sourcePath)))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs)
                        .build(),
                )
                .build()
            val processors = ArrayList<AudioProcessor>()
            val voicePitch = VoiceStyle.pitch(a.voice)
            if (abs(a.playbackRate - 1.0) > 0.001 || voicePitch != 1f) {
                val rate = a.playbackRate.toFloat()
                processors.add(SonicAudioProcessor().apply {
                    setSpeed(rate)
                    setPitch((if (a.pitchPreserve) 1f else rate) * voicePitch)
                })
            }
            if (a.fadeIn > 0.01 || a.fadeOut > 0.01) {
                processors.add(
                    FadeAudioProcessor(
                        totalUs = durUs,
                        fadeInUs = (a.fadeIn * 1_000_000.0).roundToLong(),
                        fadeOutUs = (a.fadeOut * 1_000_000.0).roundToLong(),
                    )
                )
            }
            processors.addAll(volumeProcessors(a.volume, a.volumeKeys))
            val item = EditedMediaItem.Builder(media)
                .setRemoveVideo(true)
                .setEffects(Effects(processors, emptyList()))
                .build()
            val laneIdx = audioLanes.indexOfFirst { (cursorUs, _) -> startUs >= cursorUs - 10_000L }
            if (laneIdx >= 0) {
                val (cursorUs, seq) = audioLanes[laneIdx]
                if (startUs > cursorUs + 10_000L) seq.addGap(startUs - cursorUs)
                seq.addItem(item)
                audioLanes[laneIdx] = (maxOf(cursorUs, startUs) + durUs) to seq
            } else {
                val seq = EditedMediaItemSequence.Builder()
                if (startUs >= 10_000L) seq.addGap(startUs)
                seq.addItem(item)
                audioLanes.add((startUs + durUs) to seq)
            }
        }
        return audioLanes.map { (_, seq) -> seq.build() }
    }

    private suspend fun runTransformer(
        context: Context,
        composition: Composition,
        out: File,
        onProgress: (Float) -> Unit = {},
    ) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(videoMime)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) {
                                cont.resumeWithException(
                                    IllegalStateException("Ekspor gagal: ${exportException.message ?: exportException.errorCodeName}", exportException),
                                )
                            }
                        }
                    })
                    .build()
                cont.invokeOnCancellation { handler.post { transformer.cancel() } }
                transformer.start(composition, out.absolutePath)
                val holder = ProgressHolder()
                handler.post(object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress / 100f)
                        }
                        handler.postDelayed(this, 250L)
                    }
                })
            }
        }
    }

    /** Output size: the project's aspect (or the first clip's), capped on the SHORT side, even numbers. */
    private fun targetSize(project: EditProject, first: ClipView, cap: Int): Pair<Int, Int> {
        var sw = project.video.width.toInt()
        var sh = project.video.height.toInt()
        if (sw < 2 || sh < 2) {
            val (w, h) = if (MediaKind.isPhoto(first.sourcePath)) {
                FrameCache.photoSize(first.sourcePath) ?: (0 to 0)
            } else sourceSize(first.sourcePath)
            sw = w
            sh = h
        }
        require(sw >= 2 && sh >= 2) { "Ukuran video tidak terbaca." }
        val short = min(sw, sh)
        val scale = if (short > cap) cap.toDouble() / short else 1.0
        var w = (sw * scale).roundToInt()
        var h = (sh * scale).roundToInt()
        if (w % 2 != 0) w -= 1
        if (h % 2 != 0) h -= 1
        return w.coerceAtLeast(2) to h.coerceAtLeast(2)
    }

    private fun sourceSize(path: String): Pair<Int, Int> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) h to w else w to h
        } finally {
            runCatching { r.release() }
        }
    }
}
