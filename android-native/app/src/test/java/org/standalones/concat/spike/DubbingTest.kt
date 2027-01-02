package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DubbingTest {
    private fun cue(start: Double, end: Double, text: String) = LocalWhisper.Cue(start, end, text)

    @Test
    fun piecesOfOneSentenceAreJoinedAndNoisesDropped() {
        val sentences = Dubbing.sentences(
            listOf(
                cue(0.0, 1.0, " Selamat pagi"), cue(1.2, 2.0, "semuanya."), cue(2.1, 3.0, "[Musik]"),
                cue(3.0, 4.0, "Hari ini"), cue(6.0, 7.0, "kita masak."),
            ),
        )
        assertEquals(listOf("Selamat pagi semuanya.", "Hari ini", "kita masak."), sentences.map { it.text })
        assertEquals(2.0, sentences[0].end, 0.0)
    }

    @Test
    fun aLineIsReadFasterOnlyWhenItDoesNotFitAndNeverTooFast() {
        assertEquals(1f, Dubbing.rate(1.0, 2.0), 0f)
        assertEquals(1.5f, Dubbing.rate(3.0, 2.0), 0f)
        assertEquals(1.8f, Dubbing.rate(9.0, 2.0), 0f)
    }

    @Test
    fun aLineWaitsForTheOneBeforeIt() {
        val second = Dubbing.Pcm(10, ShortArray(20) { 5 })
        val track = Dubbing.track(listOf(0.5 to second, 1.0 to second, 6.0 to second))
        // 0.5 s to 2.5 s, then the late one 2.5 s to 4.5 s, then the last on time.
        assertEquals(80, track.sound.samples.size)
        assertEquals(0.toShort(), track.sound.samples[4])
        assertEquals(5.toShort(), track.sound.samples[5])
        assertEquals(5.toShort(), track.sound.samples[44])
        assertEquals(0.toShort(), track.sound.samples[45])
        assertEquals(1, track.late)
    }

    @Test
    fun aTrackSurvivesTheTripThroughAWavFile() {
        val file = File.createTempFile("dub-", ".wav").apply { deleteOnExit() }
        val samples = shortArrayOf(0, 1200, -32768, 32767, -1)
        Dubbing.writeWav(file, Dubbing.Pcm(22_050, samples))
        val back = Dubbing.readWav(file)
        assertEquals(22_050, back.rate)
        assertArrayEquals(samples, back.samples)
    }

    @Test
    fun theVoiceIsLaidUnderTheClipAndTheOriginalTurnedDown() {
        val clip = ClipView(
            id = "c1", name = "a.mp4", lane = 0u, start = 2.0, duration = 5.0, sourcePath = "a.mp4",
            sourceOffset = 0.0, volume = 0.8, motionVolume = listOf(0.0 to 1.0, 1.0 to 0.5),
        )
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))
        val dubbed = EditOps.dubbed(project, "c1", "/x/alih.wav", 4.5, 0.15)
        val voice = dubbed.audios.single()
        assertEquals(2.0, voice.start, 0.0)
        assertEquals(4.5, voice.duration, 0.0)
        assertEquals(1.0, voice.volume, 0.0)
        assertEquals(0.12, dubbed.clips.single().volume, 1e-9)
        assertEquals(listOf(0.0 to 0.15, 1.0 to 0.075), dubbed.clips.single().motionVolume)
    }
}
