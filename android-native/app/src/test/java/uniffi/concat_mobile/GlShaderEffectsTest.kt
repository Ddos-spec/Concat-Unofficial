package uniffi.concat_mobile

import androidx.media3.effect.GlEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlShaderEffectsTest {
    private fun baseClip(
        mask: String = "",
        chroma: String = "",
        opacity: Double = 1.0,
    ) = ClipView(
        id = "c1",
        name = "clip.mp4",
        lane = 0u,
        start = 0.0,
        duration = 2.0,
        sourcePath = "clip.mp4",
        mask = mask,
        chroma = chroma,
        opacity = opacity,
    )

    @Test
    fun namedResolvesSupportedShadersAndIgnoresUnknowns() {
        val supported = listOf(
            "Skin Smooth",
            "  SkinSmooth:50 ",
            "Halo Blur",
            "Bloom Pulse",
            "Neon Glow",
            "Retro DV",
        )
        for (name in supported) {
            val effect = GlShaderEffects.named(name)
            assertNotNull("Expected shader effect for '$name'", effect)
            assertTrue(effect is GlEffect)
            assertFalse((effect as GlEffect).isNoOp(64, 64))
        }

        val zeroSkin = GlShaderEffects.named("SkinSmooth:0") as GlEffect
        assertTrue(zeroSkin.isNoOp(64, 64))

        val invalidStrength = GlShaderEffects.named("SkinSmooth:notanumber") as GlEffect
        assertFalse(invalidStrength.isNoOp(64, 64))

        assertNull(GlShaderEffects.named(""))
        assertNull(GlShaderEffects.named("Hitam Putih"))
    }

    @Test
    fun theSharedShaderStaysShallowEnoughToCompile() {
        // Each "else if" nests one level deeper in the compiler's parser. A device ran out of
        // memory on a chain of some forty, which took every effect, mask and hidden track with it.
        for (es3 in listOf(false, true)) {
            val source = GlShaderEffects.fragment(es3)
            assertTrue(Regex("else\\s+if").findAll(source).count() <= 12)
            for (code in (11..23) + (26..33)) assertTrue("mode $code", "if(uMode==$code)" in source)
        }
    }

    @Test
    fun supportsMatteAcceptsValidAndRejectsInvalidValues() {
        assertTrue(GlShaderEffects.supportsMatte(baseClip()))
        assertTrue(GlShaderEffects.supportsMatte(baseClip(mask = "Lingkaran", chroma = "Hijau", opacity = 0.0)))
        assertTrue(GlShaderEffects.supportsMatte(baseClip(mask = "Kiri", chroma = "Biru", opacity = 0.5)))

        assertFalse(GlShaderEffects.supportsMatte(baseClip(mask = "Kotak")))
        assertFalse(GlShaderEffects.supportsMatte(baseClip(chroma = "Merah")))
        assertFalse(GlShaderEffects.supportsMatte(baseClip(opacity = -0.01)))
        assertFalse(GlShaderEffects.supportsMatte(baseClip(opacity = 1.01)))
        assertFalse(GlShaderEffects.supportsMatte(baseClip(opacity = Double.NaN)))
        assertFalse(GlShaderEffects.supportsMatte(baseClip(opacity = Double.POSITIVE_INFINITY)))
    }

    @Test
    fun matteBuildsExpectedEffectList() {
        assertEquals(0, GlShaderEffects.matte(baseClip()).size)
        assertEquals(1, GlShaderEffects.matte(baseClip(mask = "Lingkaran")).size)
        assertEquals(2, GlShaderEffects.matte(baseClip(mask = "Kiri", chroma = "Hijau")).size)

        val withOpacity = GlShaderEffects.matte(baseClip(mask = "Lingkaran", chroma = "Biru", opacity = 0.4))
        assertEquals(3, withOpacity.size)
        assertFalse((withOpacity.last() as GlEffect).isNoOp(64, 64))
    }
}
