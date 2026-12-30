package uniffi.concat_mobile

import androidx.media3.effect.GlEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChromaKeyTest {
    private val clip = ClipView("c", "c.mp4", 0u, 0.0, 2.0, "c.mp4")
    private val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1080u, 1920u, 30.0))

    @Test
    fun aPickedColourRoundTripsAndRejectsNonsense() {
        val key = ChromaKey(0x32B43C, 55)
        assertEquals("#32B43C:55", key.encode())
        assertEquals(key, ChromaKey.parse(key.encode()))
        assertNull(ChromaKey.parse("Hijau"))
        assertNull(ChromaKey.parse("#12:40"))
        assertNull(ChromaKey.parse("#GGGGGG:40"))
    }

    @Test
    fun theKeyRemovesTheColourInLightAndShadeAndKeepsOthers() {
        val keyed = EditOps.setClipChroma(project, "c", ChromaKey(0x32B43C, 40).encode()).clips.first()
        fun keeps(r: Int, g: Int, b: Int) = EditOps.keepPixel(keyed, 0, 0, 8, 8, r, g, b)
        assertFalse(keeps(50, 180, 60))
        assertFalse(keeps(70, 200, 80))
        assertTrue(keeps(200, 200, 200))
        assertTrue(keeps(210, 150, 120))
        assertTrue(keeps(40, 60, 200))
    }

    @Test
    fun thePickedColourReachesTheShaderPath() {
        val keyed = clip.copy(chroma = "#32B43C:40")
        assertTrue(GlShaderEffects.supportsMatte(keyed))
        val effects = GlShaderEffects.matte(keyed)
        assertEquals(1, effects.size)
        assertFalse((effects.first() as GlEffect).isNoOp(64, 64))
        assertFalse(GlShaderEffects.supportsMatte(clip.copy(chroma = "ungu")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun anUnknownKeyIsRefused() {
        EditOps.setClipChroma(project, "c", "ungu")
    }
}
