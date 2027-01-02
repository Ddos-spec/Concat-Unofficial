package uniffi.concat_mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HardwareExporterTest {
    private fun tempMediaFile(suffix: String, sizeBytes: Int = 64): File {
        return File.createTempFile("concat-hw-test-", suffix).apply {
            writeBytes(ByteArray(sizeBytes) { 1 })
            deleteOnExit()
        }
    }

    private fun plainProject(videoFile: File): EditProject {
        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 2.0,
            sourcePath = videoFile.absolutePath,
            sourceOffset = 0.0,
            playbackRate = 1.0,
        )
        return EditProject(
            clips = listOf(clip),
            texts = emptyList(),
            effects = emptyList(),
            video = VideoInfo(1080u, 1920u, 30.0),
        )
    }

    @Test
    fun supportsHardwarePathForMasksChromaOpacityAndSpeedBounds() {
        val videoFile = tempMediaFile(".mp4")
        val base = plainProject(videoFile)
        val c1 = base.clips.single()

        val matteProject = base.copy(
            clips = listOf(c1.copy(mask = "Lingkaran", chroma = "Hijau", opacity = 0.75, playbackRate = 2.0)),
            effects = listOf("Halo Blur", "Retro DV"),
        )
        assertTrue(HardwareExporter.supports(matteProject))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(mask = "Kiri", chroma = "Biru", playbackRate = 0.25)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(playbackRate = 4.0)))))
    }

    @Test
    fun aSpeedCurveHandsMedia3OneSpeedForEachStretch() {
        val clip = plainProject(tempMediaFile(".mp4")).clips.single().copy(speedCurve = listOf(0.0 to 1.0, 2.0 to 3.0))
        val segments = EditOps.audioSpeedSegments(clip)
        val provider = HardwareExporter.speedProvider(segments)
        assertEquals(segments.first().speed, provider.getSpeed(0L), 0f)
        assertEquals(segments[1].sourceStartUs, provider.getNextSpeedChangeTimeUs(0L))
        assertEquals(segments.last().speed, provider.getSpeed(segments.last().sourceStartUs + 1L), 0f)
        assertEquals(androidx.media3.common.C.TIME_UNSET, provider.getNextSpeedChangeTimeUs(segments.last().sourceStartUs))
    }

    @Test
    fun rejectsUnsupportedTemporalSpatialAndMissingSourceCases() {
        val videoFile = tempMediaFile(".mp4")
        val base = plainProject(videoFile)
        val c1 = base.clips.single()

        assertFalse(HardwareExporter.supports(base.copy(clips = emptyList())))
        // Transitions, motion and fades render on the hardware path.
        assertTrue(HardwareExporter.supports(base.copy(transitions = listOf(TransitionCut("t1", 1.0, 0.5)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(animIn = "zoom_in", posX = 0.2, angle = 15.0)))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(lane = 1u)))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(start = 0.1)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(reversed = true)))))
        // A held frame and a speed curve render on the hardware path; a curve that changes the
        // pitch, or runs past what Media3 takes, does not.
        val curve = listOf(0.0 to 1.0, 2.0 to 2.0)
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(frozen = true)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(speedCurve = curve)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(speedCurve = curve, pitchPreserve = false)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(speedCurve = curve, reversed = true)))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(speedCurve = listOf(0.0 to 20.0, 2.0 to 20.0))))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(mask = "Kotak")))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(animation = ClipAnimationPreset.FADE_IN.key)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(motionOpacity = listOf(0.0 to 1.0, 1.0 to 0.5))))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(fadeIn = 0.2)))))
        assertTrue(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(fadeOut = 0.2)))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(playbackRate = 0.2)))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(playbackRate = 4.5)))))
        assertFalse(HardwareExporter.supports(base.copy(clips = listOf(c1.copy(sourcePath = File(videoFile.parentFile, "missing.mp4").absolutePath)))))
        assertFalse(
            HardwareExporter.supports(
                base.copy(
                    audios = listOf(
                        AudioItem("a1", File(videoFile.parentFile, "missing.wav").absolutePath, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0),
                    ),
                ),
            ),
        )
    }

    @Test
    fun sharedColorEffectsCombineClipMatteAndDistinctEffects() {
        val clip = ClipView(
            id = "c1",
            name = "clip.mp4",
            lane = 0u,
            start = 0.0,
            duration = 2.0,
            brightness = 0.2f,
            contrast = 0.1f,
            saturation = 10f,
            adjust = "Hangat",
            filterName = "Sinematik",
            mask = "Lingkaran",
            chroma = "Hijau",
            opacity = 0.5,
        )
        val clipOnly = HardwareExporter.clipColorEffects(clip)
        // brightness(1) + contrast(1) + saturation(1) + Hangat(1) + one grade shader for the filter = 5
        assertEquals(5, clipOnly.size)

        val shared = HardwareExporter.sharedColorEffects(clip, listOf("Halo Blur", "Halo Blur", "Retro DV"))
        // clipOnly(5) + matte(3) + distinct global effects(2) = 10
        assertEquals(10, shared.size)
    }

    @Test
    fun hasAudioTrackHandlesMissingTinyAndAudioFiles() {
        val missing = File("does-not-exist-${System.nanoTime()}.wav")
        assertFalse(HardwareExporter.hasAudioTrack(missing.absolutePath))

        val tiny = tempMediaFile(".wav", sizeBytes = 10)
        assertFalse(HardwareExporter.hasAudioTrack(tiny.absolutePath))

        val validWav = tempMediaFile(".wav", sizeBytes = 64)
        assertTrue(HardwareExporter.hasAudioTrack(validWav.absolutePath))
    }
}
