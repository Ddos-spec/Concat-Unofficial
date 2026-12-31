package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundSyncTest {
    private val rate = 8_000

    /** Quiet with claps at uneven times, from a seed. */
    private fun claps(seed: Int, seconds: Int): FloatArray {
        val random = java.util.Random(seed.toLong())
        val samples = FloatArray(seconds * rate)
        var at = random.nextInt(3_000)
        while (at + 800 < samples.size) {
            for (i in 0 until 800) samples[at + i] = if (i % 2 == 0) 0.6f else -0.6f
            at += 1_200 + random.nextInt(9_000)
        }
        return samples
    }

    @Test fun aLaterAndQuieterRecordingIsPlacedWhereItWas() {
        val room = claps(7, 30)
        val skip = (2.37 * rate).toInt()
        val second = FloatArray(room.size - skip) { room[skip + it] * 0.3f }
        val lag = SoundSync.lag(room, second, rate, 60.0)
        assertNotNull(lag)
        assertEquals(2.37, lag!!.seconds, 0.011)
        assertTrue(lag.score > 0.8f)
        assertEquals(-2.37, SoundSync.lag(second, room, rate, 60.0)!!.seconds, 0.011)
    }

    @Test fun differentSoundsSilenceAndScrapsAreNotMatched() {
        assertNull(SoundSync.lag(claps(1, 30), claps(99, 30), rate, 20.0))
        val silence = FloatArray(10 * rate)
        assertNull(SoundSync.lag(silence, silence, rate, 5.0))
        val scrap = claps(3, 1)
        assertNull(SoundSync.lag(scrap, scrap, rate, 5.0))
    }

    private val main = ClipView("a", "a", 0u, 0.0, 10.0, "a.mp4")
    private val side = ClipView("b", "b", 1u, 1.0, 6.0, "b.mp4")
    private fun project(vararg clips: ClipView) =
        EditProject(clips.toList(), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0))

    @Test fun theSecondCameraMovesToWhereItWasHeardAndGoesSilent() {
        assertEquals(main, SoundSync.reference(listOf(main, side), side))
        val placed = SoundSync.place(project(main, side), "a", "b", 2.5).clips[1]
        assertEquals(2.5, placed.start, 1e-9)
        assertEquals(6.0, placed.duration, 1e-9)
        assertEquals(0.0, placed.volume, 1e-9)
    }

    @Test fun aHeadBeforeTheTimelineIsCutOff() {
        val placed = SoundSync.place(project(main, side), "a", "b", -1.5).clips[1]
        assertEquals(0.0, placed.start, 1e-9)
        assertEquals(4.5, placed.duration, 1e-9)
        assertEquals(1.5, placed.sourceOffset, 1e-9)
    }

    @Test fun cuttingToAnAngleShowsItAloneFromThePlayheadOn() {
        val start = project(main, side, side.copy(id = "c", lane = 2u))
        assertEquals(listOf(1u, 2u), SoundSync.cameraLanes(start.clips))
        assertEquals(2u, SoundSync.liveCamera(start.clips, 3.0))
        val cut = SoundSync.switchTo(start, 1u, 3.0)
        assertEquals(1u, SoundSync.liveCamera(cut.clips, 4.0))
        assertEquals(2u, SoundSync.liveCamera(cut.clips, 2.0))
        val back = SoundSync.switchTo(cut, 0u, 5.0)
        assertEquals(0u, SoundSync.liveCamera(back.clips, 6.0))
        assertEquals(1u, SoundSync.liveCamera(back.clips, 4.0))
    }

    @Test fun switchingCamerasHidesOrShowsTheSecondFromThePlayheadOn() {
        val once = SoundSync.switchAt(project(main, side), "b", 3.0)
        val parts = once.clips.filter { it.lane == 1u }.sortedBy { it.start }
        assertEquals(2, parts.size)
        assertEquals(listOf(false, true), parts.map { it.off })
        assertEquals(3.0, parts[1].start, 1e-9)

        val twice = SoundSync.switchAt(once, parts[1].id, 5.0)
        val three = twice.clips.filter { it.lane == 1u }.sortedBy { it.start }
        assertEquals(listOf(false, true, false), three.map { it.off })

        // At its very start the whole of it is switched.
        assertTrue(SoundSync.switchAt(project(main, side), "b", 1.0).clips[1].off)
    }
}
