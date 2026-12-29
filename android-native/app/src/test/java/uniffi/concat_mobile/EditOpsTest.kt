package uniffi.concat_mobile

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jcodec.api.FrameGrab
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.io.NIOUtils
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.jcodec.scale.ColorUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EditOpsTest {
    @Test
    fun speedPresetChangesOnlySelectedClipAndBuildsMatchingAudioMap() {
        val a = ClipView("a", "a.mp4", 0u, 0.0, 4.0, "a.mp4")
        val b = ClipView("b", "b.mp4", 0u, 4.0, 3.0, "b.mp4")
        val project = EditProject(listOf(a, b), emptyList(), emptyList(), VideoInfo(64u, 48u, 30.0))
        val updated = EditOps.setClipSpeedPreset(project, "a", "Montage")
        assertEquals(b.duration, updated.clips[1].duration, 0.0001)
        assertEquals(b.speedCurve, updated.clips[1].speedCurve)
        assertEquals(updated.clips[0].duration, updated.clips[1].start, 0.0001)
        val clip = updated.clips[0]
        val segments = EditOps.audioSpeedSegments(clip)
        assertTrue(segments.isNotEmpty())
        assertEquals(0L, segments.first().sourceStartUs)
        assertEquals(EditOps.integrateCurve(clip.speedCurve, clip.duration), segments.last().sourceEndUs / 1_000_000.0, 0.00001)
        for (i in 1 until segments.size) assertEquals(segments[i - 1].sourceEndUs, segments[i].sourceStartUs)
    }

    @Test
    fun splitCurveAndFreezeKeepOriginalSourceTimes() {
        val base = ClipView("curve", "clip.mp4", 0u, 0.0, 4.0, "clip.mp4", 2.0,
            playbackRate = 1.0, speedCurve = listOf(0.0 to 0.5, 4.0 to 1.5))
        for (reversed in listOf(false, true)) {
            val clip = base.copy(reversed = reversed)
            val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(64u, 48u, 15.0))
            val parts = EditOps.split(project, clip.id, 1.5).clips
            assertEquals(EditOps.sampleSourceTime(clip, 0.7), EditOps.sampleSourceTime(parts[0], 0.7), 0.002)
            assertEquals(EditOps.sampleSourceTime(clip, 2.7), EditOps.sampleSourceTime(parts[1], 1.2), 0.002)
            val frozen = EditOps.toggleFreezeAt(project, clip.id, 2.7).clips.single()
            assertEquals(EditOps.sampleSourceTime(clip, 2.7), EditOps.sampleSourceTime(frozen, 0.0), 0.002)
        }
    }

    @Test
    fun splitReversedClipKeepsSourceOrder() {
        val clip = ClipView("reverse", "clip.mp4", 0u, 0.0, 4.0, "clip.mp4", 2.0,
            playbackRate = 1.0, reversed = true)
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(64u, 48u, 15.0))
        val parts = EditOps.split(project, clip.id, 1.0).clips
        assertEquals(5.0, parts[0].sourceOffset, 0.001)
        assertEquals(2.0, parts[1].sourceOffset, 0.001)
        assertEquals(EditOps.sampleSourceTime(clip, 0.5), EditOps.sampleSourceTime(parts[0], 0.5), 0.001)
        assertEquals(EditOps.sampleSourceTime(clip, 2.0), EditOps.sampleSourceTime(parts[1], 1.0), 0.001)
    }

    @Test
    fun softwareExportUsesSelectedFrameRate() {
        val input = File.createTempFile("fps_input_", ".mp4").apply { deleteOnExit() }
        writeMarkedClip(input, frames = 15, fps = 15, width = 64, height = 48)
        val clip = ClipView("c1", "clip.mp4", 0u, 0.0, 1.0, input.absolutePath)
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(64u, 48u, 15.0))
        val dest = File.createTempFile("fps_output_", ".mp4").apply { deleteOnExit() }
        TimelineExporter.exportToFile(project, dest, 480, 30)
        val channel = NIOUtils.readableChannel(dest)
        try {
            assertEquals(30, FrameGrab.createFrameGrab(channel).videoTrack.meta.totalFrames)
        } finally {
            channel.close()
        }
    }

    @Test
    fun trimSplitSpeedTextEffectAndAspectReadBack() {
        val clip = ClipView(
            id = "c1",
            name = "talk.wav",
            lane = 0u,
            start = 0.0,
            duration = 10.0,
            sourcePath = "talk.wav",
            sourceOffset = 0.0,
            playbackRate = 1.0,
        )
        var project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1920u, 1080u, 30.0))

        project = EditOps.trim(project, "c1", 1.0, 9.0)
        val trimmed = project.clips.single()
        assertEquals(1.0, trimmed.sourceOffset, 0.001)
        assertEquals(8.0, trimmed.duration, 0.001)

        project = EditOps.split(project, trimmed.id, 4.0)
        assertEquals(2, project.clips.size)
        val left = project.clips[0]
        val right = project.clips[1]
        val covered = (left.sourceOffset) to (right.sourceOffset + right.duration * right.playbackRate)
        assertEquals(1.0, covered.first, 0.001)
        assertEquals(9.0, covered.second, 0.001)
        assertEquals(left.sourceOffset + left.duration * left.playbackRate, right.sourceOffset, 0.001)

        val beforeSpan = EditOps.sourceSpan(project.clips[0])
        project = EditOps.setPlaybackRate(project, project.clips[0].id, 2.0, "Bullet")
        val sped = project.clips[0]
        assertEquals(2.0, sped.playbackRate, 0.001)
        assertEquals(beforeSpan, EditOps.sourceSpan(sped), 0.001)
        assertEquals(beforeSpan / 2.0, sped.duration, 0.001)
        val labeled = EditOps.setSpeedPreset(
            EditProject(listOf(clip.copy(id = "rate", duration = 10.0, sourceOffset = 0.0, playbackRate = 1.0)), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0)),
            "2.0x",
        )
        assertEquals(2.0, labeled.clips.single().playbackRate, 0.001)
        assertEquals(5.0, labeled.clips.single().duration, 0.001)

        project = EditOps.addText(project, "halo", 0.5, 1.5, "TikTok Yellow Bold")
        val text = project.texts.single()
        assertEquals("halo", text.text)
        assertEquals(0.5, text.startSec, 0.001)
        assertEquals(1.5, text.durationSec, 0.001)

        project = EditOps.setEffect(project, "Jedag-Jedug Bass Zoom")
        assertTrue(project.effects.contains("Jedag-Jedug Bass Zoom"))

        project = EditOps.setAspect(project, "9:16")
        assertEquals(1080, project.video.width.toInt())
        assertEquals(1920, project.video.height.toInt())
        assertEquals(9.0 / 16.0, project.video.width.toDouble() / project.video.height.toDouble(), 0.001)
    }

    @Test
    fun autoCutCoversALongClipWithShorterSlices() {
        val clip = ClipView("long", "take.mp4", 0u, 0.0, 5.0, "take.mp4", 2.0, "Normal", 1.0)
        val cut = EditOps.autoCut(EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1920u, 1080u, 30.0)))
        assertTrue(cut.clips.size > 1)
        assertTrue(cut.clips.all { it.duration <= 1.2 + 0.001 })
        val start = cut.clips.first().sourceOffset
        val end = cut.clips.last().let { it.sourceOffset + EditOps.sourceSpan(it) }
        assertEquals(2.0, start, 0.001)
        assertEquals(7.0, end, 0.001)
        var cursor = start
        for (piece in cut.clips) {
            assertEquals(cursor, piece.sourceOffset, 0.001)
            cursor += EditOps.sourceSpan(piece)
        }
    }

    @Test
    fun captionsComeFromAudioInsideTheClip() {
        val wav = File.createTempFile("speech", ".wav")
        wav.writeBytes(wavBytes(sampleRate = 8000, bursts = listOf(200 to 0.4, 800 to 0.4), gapSec = 0.25))
        val cues = EditOps.captionsForFile(wav, clipStart = 1.0, clipDuration = 2.0, clipName = "talk.wav")
        assertTrue(cues.size >= 2)
        assertTrue(cues.all { it.startSec >= 1.0 && it.startSec + it.durationSec <= 3.0 + 0.05 })
        assertTrue(cues.none { it.text == "talk" || it.text.contains("Sherpa") || it.text.startsWith("POV:") })
        assertTrue(cues.map { it.text }.distinct().size >= 2)
        wav.delete()
    }

    @Test
    fun templateSlotsKeepSourceAndTiming() {
        val slots = listOf(2.0, 1.5, 3.0)
        val media = listOf(
            SlotMedia("/a.mp4", "a.mp4", 4.0),
            SlotMedia("/b.mp4", "b.mp4", 2.0),
            SlotMedia("/c.mp4", "c.mp4", 3.0),
        )
        val project = EditOps.applyTemplate(slots, media, "9:16")
        assertEquals(3, project.clips.size)
        project.clips.forEachIndexed { i, clip ->
            assertEquals(media[i].path, clip.sourcePath)
            assertEquals(0.0, clip.sourceOffset, 0.001)
            assertEquals(slots[i], clip.duration, 0.001)
        }
        assertEquals(1080, project.video.width.toInt())
        assertEquals(1920, project.video.height.toInt())
    }

    @Test
    fun twoXControlReadsBackPlaybackRateOnTheEngineTheUiCalls() {
        val dir = File.createTempFile("concat-proj", "").apply { delete(); mkdirs() }
        val source = File(dir, "clip.mp4")
        source.writeBytes(byteArrayOf(0, 0, 0, 24))
        val engine = Engine(dir.absolutePath)
        engine.placeClip(source.absolutePath, 10.0)
        engine.setSpeedPreset("2.0x")
        val clip = engine.clips().single()
        assertEquals(2.0, clip.playbackRate, 0.001)
        assertEquals(5.0, clip.duration, 0.001)
        assertEquals(EditOps.ExportKind.TRANSCODE, EditOps.exportKind(
            EditProject(engine.clips(), engine.texts(), engine.activeEffectsList(), engine.video()),
        ))
        source.delete()
    }

    @Test
    fun exportWritesPlayableContainerAtMost1080WithoutWatermark() {
        val dir = File.createTempFile("concat-export", "").apply { delete(); mkdirs() }
        val source = File(dir, "clip.mp4")
        writeMarkedClip(source, frames = 80, fps = 8, width = 64, height = 48)
        val engine = Engine(dir.absolutePath)
        engine.placeClip(source.absolutePath, 10.0)
        engine.setSpeedPreset("2.0x")
        val clip = engine.clips().single()
        assertEquals(2.0, clip.playbackRate, 0.001)
        assertEquals(5.0, clip.duration, 0.001)
        val out = engine.exportTimelineFile(File(dir, "out.mp4"), "1080P")
        val bytes = out.readBytes()
        assertTrue(bytes.size > 32)
        assertEquals("ftyp", String(bytes, 4, 4, Charsets.ISO_8859_1))
        val stsd = bytes.indexOfSlice("stsd".toByteArray(Charsets.ISO_8859_1))
        assertTrue(stsd > 4)
        assertEquals(1, ByteBuffer.wrap(bytes, stsd + 8, 4).int)
        val avc = bytes.indexOfSlice("avc1".toByteArray(Charsets.ISO_8859_1), stsd)
        assertTrue(avc > stsd)
        val sampleHeight = ByteBuffer.wrap(bytes, avc + 30, 2).short.toInt() and 0xFFFF
        assertTrue(sampleHeight in 2..1080)
        val mdat = bytes.indexOfSlice("mdat".toByteArray(Charsets.ISO_8859_1))
        assertTrue(mdat > 4)
        assertTrue(boxSize(bytes, mdat) > 16)
        val channel = NIOUtils.readableChannel(out)
        val grab = FrameGrab.createFrameGrab(channel)
        val meta = grab.videoTrack.meta
        assertEquals(5.0, meta.totalDuration, 0.15)
        grab.seekToSecondPrecise(2.5)
        val mid = centerRed(grab.nativeFrame)
        val fromTwoX = markerRed(40)
        val fromOneX = markerRed(20)
        assertTrue(kotlin.math.abs(mid - fromTwoX) <= 24)
        assertTrue(kotlin.math.abs(mid - fromOneX) >= 36)
        channel.close()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("watermark"))

        val junk = File(dir, "junk.mp4")
        junk.writeBytes(byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112))
        val broken = Engine(dir.absolutePath)
        broken.placeClip(junk.absolutePath, 10.0)
        assertThrows(IllegalArgumentException::class.java) {
            broken.exportTimelineFile(File(dir, "bad.mp4"), "1080P")
        }
        out.delete()
        source.delete()
    }

    @Test
    fun exportTrimStartsAtTheSourceInPoint() {
        val dir = File.createTempFile("concat-trim", "").apply { delete(); mkdirs() }
        val source = File(dir, "clip.mp4")
        writeMarkedClip(source, frames = 32, fps = 8, width = 64, height = 48)
        val engine = Engine(dir.absolutePath)
        engine.placeClip(source.absolutePath, 4.0)
        val id = engine.clips().single().id
        engine.trimClip(id, 1.0, 3.0)
        val clip = engine.clips().single()
        assertEquals(1.0, clip.sourceOffset, 0.001)
        assertEquals(2.0, clip.duration, 0.001)
        val out = engine.exportTimelineFile(File(dir, "out.mp4"), "1080P")
        val channel = NIOUtils.readableChannel(out)
        val grab = FrameGrab.createFrameGrab(channel)
        assertEquals(2.0, grab.videoTrack.meta.totalDuration, 0.15)
        grab.seekToSecondPrecise(0.5)
        val red = centerRed(grab.nativeFrame)
        assertTrue("red=$red want=${markerRed(12)}", kotlin.math.abs(red - markerRed(12)) <= 24)
        assertTrue(kotlin.math.abs(red - markerRed(0)) >= 60)
        channel.close()
        out.delete()
        source.delete()
    }

    @Test
    fun editToolsReadBackOnTheClip() {
        val dir = File.createTempFile("concat-tools", "").apply { delete(); mkdirs() }
        val source = File(dir, "clip.mp4")
        source.writeBytes(byteArrayOf(0, 0, 0, 24))
        val engine = Engine(dir.absolutePath)
        engine.placeClip(source.absolutePath, 4.0)
        engine.editTool("Balik")
        engine.editTool("Bekukan")
        engine.editTool("Volume")
        assertEquals(0.75, engine.clips().single().volume, 0.001)
        engine.editTool("Opasitas")
        engine.editTool("Cermin")
        engine.editTool("Topeng")
        engine.editTool("Fade")
        engine.editTool("Filter")
        assertThrows(IllegalArgumentException::class.java) { engine.editTool("Ekstrak") }
        val clip = engine.clips().single()
        assertTrue(clip.reversed)
        assertTrue(clip.frozen)
        assertEquals(0.75, clip.volume, 0.001)
        assertEquals(0.6, clip.opacity, 0.001)
        assertEquals("Horizontal", clip.mirror)
        assertEquals("Lingkaran", clip.mask)
        assertEquals(0.5, clip.fadeIn, 0.001)
        assertEquals("Hangat", clip.filterName)
        assertFalse(clip.extracted)
        source.delete()
    }

    @Test
    fun freeEditorMechanicsReadBackFromTheShippedOps() {
        val clip = ClipView("c", "talk.mp4", 0u, 0.0, 4.0, "talk.mp4", 0.0, "Normal", 1.0)
        var project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))
        project = EditOps.split(project, "c", 1.5)
        val parts = project.clips
        assertEquals(2, parts.size)
        assertEquals(4.0, parts.sumOf { it.duration }, 0.001)
        assertEquals(parts[0].sourceOffset + parts[0].duration * parts[0].playbackRate, parts[1].sourceOffset, 0.001)
        project = EditOps.moveClip(project, parts[1].id, 1.0, 2u)
        val winner = EditOps.topClip(project.clips, 1.2)
        assertEquals(2u, winner!!.lane)
        project = EditOps.deleteClip(project, parts[0].id)
        assertEquals(1, project.clips.size)
        project = EditOps.duplicateClip(project, project.clips.single().id)
        assertEquals(2, project.clips.size)

        var keyed = EditProject(listOf(clip.copy(id = "k")), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))
        for (channel in listOf("x", "y", "scale", "rotation", "opacity")) {
            keyed = EditOps.putKeyframe(keyed, "k", channel, 0.0, 0.0)
            keyed = EditOps.putKeyframe(keyed, "k", channel, 2.0, 10.0)
            val mid = EditOps.motionAt(keyed.clips.single(), channel, 1.0)
            assertTrue(mid > 0.0 && mid < 10.0)
        }
        val constant = EditOps.sampleSourceTime(clip.copy(playbackRate = 1.0), 1.0)
        val curved = EditOps.sampleSourceTime(
            clip.copy(speedCurve = listOf(0.0 to 1.0, 2.0 to 3.0)),
            1.0,
        )
        assertEquals(1.0, constant, 0.001)
        assertTrue(kotlin.math.abs(curved - constant) > 0.2)
        val frozen = EditOps.sampleSourceTime(clip.copy(frozen = true, sourceOffset = 2.0), 1.0)
        assertEquals(2.0, frozen, 0.001)
        val reversed = EditOps.sampleSourceTime(clip.copy(reversed = true, playbackRate = 1.0, duration = 4.0), 1.0)
        assertEquals(3.0, reversed, 0.001)

        val text = TextOverlayItem("t", "Halo", "Bold", 0.0, 4.0, inSec = 1.0, outSec = 1.0)
        assertEquals(0.0, EditOps.textOpacity(text, 0.0), 0.001)
        assertEquals(1.0, EditOps.textOpacity(text, 1.5), 0.001)
        assertTrue(EditOps.textOpacity(text, 3.5) < 1.0)
        val cut = EditOps.addTransition(project, 5.0, 2.0).transitions.single()
        val inside = EditOps.transitionMix(cut, 5.0)
        assertTrue(inside > 0.0 && inside < 1.0)
        assertEquals(0.0, EditOps.transitionMix(cut, 3.0), 0.001)
        assertEquals(1.0, EditOps.transitionMix(cut, 7.0), 0.001)

        var audioProject = EditOps.extractAudio(
            EditProject(listOf(clip.copy(id = "a")), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0)),
            "a",
        )
        val audioId = audioProject.audios.single().id
        audioProject = EditOps.trimAudio(audioProject, audioId, 0.5, 3.0)
        audioProject = EditOps.setAudioVolume(audioProject, audioId, 0.8)
        audioProject = EditOps.setAudioFade(audioProject, audioId, 1.0, 0.0)
        val item = audioProject.audios.single()
        assertEquals(0.0, EditOps.audioGain(item, item.start), 0.001)
        assertEquals(0.8, EditOps.audioGain(item, item.start + 1.0), 0.001)
        val faded = clip.copy(opacity = 0.5, fadeIn = 1.0, fadeOut = 0.0, duration = 4.0)
        assertEquals(0.0, EditOps.pictureWeight(faded, 0.0), 0.001)
        assertEquals(0.5, EditOps.pictureWeight(faded, 1.0), 0.001)
        val circle = clip.copy(mask = "Lingkaran")
        val left = clip.copy(mask = "Kiri")
        val green = clip.copy(chroma = "Hijau", mask = "")
        val blue = clip.copy(chroma = "Biru", mask = "")
        val circleKept = (0 until 8).flatMap { y -> (0 until 8).map { x -> EditOps.keepPixel(circle, x, y, 8, 8, 0, 0, 0) } }
        val leftKept = (0 until 8).flatMap { y -> (0 until 8).map { x -> EditOps.keepPixel(left, x, y, 8, 8, 0, 0, 0) } }
        assertTrue(circleKept != leftKept)
        assertTrue(EditOps.keepPixel(green, 0, 0, 8, 8, 0, 255, 0) != EditOps.keepPixel(blue, 0, 0, 8, 8, 0, 255, 0))
    }

    @Test
    fun crossfadeFollowsItsClipsInsteadOfAnOldTimelinePosition() {
        val outgoing = ClipView("out", "Left", 0u, 0.0, 2.0)
        val incoming = ClipView("in", "Right", 0u, 2.0, 2.0)
        val initial = EditProject(
            clips = listOf(outgoing, incoming), texts = emptyList(), effects = emptyList(),
            video = VideoInfo(320u, 240u, 30.0),
        )
        val edited = EditOps.setCrossfade(initial, outgoing.id, incoming.id, 0.5)
        val inserted = ClipView("intro", "Intro", 0u, 0.0, 1.0)
        val shifted = edited.copy(clips = listOf(inserted, outgoing.copy(start = 1.0), incoming.copy(start = 3.0)))
        val (different, original) = EditOps.transitionBoundaries(shifted.clips)
        assertEquals(null, EditOps.transitionAt(shifted, different))
        assertEquals(3.0, EditOps.transitionAt(shifted, original)?.atSec ?: -1.0, 0.001)
        assertTrue(EditOps.setCrossfade(shifted, outgoing.id, incoming.id, null).transitions.isEmpty())
    }

    @Test
    fun exportUsesPersistedAudioTransitionAndTextOpacity() {
        val dir = File.createTempFile("concat-mix", "").apply { delete(); mkdirs() }
        val left = File(dir, "left.mp4")
        val right = File(dir, "right.mp4")
        PromptVideo.solid(left, 2.0, 0)
        PromptVideo.solid(right, 2.0, 3)
        val engine = Engine(dir.absolutePath)
        engine.placeClip(left.absolutePath, 2.0)
        engine.placeClip(right.absolutePath, 2.0)
        engine.editTool("Ekstrak")
        val audioId = engine.exportProject().audios.single().id
        engine.tuneAudio(audioId, 1.0, 1.0, 0.0)
        val (outgoing, incoming) = engine.clips()
        engine.setCrossfade(outgoing.id, incoming.id, 1.0)
        engine.setCrossfade(outgoing.id, incoming.id, 2.0)
        assertEquals(2.0, engine.crossfadeDuration(outgoing.id, incoming.id) ?: -1.0, 0.001)
        assertTrue(engine.undo())
        assertEquals(1.0, engine.crossfadeDuration(outgoing.id, incoming.id) ?: -1.0, 0.001)
        assertTrue(engine.redo())
        engine.addTimedText("A", 0.0, 2.0, 0.0, 1.0)
        val passed = engine.exportProject()
        assertEquals(1, passed.audios.size)
        assertEquals(1, passed.transitions.size)
        val cut = passed.transitions.single()
        assertEquals(outgoing.id, cut.outgoingId)
        assertEquals(incoming.id, cut.incomingId)
        assertEquals(0.0, EditOps.transitionMix(cut, 1.0), 0.001)
        val halfMix = EditOps.transitionMix(cut, 2.0)
        assertTrue(halfMix > 0.4 && halfMix < 0.6)
        assertEquals(1.0, EditOps.transitionMix(cut, 3.0), 0.001)
        assertEquals(0.0, EditOps.audioGain(passed.audios.single(), 0.0), 0.001)
        assertEquals(1.0, EditOps.pictureWeight(passed.clips.first(), 0.0), 0.001)
        val out = TimelineExporter.exportToFile(passed.copy(texts = emptyList()), File(dir, "out.mp4"), 1080)
        val channel = NIOUtils.readableChannel(out)
        val grab = FrameGrab.createFrameGrab(channel)
        fun redAt(sec: Double): Int {
            grab.seekToSecondPrecise(sec)
            return centerRed(grab.nativeFrame)
        }
        val atMix0 = redAt(1.0)
        val atMixHalf = redAt(2.0)
        val atMix1 = redAt(3.0)
        val low = minOf(atMix0, atMix1)
        val high = maxOf(atMix0, atMix1)
        assertTrue("atMix0=$atMix0 atMixHalf=$atMixHalf atMix1=$atMix1 low=$low high=$high", high - low > 40)
        assertTrue("atMix0=$atMix0 atMixHalf=$atMixHalf atMix1=$atMix1 low=$low high=$high", atMixHalf > low + 10 && atMixHalf < high - 10)
        grab.seekToSecondPrecise(0.05)
        val withSilentAudio = centerRed(grab.nativeFrame)
        assertTrue(withSilentAudio > 20)
        assertEquals(0.5, EditOps.textOpacity(passed.texts.single(), 1.5), 0.02)
        channel.close()
        out.delete()
        left.delete()
        right.delete()
    }

    @Test
    fun promptTemplateBrandAndFourKAreReal() {
        val dir = File.createTempFile("concat-studio", "").apply { delete(); mkdirs() }
        val engine = Engine(dir.absolutePath)
        engine.makeVideoFromPrompt("Halo. Dunia.")
        assertEquals(4.0, engine.duration(), 0.2)
        val rendered = File(engine.clips().single().sourcePath)
        val channel = NIOUtils.readableChannel(rendered)
        val grab = FrameGrab.createFrameGrab(channel)
        assertEquals(4.0, grab.videoTrack.meta.totalDuration, 0.2)
        assertTrue(grab.videoTrack.meta.totalFrames >= 16)
        channel.close()

        val fourK = TimelineExporter.outputSize(3840, 2160, TimelineExporter.limitFor("4K"))
        assertEquals(3840, fourK.first)
        assertEquals(2160, fourK.second)
        val hd = TimelineExporter.outputSize(3840, 2160, TimelineExporter.limitFor("1080P"))
        assertTrue(hd.second <= 1080)
        engine.setBrand("CipCit", 0xE85D04)
        // The desktop project folder (concat.json + media/) needs real Android media APIs, so it is
        // verified on the device and against the desktop's own reader, not in this JVM test.
        assertEquals("CipCit", engine.brand().name)
        val sfx = engine.writeSfx("Klik")
        assertTrue(sfx.length() > 44)
        assertEquals(listOf("LUT Hangat"), engine.applyLut("Hangat").filter { it.startsWith("LUT") })
    }

    private fun markerRed(frame: Int): Int = when {
        frame in 11..13 -> 224
        frame in 38..42 -> 128
        frame in 18..22 -> 0
        frame < 8 -> 32
        else -> 64
    }

    private fun writeMarkedClip(dest: File, frames: Int, fps: Int, width: Int, height: Int) {
        val encoder = SequenceEncoder.createSequenceEncoder(dest, fps)
        repeat(frames) { n ->
            val rgb = Picture.create(width, height, ColorSpace.RGB)
            val data = rgb.getPlaneData(0)
            val red = markerRed(n).toByte()
            var i = 0
            while (i < data.size) {
                data[i++] = red
                data[i++] = 128.toByte()
                data[i++] = 128.toByte()
            }
            encoder.encodeNativeFrame(rgb)
        }
        encoder.finish()
    }

    private fun centerRed(yuv: Picture): Int {
        val rgb = Picture.create(yuv.width, yuv.height, ColorSpace.RGB)
        ColorUtil.getTransform(yuv.color, ColorSpace.RGB).transform(yuv, rgb)
        val data = rgb.getPlaneData(0)
        val cx = (rgb.height / 2) * rgb.width * 3 + (rgb.width / 2) * 3
        return data[cx].toInt() and 0xFF
    }

    private fun boxStart(bytes: ByteArray, type: String): Int {
        val at = bytes.indexOfSlice(type.toByteArray())
        assertTrue(at > 4)
        return at
    }

    private fun boxInt(bytes: ByteArray, type: String, payloadOffset: Int): Int {
        val payload = boxStart(bytes, type) + 4
        return ByteBuffer.wrap(bytes, payload + payloadOffset, 4).int
    }

    private fun tkhdHeight(bytes: ByteArray): Int {
        val marker = "tkhd".toByteArray()
        val at = bytes.indexOfSlice(marker)
        assertTrue(at > 0)
        val heightOffset = at + 4 + 80
        val raw = ByteBuffer.wrap(bytes, heightOffset, 4).order(ByteOrder.BIG_ENDIAN).int
        return raw ushr 16
    }

    private fun boxSize(bytes: ByteArray, typeAt: Int): Long {
        val small = ByteBuffer.wrap(bytes, typeAt - 4, 4).int.toLong() and 0xFFFFFFFFL
        if (small == 1L) return ByteBuffer.wrap(bytes, typeAt + 4, 8).long
        return small
    }

    private fun ByteArray.indexOfSlice(needle: ByteArray, start: Int = 0): Int {
        outer@ for (i in start..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun wavBytes(sampleRate: Int, bursts: List<Pair<Int, Double>>, gapSec: Double): ByteArray {
        val gap = (gapSec * sampleRate).toInt()
        val samples = ArrayList<Short>()
        repeat(gap) { samples.add(0) }
        bursts.forEachIndexed { index, (hz, sec) ->
            val n = (sec * sampleRate).toInt()
            val period = (sampleRate / hz).coerceAtLeast(2)
            for (i in 0 until n) {
                val high = (i % period) < period / 2
                samples.add(if (high) 12000 else -12000)
            }
            if (index != bursts.lastIndex) repeat(gap) { samples.add(0) }
        }
        val dataBytes = samples.size * 2
        val out = ByteArray(44 + dataBytes)
        fun le(at: Int, value: Int) {
            out[at] = value.toByte()
            out[at + 1] = (value ushr 8).toByte()
            out[at + 2] = (value ushr 16).toByte()
            out[at + 3] = (value ushr 24).toByte()
        }
        "RIFF".toByteArray().copyInto(out, 0)
        le(4, 36 + dataBytes)
        "WAVE".toByteArray().copyInto(out, 8)
        "fmt ".toByteArray().copyInto(out, 12)
        le(16, 16)
        out[20] = 1
        out[22] = 1
        le(24, sampleRate)
        le(28, sampleRate * 2)
        out[32] = 2
        out[34] = 16
        "data".toByteArray().copyInto(out, 36)
        le(40, dataBytes)
        var p = 44
        for (s in samples) {
            out[p++] = s.toByte()
            out[p++] = (s.toInt() ushr 8).toByte()
        }
        return out
    }

    @Test
    fun templateShortClipRatioAndPairingAndWatermarkFreeExportWork() {
        val tmp = File.createTempFile("tpl_short_", ".mp4")
        tmp.deleteOnExit()
        writeMarkedClip(tmp, frames = 15, fps = 15, width = 64, height = 48) // 1.0s clip

        // Shorter clip (1.0s) for a 3.5s slot and non-standard ratio must succeed without throwing
        val project = EditOps.applyTemplate(
            slotDurations = listOf(3.5, 2.0),
            media = listOf(
                SlotMedia(tmp.absolutePath, "short_a.mp4", 1.0),
                SlotMedia(tmp.absolutePath, "short_b.mp4", 1.0),
            ),
            ratio = " 2:3 ",
        )
        assertEquals(2, project.clips.size)
        assertEquals(1.0, project.clips[0].duration, 0.05)
        assertEquals(1.0, project.clips[1].duration, 0.05)
        assertFalse(project.watermark)

        assertEquals("3:4", EditOps.normalizeAspectRatio("3:4"))
        assertEquals("9:16", EditOps.normalizeAspectRatio("", width = 720, height = 1280))
        assertEquals("16:9", EditOps.normalizeAspectRatio("unknown", width = 1920, height = 1080))

        val dest = File.createTempFile("concat_nowm_", ".mp4")
        dest.deleteOnExit()
        TimelineExporter.exportToFile(project, dest, 480)
        assertTrue(dest.exists() && dest.length() > 1000L)
        assertFalse(String(dest.readBytes(), Charsets.ISO_8859_1).contains("watermark"))
    }

    @Test
    fun exporterRoutesSupportedAndSpatialEffectsAppropriately() {
        val clipFile = File.createTempFile("hw_clip_", ".mp4")
        clipFile.deleteOnExit()
        writeMarkedClip(clipFile, frames = 15, fps = 15, width = 64, height = 48)

        val audioFile = File.createTempFile("hw_bgm_", ".wav")
        audioFile.deleteOnExit()
        ConcatCatalog.writeSfx("Whoosh", audioFile)

        val base = EditProject(
            clips = listOf(
                ClipView(
                    id = "c1",
                    name = clipFile.name,
                    lane = 0u,
                    start = 0.0,
                    duration = 1.0,
                    sourcePath = clipFile.absolutePath,
                    sourceOffset = 0.0,
                    playbackRate = 1.0,
                ),
            ),
            texts = emptyList(),
            effects = emptyList(),
            video = VideoInfo(64u, 48u, 15.0),
            audios = emptyList(),
            transitions = emptyList(),
        )

        val mirrored = EditOps.applyTool(base, "c1", "Cermin")
        val filtered = EditOps.applyTool(mirrored, "c1", "Filter")
        val withAudio = EditOps.addAudioTrack(filtered, audioFile.absolutePath, 1.5, startSec = 0.0)

        assertEquals(1, withAudio.audios.size)
        assertEquals(audioFile.absolutePath, withAudio.audios.first().sourcePath)
        assertTrue(HardwareExporter.supports(withAudio))
        assertTrue(HardwareExporter.supports(EditOps.setEffect(withAudio, "Hangat")))
        for (effect in listOf("Bilateral Skin Smooth", "SkinSmooth:50", "Halo Blur", "Bloom Pulse", "Neon Glow", "Retro DV")) {
            assertTrue("$effect should use the hardware GL shader compositor", HardwareExporter.supports(EditOps.setEffect(withAudio, effect)))
        }

        val withTransition = EditOps.addTransition(withAudio, atSec = 0.5, duration = 0.25)
        // Transitions now render on the hardware path.
        assertTrue(HardwareExporter.supports(withTransition))
    }

    @Test
    fun undoRedoTrimExtendMuteAndTextAudioEditsWorkEndToEnd() {
        val dir = File.createTempFile("concat-qc-", "").apply { delete(); mkdirs(); deleteOnExit() }
        val clipFile = File(dir, "clip.mp4")
        PromptVideo.solid(clipFile, 4.0, 1)
        val audioFile = File(dir, "bgm.wav")
        ConcatCatalog.writeSfx("Pop", audioFile)

        val engine = Engine(dir.absolutePath)
        engine.placeClip(clipFile.absolutePath, 4.0)
        val clipId = engine.clips().single().id

        // Trim inward then extend back within sourceDuration
        engine.trimClip(clipId, 1.0, 3.0)
        assertEquals(2.0, engine.clips().single().duration, 0.001)
        engine.trimClip(clipId, 0.5, 3.5)
        assertEquals(0.5, engine.clips().single().sourceOffset, 0.001)
        assertEquals(3.0, engine.clips().single().duration, 0.001)

        // Undo / Redo
        assertTrue(engine.canUndo())
        assertTrue(engine.undo())
        assertEquals(2.0, engine.clips().single().duration, 0.001)
        assertTrue(engine.canRedo())
        assertTrue(engine.redo())
        assertEquals(3.0, engine.clips().single().duration, 0.001)

        // Adjust / Transform / Mute toggle
        engine.setClipFilter(clipId, "Dingin")
        engine.setClipAdjust(clipId, 0.2f, 0.15f, -30f, recordUndo = true)
        engine.setClipTransform(clipId, "Vertical", 90)
        val edited = engine.clips().single()
        assertEquals("Dingin", edited.filterName)
        assertEquals(0.2f, edited.brightness, 0.001f)
        assertEquals(0.15f, edited.contrast, 0.001f)
        assertEquals(-30f, edited.saturation, 0.1f)
        assertEquals("Vertical", edited.mirror)
        assertEquals(90, edited.rotationDeg)
        assertTrue(HardwareExporter.supports(engine.exportProject()))

        assertTrue(engine.toggleMuteAllVideo())
        assertTrue(engine.allVideoMuted())
        assertFalse(engine.toggleMuteAllVideo())
        assertFalse(engine.allVideoMuted())

        // Text edit + delete & Audio delete
        engine.addTextOverlay("Halo Dunia", "Bold", 0xFFFFFF00.toInt())
        val txtId = engine.texts().single().id
        engine.updateTextOverlay(txtId, "HELLO WORLD NOW", "Bold", 0xFF00C2CB.toInt(), 2.5)
        assertEquals("HELLO WORLD NOW", engine.texts().single().text)
        assertEquals(2.5, engine.texts().single().durationSec, 0.001)
        engine.addAudioFile(audioFile.absolutePath, 0.0)
        val audId = engine.audios().single().id
        engine.deleteAudio(audId)
        assertTrue(engine.audios().isEmpty())

        engine.deleteTextOverlay(txtId)
        assertTrue(engine.texts().isEmpty())
    }

    @Test
    fun freezeTogglePreservesSourceOffsetAndDuration() {
        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 3.0,
            sourcePath = "clip.mp4",
            sourceOffset = 1.5,
            playbackRate = 1.0,
            sourceDuration = 6.0,
        )
        val base = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

        val frozenProj = EditOps.toggleFreezeAt(base, "c1", 1.2)
        val frozenClip = frozenProj.clips.single()
        assertTrue(frozenClip.frozen)
        assertEquals(2.7, frozenClip.frozenSourceSec, 0.001)
        assertEquals(1.5, frozenClip.sourceOffset, 0.001)
        assertEquals(3.0, frozenClip.duration, 0.001)
        assertEquals(2.7, EditOps.sampleSourceTime(frozenClip, 0.0), 0.001)
        assertEquals(2.7, EditOps.sampleSourceTime(frozenClip, 1.0), 0.001)
        assertEquals(2.7, EditOps.sampleSourceTime(frozenClip, 2.5), 0.001)

        val unfrozenProj = EditOps.toggleFreezeAt(frozenProj, "c1", 2.0)
        val unfrozenClip = unfrozenProj.clips.single()
        assertFalse(unfrozenClip.frozen)
        assertTrue(unfrozenClip.frozenSourceSec < 0.0)
        assertEquals(1.5, unfrozenClip.sourceOffset, 0.001)
        assertEquals(3.0, unfrozenClip.duration, 0.001)
        assertEquals(1.5, EditOps.sampleSourceTime(unfrozenClip, 0.0), 0.001)
        assertEquals(2.5, EditOps.sampleSourceTime(unfrozenClip, 1.0), 0.001)
    }

    @Test
    fun speedPresetPopulatesCurveAndNormalSpeedClearsIt() {
        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 4.0,
            sourcePath = "clip.mp4",
            sourceOffset = 0.0,
            playbackRate = 1.0,
            sourceDuration = 4.0,
        )
        val base = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

        val curveProj = EditOps.setSpeedPreset(base, "Montage")
        val curved = curveProj.clips.single()
        assertEquals("Montage", curveProj.speedPreset)
        assertEquals(3, curved.speedCurve.size)
        assertFalse(HardwareExporter.supports(curveProj))

        val resetProj = EditOps.setPlaybackRate(curveProj, "c1", 1.5, "1.50x")
        val resetClip = resetProj.clips.single()
        assertTrue(resetClip.speedCurve.isEmpty())
        assertEquals(1.5, resetClip.playbackRate, 0.001)
    }

    @Test
    fun hardwareExporterSupportsMutedClipAndAudioFade() {
        val dir = File.createTempFile("concat-hw-", "").apply { delete(); mkdirs(); deleteOnExit() }
        val clipFile = File(dir, "clip.mp4")
        PromptVideo.solid(clipFile, 3.0, 1)
        val audioFile = File(dir, "sfx.wav")
        ConcatCatalog.writeSfx("Whoosh", audioFile)

        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 3.0,
            sourcePath = clipFile.absolutePath,
            sourceOffset = 0.0,
            playbackRate = 1.0,
            volume = 0.0,
        )
        val project = EditProject(
            clips = listOf(clip),
            texts = emptyList(),
            effects = emptyList(),
            video = VideoInfo(64u, 48u, 15.0),
            audios = listOf(
                AudioItem(
                    id = "a1",
                    sourcePath = audioFile.absolutePath,
                    start = 0.0,
                    duration = 2.0,
                    sourceOffset = 0.0,
                    volume = 1.0,
                    fadeIn = 0.2,
                    fadeOut = 0.2,
                )
            ),
        )
        assertTrue(HardwareExporter.supports(project))
    }

    @Test
    fun speedCurvePresetIntegralMatchesNewDuration() {
        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 4.0,
            sourcePath = "clip.mp4",
            sourceOffset = 0.0,
            playbackRate = 1.0,
            sourceDuration = 4.0,
        )
        val base = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

        for (preset in listOf("Montage", "Bullet", "Hero", "Jump Cut")) {
            val updated = EditOps.setSpeedPreset(base, preset)
            val c = updated.clips.single()
            assertEquals(4.0, EditOps.integrateCurve(c.speedCurve, c.duration), 0.05)
            assertEquals(4.0, EditOps.sampleSourceTime(c, c.duration), 0.05)
        }
    }

    @Test
    fun textOpacityWithNonZeroStartUsesTimelineTime() {
        val item = TextOverlayItem(
            id = "t1",
            text = "Halo",
            stylePreset = "Bold",
            startSec = 2.0,
            durationSec = 3.0,
            inSec = 0.5,
            outSec = 0.5,
        )
        assertEquals(0.0, EditOps.textOpacity(item, 1.5), 0.001)
        assertEquals(1.0, EditOps.textOpacity(item, 3.0), 0.001)
        assertEquals(0.5, EditOps.textOpacity(item, 4.75), 0.02)
    }

    @Test
    fun autoCutClearsCurveSplitPreservesItAndTrimShortClip() {
        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 4.0,
            sourcePath = "clip.mp4",
            sourceOffset = 0.0,
            playbackRate = 1.0,
            sourceDuration = 4.0,
        )
        val curved = EditOps.setSpeedPreset(
            EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0)),
            "Montage",
        )
        val autoCutProj = EditOps.autoCut(curved)
        assertEquals("Normal", autoCutProj.speedPreset)
        assertTrue(autoCutProj.clips.all { it.speedCurve.isEmpty() && it.playbackRate == 1.0 })

        val splitProj = EditOps.split(curved, "c1", 1.5)
        assertEquals(2, splitProj.clips.size)
        assertTrue(splitProj.clips.all { it.speedCurve.size >= 2 })
        val original = curved.clips.single()
        val first = splitProj.clips[0]
        val second = splitProj.clips[1]
        assertEquals(EditOps.sampleSourceTime(original, 0.7), EditOps.sampleSourceTime(first, 0.7), 0.003)
        assertEquals(EditOps.sampleSourceTime(original, 1.5), EditOps.sampleSourceTime(second, 0.0), 0.003)
        assertEquals(EditOps.sampleSourceTime(original, 2.5), EditOps.sampleSourceTime(second, 1.0), 0.003)

        val shortProj = EditProject(
            listOf(clip.copy(duration = 0.3, sourceDuration = 0.3)),
            emptyList(),
            emptyList(),
            VideoInfo(1080u, 1920u, 30.0),
        )
        val trimmed = EditOps.trim(shortProj, "c1", 0.0, 0.25)
        assertEquals(0.25, trimmed.clips.single().duration, 0.001)
        assertThrows(IllegalArgumentException::class.java) {
            EditOps.trim(shortProj, "c1", 0.0, 0.5)
        }
    }
}
