package org.standalones.concat.spike

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.DenoiseClipSpec
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.VideoInfo

class DenoiseAudioFileTest {
    @Test
    fun downmixUsesBothStereoChannelsAndClipsLeadingPartialFrame() {
        val input = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        listOf(123, 456, 32767, 32767, -32768, 32766).forEach { input.putShort(it.toShort()) }
        input.flip()
        val output = ShortArray(3)
        assertEquals(2, DenoiseAudioFile.downmix(input, 2, 3, -1, output))
        assertArrayEquals(shortArrayOf(32767, -1, 0), output)
    }

    @Test
    fun resamplingPreservesFixedOutputLengthAndSuppressesNyquistFoldover() {
        val resampled = DenoiseAudioFile.resample(shortArrayOf(1200, -1200, 300, -300), 96000, 2)
        assertArrayEquals(shortArrayOf(0, 0), resampled)
        val upsampled = DenoiseAudioFile.resample(shortArrayOf(0, 1200), 24000, 4)
        assertArrayEquals(shortArrayOf(0, 600, 1200, 1200), upsampled)
    }

    @Test
    fun wavHeaderMatchesActualPcmMonoFrames() {
        val file = File.createTempFile("concat-denoise", ".wav")
        try {
            DenoiseAudioFile.writeWav(file, shortArrayOf(123, -456))
            val bytes = file.readBytes()
            val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals(40, pcm.getInt(4))
            assertEquals(1, pcm.getShort(22).toInt())
            assertEquals(48000, pcm.getInt(24))
            assertEquals(4, pcm.getInt(40))
            assertEquals(123, pcm.getShort(44).toInt())
            assertEquals(-456, pcm.getShort(46).toInt())
        } finally {
            file.delete()
        }
    }

    @Test
    fun replacementKeepsTimelineGainRateAndPitchAndRejectsAStaleClip() {
        val original = ClipView(
            "clip", "File", 0u, 7.0, 5.0,
            sourcePath = "/source.mp4", sourceOffset = 8.0, playbackRate = 1.5,
            volume = 0.6, pitchPreserve = false,
        )
        val spec = DenoiseClipSpec.fromClip(original)
        val project = EditProject(listOf(original), emptyList(), emptyList(), VideoInfo(1920u, 1080u, 30.0))
        val changed = EditOps.installDenoisedAudio(project, spec, "/clean.wav")
        assertEquals(0.6, project.clips.single().volume, 0.0)
        assertTrue(project.audios.isEmpty())
        assertEquals(0.0, changed.clips.single().volume, 0.0)
        assertTrue(changed.clips.single().denoise)
        val audio = changed.audios.single()
        assertEquals(7.0, audio.start, 0.0)
        assertEquals(5.0, audio.duration, 0.0)
        assertEquals(0.0, audio.sourceOffset, 0.0)
        assertEquals(1.5, audio.playbackRate, 0.0)
        assertEquals(0.6, audio.volume, 0.0)
        assertEquals(false, audio.pitchPreserve)
        assertThrows(IllegalArgumentException::class.java) {
            EditOps.installDenoisedAudio(project.copy(clips = listOf(original.copy(sourceOffset = 9.0))), spec, "/clean.wav")
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditOps.installDenoisedAudio(changed, spec, "/another.wav")
        }
    }
}
