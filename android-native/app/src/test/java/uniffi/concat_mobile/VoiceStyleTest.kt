package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceStyleTest {
    private val clip = ClipView("a", "a.mp4", 0u, 0.0, 6.0, "a.mp4")
    private val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

    @Test
    fun aVoiceChangeFollowsTheSoundWhenItIsExtracted() {
        val changed = EditOps.setClipVoice(project, "a", "Tupai")
        assertEquals("Tupai", changed.clips.single().voice)
        assertEquals("Tupai", EditOps.extractAudio(changed, "a").audios.single().voice)
        assertEquals("", EditOps.setClipVoice(changed, "a", "").clips.single().voice)
    }

    @Test
    fun onlyKnownVoicesShiftThePitch() {
        assertEquals(1f, VoiceStyle.pitch(""), 0f)
        assertEquals(1f, VoiceStyle.pitch("Rekaman"), 0f)
        assertTrue(VoiceStyle.pitch("Dalam") < 1f)
        assertTrue(VoiceStyle.pitch("Tinggi") > 1f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun anUnknownVoiceIsRefused() {
        EditOps.setClipVoice(project, "a", "Robot")
    }
}
