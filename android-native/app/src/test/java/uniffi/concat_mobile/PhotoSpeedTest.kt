package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoSpeedTest {
    private fun project(vararg clips: ClipView) =
        EditProject(clips.toList(), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0))

    private val still = ClipView("p", "p", 0u, 0.0, 3.0, "p.gif")
    private val video = ClipView("v", "v", 0u, 3.0, 4.0, "v.mp4")

    @Test
    fun aStillTakesNoSpeedAndNoCurve() {
        val before = project(still, video)
        assertEquals(3.0, EditOps.setPlaybackRate(before, "p", 2.0, "2x").clips[0].duration, 1e-9)
        val curved = EditOps.setClipSpeedPreset(before, "p", "Montage").clips[0]
        assertTrue(curved.speedCurve.isEmpty())
        assertEquals(3.0, curved.duration, 1e-9)
        val all = EditOps.setSpeedPreset(before, "Montage").clips
        assertTrue(all[0].speedCurve.isEmpty())
        assertTrue(all[1].speedCurve.size >= 2)
    }
}
