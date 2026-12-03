package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KineticTextTest {
    @Test
    fun allTwelvePresetsProgressDeterministically() {
        assertEquals(12, KineticPreset.values().size)
        for (preset in KineticPreset.values()) {
            val sBefore = SoftwareText.sampleKinetic(preset, -0.05, 1.0, 8)
            val s0 = SoftwareText.sampleKinetic(preset, 0.0, 1.0, 8)
            val sMid = SoftwareText.sampleKinetic(preset, 0.25, 1.0, 8)
            val sEnd = SoftwareText.sampleKinetic(preset, 1.0, 1.0, 8)
            assertEquals(0f, sBefore.alpha, 1e-4f)
            assertTrue("$preset should change across t=0..1", s0 != sMid || sMid != sEnd)
            assertTrue(sMid.alpha in 0f..1f)
            assertTrue(sMid.scale.isFinite())
        }
    }
}
