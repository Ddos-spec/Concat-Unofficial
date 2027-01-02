package uniffi.concat_mobile

import androidx.media3.effect.GlEffect
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EffectLayerTest {
    private val looks = listOf(
        "Negatif", "Piksel", "Glitch", "Vinyet", "Bintik", "Cermin Ganda", "Kaleidoskop", "Kilat", "Zoom Denyut",
        "Getar", "Aberasi", "Sepia", "Gelombang", "Hujan", "Salju", "Bocor Cahaya", "Termal", "Sketsa",
        "Posterisasi", "Dua Warna", "Mata Ikan", "Pusaran", "Halftone", "Buram Zoom", "Buram",
        "Layar Lebar", "Ubin", "Garis TV", "Malam Hijau", "Gema", "Pelangi",
    )

    /** A picture with no symmetry, so that every effect has something to change. */
    private fun picture(): Picture = Picture.create(96, 64, ColorSpace.RGB).also { image ->
        val data = image.getPlaneData(0)
        for (y in 0 until 64) for (x in 0 until 96) {
            data[(y * 96 + x) * 3] = ((x * 7 + y) % 256 - 128).toByte()
            data[(y * 96 + x) * 3 + 1] = ((y * 3) % 256 - 128).toByte()
            data[(y * 96 + x) * 3 + 2] = ((x * x) % 256 - 128).toByte()
        }
    }

    private fun render(tag: String, time: Double): ByteArray =
        picture().also { SoftwareEffects.apply(it, listOf(tag), time) }.getPlaneData(0)

    @Test
    fun everyLookHasAShaderAndChangesTheSoftwarePicture() {
        val untouched = picture().getPlaneData(0)
        for (name in looks) {
            val shader = GlShaderEffects.named(name)
            assertNotNull(name, shader)
            assertFalse(name, (shader as GlEffect).isNoOp(64, 64))
            assertFalse(name, untouched.contentEquals(render(name, 0.05)))
        }
    }

    @Test
    fun aTagKeepsItsNameStrengthAndTimes() {
        val tag = EffectStrength.windowed("Glitch:80", 1.0, 3.5)
        assertEquals("Glitch:80@1.00-3.50", tag)
        assertEquals("Glitch", EffectStrength.name(tag))
        assertEquals(0.8f, EffectStrength.of(tag), 0.001f)
        assertTrue(EffectStrength.activeAt(tag, 1.0))
        assertFalse(EffectStrength.activeAt(tag, 3.5))
        assertNull(EffectStrength.window("Glitch:80"))
        assertEquals("Sepia", EffectStrength.name("Sepia@0.00-2.00"))
    }

    @Test
    fun aTimedEffectOnlyChangesItsOwnStretch() {
        val untouched = picture().getPlaneData(0)
        assertTrue(untouched.contentEquals(render("Negatif@2.00-4.00", 1.0)))
        assertFalse(untouched.contentEquals(render("Negatif@2.00-4.00", 2.0)))
        assertNotNull(GlShaderEffects.named("Hitam Putih@2.00-4.00"))
    }

    @Test
    fun windowsAreSetOnTheProjectAndSurviveIntensityChanges() {
        val project = EditProject(emptyList(), emptyList(), listOf("Glitch", "Sepia"), VideoInfo(1080u, 1920u, 30.0))
        val timed = TimelineOps.setEffectWindow(project, "Glitch", 1.0, 3.0)
        assertEquals(1.0..3.0, TimelineOps.effectWindow(timed.effects, "Glitch"))
        assertNull(TimelineOps.effectWindow(timed.effects, "Sepia"))
        val softer = TimelineOps.setEffectIntensity(timed, "Glitch", 50)
        assertEquals(listOf("Glitch:50@1.00-3.00", "Sepia"), softer.effects)
        assertEquals(listOf("Glitch:50", "Sepia"), TimelineOps.setEffectWindow(softer, "Glitch", null, null).effects)
        assertTrue(TimelineOps.toggleEffect(softer, "Glitch").effects == listOf("Sepia"))
    }
}
