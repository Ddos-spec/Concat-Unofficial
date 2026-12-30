package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightTest {
    @Test
    fun aLampRoundTripsAndLightsWhatIsNear() {
        val lamp = Lamp(0.25f, 0.5f, 0.4f, 0.8f, 0.5f)
        assertEquals(lamp, Lamp.parse(lamp.format()))
        assertNull(Lamp.parse(""))
        val near = floatArrayOf(0.4f, 0.4f, 0.4f)
        val far = floatArrayOf(0.4f, 0.4f, 0.4f)
        lamp.shade(near, 25f, 50f, 100, 100)
        lamp.shade(far, 99f, 50f, 100, 100)
        assertTrue(near[1] > 0.4f && far[1] < 0.4f)
        // Warm light leans red under the lamp.
        assertTrue(near[0] > near[2])
    }

    @Test
    fun flickerIsEvenedOutAndACutIsLeftAlone() {
        val flicker = (0 until 60).map { it / 30.0 to if (it % 2 == 0) 110f else 90f }
        val gains = Flicker.gains(flicker)
        val after = flicker.zip(gains) { (_, mean), (_, gain) -> mean * gain }
        assertTrue(after.drop(5).dropLast(5).all { it in 97.0..103.0 })

        val cut = (0 until 40).map { it / 30.0 to if (it < 20) 200f else 40f }
        assertTrue(Flicker.gains(cut).all { kotlin.math.abs(it.second - 1.0) < 1e-6 })
    }

    @Test
    fun theGainFollowsTheSourceTime() {
        val keys = listOf(1.0 to 1.2, 2.0 to 0.8)
        assertEquals(1.2f, Flicker.at(keys, 0.0), 1e-6f)
        assertEquals(1.0f, Flicker.at(keys, 1.5), 1e-6f)
        assertEquals(0.8f, Flicker.at(keys, 9.0), 1e-6f)
        val clip = ClipView("a", "a", 0u, 0.0, 2.0, "a.mp4", sourceOffset = 1.0, deflicker = keys)
        assertEquals(1.0f, flickerGain(clip, 0.5), 1e-6f)
    }
}
