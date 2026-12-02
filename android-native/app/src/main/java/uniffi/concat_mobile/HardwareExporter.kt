package uniffi.concat_mobile

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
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
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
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
 * overlays are real text. Projects with unsupported spatial/temporal ops (speed curves, reverse,
 * freeze, masks, transitions, fades, opacity < 1) fall back to [TimelineExporter].
 */
internal object HardwareExporter {
    fun supports(p: EditProject): Boolean {
        if (p.clips.isEmpty() || p.transitions.isNotEmpty()) return false
        if (p.effects.any {
                it.contains("Halo Blur", true) || it.contains("Bloom Pulse", true) ||
                    it.contains("Neon Glow", true) || it.contains("Retro DV", true) ||
                    it.contains("Skin Smooth", true) || it.startsWith("SkinSmooth:", true)
            }) return false
        val ordered = p.clips.sortedBy { it.start }
        var cursor = 0.0
        for (c in ordered) {
            if (c.lane != 0u) return false
            if (abs(c.start - cursor) > 0.03) return false // gaps/overlaps need a compositor
            cursor = c.start + c.duration
            val plain = c.speedCurve.size < 2 && !c.reversed && !c.frozen && c.mask.isBlank() &&
                c.chroma.isBlank() &&
                ClipAnimationPreset.fromKey(c.animation) == ClipAnimationPreset.NONE &&
                c.opacity >= 0.999 && c.motionOpacity.size < 2 && c.fadeIn <= 0.0 && c.fadeOut <= 0.0 &&
                c.playbackRate in 0.25..4.0 && c.duration > 0.0 && File(c.sourcePath).isFile
            if (!plain) return false
        }
        return p.audios.all { a -> a.duration > 0.0 && File(a.sourcePath).isFile }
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

    private fun effectForName(raw: String): List<Effect> {
        val name = raw.trim()
        if (name.isBlank()) return emptyList()
        return when {
            name.startsWith("SkinSmooth:", ignoreCase = true) -> {
                val strength = (name.substringAfter(":").toFloatOrNull() ?: 30f).coerceIn(0f, 100f)
                if (strength <= 2f) emptyList() else listOf(
                    GaussianBlur((0.4f + strength * 0.036f).coerceIn(0.4f, 4.0f)),
                    Brightness((strength * 0.0007f).coerceIn(0f, 0.08f)),
                )
            }
            name.contains("Skin Smooth", ignoreCase = true) -> listOf(
                GaussianBlur(1.5f),
                Brightness(0.04f),
            )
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
        if (clip.filterName.isNotBlank()) addAll(effectForName(clip.filterName))
    }

    suspend fun export(context: Context, project: EditProject, maxHeight: Int, fps: Int): Uri {
        val ordered = project.clips.sortedBy { it.start }
        val (w, h) = withContext(Dispatchers.IO) { targetSize(project, ordered.first(), maxHeight) }
        val videoTotalSec = ordered.maxOf { it.start + it.duration }

        var hasAnyAudio = false
        val items = withContext(Dispatchers.IO) {
            ordered.map { c ->
                val startMs = (c.sourceOffset * 1000).toLong().coerceAtLeast(0L)
                val endMs = ((c.sourceOffset + c.duration * c.playbackRate) * 1000).toLong().coerceAtLeast(startMs + 50L)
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
                if (abs(c.playbackRate - 1.0) > 0.001) {
                    val rate = c.playbackRate.toFloat()
                    video.add(SpeedChangeEffect(rate))
                    if (clipHasAudio) {
                        audio.add(
                            SonicAudioProcessor().apply {
                                setSpeed(rate)
                                setPitch(if (c.pitchPreserve) 1.0f else rate)
                            }
                        )
                    }
                }
                if (clipHasAudio) {
                    hasAnyAudio = true
                    // Always keep 0-gain audio stream if track exists so clip transitions never drop the audio graph.
                    audio.addAll(audioGainProcessors(c.volume))
                }
                val sx = if (c.mirror.equals("Horizontal", ignoreCase = true) || c.mirror.equals("Both", ignoreCase = true)) -1f else 1f
                val sy = if (c.mirror.equals("Vertical", ignoreCase = true) || c.mirror.equals("Both", ignoreCase = true)) -1f else 1f
                val rot = ((c.rotationDeg % 360) + 360) % 360
                if (sx < 0f || sy < 0f || rot != 0) {
                    val tx = ScaleAndRotateTransformation.Builder().setScale(sx, sy)
                    if (rot != 0) tx.setRotationDegrees((-rot).toFloat())
                    video.add(tx.build())
                }
                video.addAll(clipColorEffects(c))
                video.add(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
                EditedMediaItem.Builder(media)
                    .setRemoveAudio(!clipHasAudio)
                    .setEffects(Effects(audio, video))
                    .build()
            }
        }

        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences.add(EditedMediaItemSequence.Builder().apply { items.forEach { addItem(it) } }.build())

        val extraAudioSeqs = withContext(Dispatchers.IO) { buildAudioSequences(project.audios, videoTotalSec) }
        if (extraAudioSeqs.isNotEmpty()) {
            hasAnyAudio = true
            sequences.addAll(extraAudioSeqs)
        }

        val compositionVideo = ArrayList<Effect>()
        if (fps in 1..59) compositionVideo.add(FrameDropEffect.createDefaultFrameDropEffect(fps.toFloat()))
        project.effects.distinct().forEach { fx -> compositionVideo.addAll(effectForName(fx)) }
        val (stickers, captions) = project.texts.partition { it.stickerPlacement != null }
        val overlays = ArrayList<TextureOverlay>(2)
        if (stickers.isNotEmpty()) overlays.add(StickerBitmapOverlay(stickers))
        if (captions.isNotEmpty()) overlays.add(TimedTextOverlay(captions, h))
        if (overlays.isNotEmpty()) compositionVideo.add(OverlayEffect(ImmutableList.copyOf(overlays)))
        val composition = Composition.Builder(sequences)
            .experimentalSetForceAudioTrack(hasAnyAudio)
            .setEffects(Effects(emptyList(), compositionVideo))
            .build()

        val out = File(context.cacheDir, "concat-export-${System.currentTimeMillis()}.mp4")
        try {
            runTransformer(context, composition, out)
            require(out.isFile && out.length() > 1024L) { "Encoder tidak menghasilkan video." }
            return withContext(Dispatchers.IO) { TimelineExporter.publish(context, out) }
        } finally {
            runCatching { out.delete() }
        }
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
        val ordered = project.clips.sortedBy { it.start }
        val videoTotalSec = ordered.maxOfOrNull { it.start + it.duration } ?: return renderedVideo
        val reverseFiles = ArrayList<File>()
        try {
        val audioSeqs = withContext(Dispatchers.IO) {
            val out = ArrayList<EditedMediaItemSequence>()
            val clipAudioSeq = EditedMediaItemSequence.Builder()
            var clipCursorUs = 0L
            var hasClipAudio = false
            for (c in ordered) {
                if (c.volume <= 0.001 || !hasAudioTrack(c.sourcePath)) continue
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
                    val provider = object : SpeedProvider {
                        private fun segmentIndex(timeUs: Long): Int {
                            var low = 0
                            var high = speedSegments.lastIndex
                            while (low < high) {
                                val mid = (low + high + 1) ushr 1
                                if (speedSegments[mid].sourceStartUs <= timeUs) low = mid else high = mid - 1
                            }
                            return low
                        }
                        override fun getSpeed(timeUs: Long): Float = speedSegments[segmentIndex(timeUs)].speed
                        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
                            speedSegments.getOrNull(segmentIndex(timeUs) + 1)?.sourceStartUs ?: C.TIME_UNSET
                    }
                    processors.add(SpeedChangingAudioProcessor(provider))
                } else if (abs(c.playbackRate - 1.0) > 0.001) {
                    val rate = c.playbackRate.toFloat()
                    processors.add(
                        SonicAudioProcessor().apply {
                            setSpeed(rate)
                            setPitch(if (c.pitchPreserve) 1.0f else rate)
                        }
                    )
                }
                processors.addAll(audioGainProcessors(c.volume))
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
            out.addAll(buildAudioSequences(project.audios, videoTotalSec))
            out
        }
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

    private fun buildAudioSequences(
        audios: List<AudioItem>,
        videoTotalSec: Double,
    ): List<EditedMediaItemSequence> {
        val audioLanes = ArrayList<Pair<Long, EditedMediaItemSequence.Builder>>()
        for (a in audios.sortedBy { it.start }) {
            if (a.volume <= 0.001 || a.duration <= 0.05 || !File(a.sourcePath).isFile) continue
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
            if (abs(a.playbackRate - 1.0) > 0.001) {
                val rate = a.playbackRate.toFloat()
                processors.add(SonicAudioProcessor().apply {
                    setSpeed(rate)
                    setPitch(if (a.pitchPreserve) 1f else rate)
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
            processors.addAll(audioGainProcessors(a.volume))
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

    private suspend fun runTransformer(context: Context, composition: Composition, out: File) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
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
                cont.invokeOnCancellation { android.os.Handler(android.os.Looper.getMainLooper()).post { transformer.cancel() } }
                transformer.start(composition, out.absolutePath)
            }
        }
    }

    /** Output size: the project's aspect (or the first clip's), capped on the SHORT side, even numbers. */
    private fun targetSize(project: EditProject, first: ClipView, cap: Int): Pair<Int, Int> {
        var sw = project.video.width.toInt()
        var sh = project.video.height.toInt()
        if (sw < 2 || sh < 2) {
            val (w, h) = sourceSize(first.sourcePath)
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

    /** White bold caption near the bottom, shown only while a real text overlay is active. */
    private class TimedTextOverlay(private val texts: List<TextOverlayItem>, frameHeight: Int) : TextOverlay() {
        // Non-empty 1-space transparent placeholder prevents Media3 TextOverlay.getBitmap from
        // constructing a 0-width Bitmap on frames outside any active text interval.
        private val hiddenPlaceholder = SpannableString(" ").apply {
            setSpan(ForegroundColorSpan(Color.TRANSPARENT), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(AbsoluteSizeSpan(2), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        private val sizePx = (frameHeight * 0.04f).roundToInt().coerceAtLeast(14)

        private fun visibleItems(presentationTimeUs: Long): List<Pair<TextOverlayItem, Double>> {
            val t = presentationTimeUs / 1_000_000.0
            return texts.mapNotNull { item ->
                if (t < item.startSec || t > item.startSec + item.durationSec) return@mapNotNull null
                val alpha = EditOps.textOpacity(item, t).coerceIn(0.0, 1.0)
                if (alpha <= 0.01) null else (item to alpha)
            }
        }

        override fun getText(presentationTimeUs: Long): SpannableString {
            val visible = visibleItems(presentationTimeUs)
            if (visible.isEmpty()) return hiddenPlaceholder
            val sb = SpannableStringBuilder()
            for ((item, alpha) in visible) {
                if (sb.isNotEmpty()) sb.append('\n')
                val start = sb.length
                sb.append(item.text)
                val end = sb.length
                val fadedColor = Color.argb(
                    (Color.alpha(item.colorArgb) * alpha).roundToInt().coerceIn(0, 255),
                    Color.red(item.colorArgb),
                    Color.green(item.colorArgb),
                    Color.blue(item.colorArgb),
                )
                sb.setSpan(ForegroundColorSpan(fadedColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(AbsoluteSizeSpan(sizePx), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return if (sb.isEmpty()) hiddenPlaceholder else SpannableString.valueOf(sb)
        }

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            val visible = visibleItems(presentationTimeUs).isNotEmpty()
            return OverlaySettings.Builder()
                .setBackgroundFrameAnchor(0f, -0.8f)
                .setAlphaScale(if (visible) 1f else 0f)
                .build()
        }
    }
}
