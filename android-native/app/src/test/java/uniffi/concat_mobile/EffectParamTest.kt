package uniffi.concat_mobile

import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectParamTest {
    private val speed = EffectStrength.Param.SPEED
    private val size = EffectStrength.Param.SIZE
    private val hue = EffectStrength.Param.HUE

    private fun project(vararg effects: String) =
        EditProject(emptyList(), emptyList(), effects.toList(), VideoInfo(1080u, 1920u, 30.0))

    @Test
    fun aMovedSliderIsStoredBesideTheIntensityAndTheTime() {
        var edited = TimelineOps.setEffectWindow(project("Salju"), "Salju", 1.0, 3.0)
        edited = TimelineOps.setEffectParam(edited, "Salju", speed, 150)
        edited = TimelineOps.setEffectIntensity(edited, "Salju", 80)
        val tag = edited.effects.single()
        assertEquals("Salju:80;v=150@1.00-3.00", tag)
        assertEquals("Salju", EffectStrength.name(tag))
        assertEquals(0.8f, EffectStrength.of(tag), 0.001f)
        assertEquals(150, EffectStrength.value(tag, speed))
        assertEquals(100, EffectStrength.value(tag, size))
        // Full intensity keeps the sliders, and a slider back at its default leaves no trace.
        edited = TimelineOps.setEffectIntensity(edited, "Salju", 100)
        assertEquals("Salju;v=150@1.00-3.00", edited.effects.single())
        assertEquals(1f, EffectStrength.of(edited.effects.single()), 0.001f)
        edited = TimelineOps.setEffectParam(edited, "Salju", speed, 100)
        assertEquals("Salju@1.00-3.00", edited.effects.single())
    }

    @Test
    fun onlySlidersThatDoSomethingAreOffered() {
        assertEquals(listOf(speed, size), EffectStrength.params("Salju"))
        assertEquals(listOf(size, hue), EffectStrength.params("Neon Glow"))
        assertEquals(emptyList<EffectStrength.Param>(), EffectStrength.params("Sepia"))
    }

    @Test
    fun theRetouchSlidersLiveOnTheSkinTagAndLeaveWithIt() {
        val bright = EffectStrength.Param.BRIGHT
        var edited = TimelineOps.setRetouch(project(), bright, 40)
        assertEquals("SkinSmooth:0;b=40", edited.effects.single())
        edited = TimelineOps.setRetouch(edited, EffectStrength.Param.TONE, -30)
        assertEquals(40, EffectStrength.value(TimelineOps.retouchTag(edited.effects)!!, bright))
        edited = TimelineOps.setRetouch(edited, bright, 0)
        edited = TimelineOps.setRetouch(edited, EffectStrength.Param.TONE, 0)
        assertEquals(emptyList<String>(), edited.effects)
    }

    @Test
    fun brighteningChangesSkinAndLeavesOtherColoursAlone() {
        fun drawn(tag: String, red: Int, green: Int, blue: Int): List<Int> {
            val picture = Picture.create(16, 16, ColorSpace.RGB)
            val data = picture.getPlaneData(0)
            for (i in data.indices) data[i] = (listOf(red, green, blue)[i % 3] - 128).toByte()
            SoftwareEffects.apply(picture, listOf(tag), 0.0)
            return (0..2).map { data[it] + 128 }
        }
        val lit = drawn("SkinSmooth:0;b=100", 180, 130, 100)
        assertEquals(listOf(194, 153, 128), lit)
        assertEquals(listOf(40, 90, 200), drawn("SkinSmooth:0;b=100", 40, 90, 200))
        assertEquals(listOf(195, 130, 85), drawn("SkinSmooth:0;t=100", 180, 130, 100))
    }

    @Test
    fun noiseReductionSmoothsGrainAndKeepsAnEdge() {
        val picture = Picture.create(32, 32, ColorSpace.RGB)
        val data = picture.getPlaneData(0)
        // Grain of plus or minus eight around a dark left half and a light right half.
        for (y in 0 until 32) for (x in 0 until 32) {
            val value = (if (x < 16) 60 else 200) + (if ((x + y) % 2 == 0) 8 else -8)
            for (c in 0..2) data[(y * 32 + x) * 3 + c] = (value - 128).toByte()
        }
        SoftwareEffects.apply(picture, listOf("Kurangi Noise"), 0.0)
        fun at(x: Int, y: Int) = data[(y * 32 + x) * 3] + 128
        assertTrue(kotlin.math.abs(at(5, 8) - at(6, 8)) < 8)
        assertTrue(at(15, 8) < 80)
        assertTrue(at(16, 8) > 180)
    }

    @Test
    fun turningAColourByAThirdSwapsTheChannels() {
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 0.0), EffectStrength.turn(doubleArrayOf(1.0, 0.0, 0.0), 120), 0.001)
        assertArrayEquals(doubleArrayOf(0.2, 0.4, 0.6), EffectStrength.turn(doubleArrayOf(0.2, 0.4, 0.6), 0), 0.0)
    }

    @Test
    fun theSoftwarePictureFollowsEachSlider() {
        fun drawn(tag: String): ByteArray {
            val picture = Picture.create(64, 96, ColorSpace.RGB)
            val data = picture.getPlaneData(0)
            for (i in data.indices) data[i] = ((i * 37 % 256) - 128).toByte()
            SoftwareEffects.apply(picture, listOf(tag), 0.7)
            return data
        }
        for ((plain, moved) in listOf(
            "Salju" to "Salju;v=200", "Salju" to "Salju;u=250", "Vinyet" to "Vinyet;u=200",
            "Gelombang" to "Gelombang;u=200", "Dua Warna" to "Dua Warna;w=120",
            "Neon Glow" to "Neon Glow;w=120", "Halo Blur" to "Halo Blur;u=300",
        )) {
            assertFalse(moved, drawn(plain).contentEquals(drawn(moved)))
        }
    }
}
