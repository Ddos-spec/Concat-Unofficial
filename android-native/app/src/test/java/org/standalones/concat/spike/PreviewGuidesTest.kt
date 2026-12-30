package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewGuidesTest {
    @Test
    fun aTallFrameKeepsClearOfTheFootAndTheRight() {
        val zone = safeZone(1000f, 2000f)
        assertEquals(40f, zone.left, 0.01f)
        assertEquals(860f, zone.right, 0.01f)
        assertEquals(200f, zone.top, 0.01f)
        assertEquals(1600f, zone.bottom, 0.01f)
    }

    @Test
    fun aWideFrameHasAnEvenMargin() {
        val zone = safeZone(2000f, 1000f)
        assertEquals(zone.left, 2000f - zone.right, 0.01f)
        assertEquals(zone.top, 1000f - zone.bottom, 0.01f)
        assertTrue(zone.left > 0f && zone.top > 0f)
    }

    @Test
    fun theButtonGoesThroughEveryModeAndBack() {
        assertEquals(Guides.ZONES, Guides.OFF.next())
        assertEquals(Guides.RULERS, Guides.ZONES.next())
        assertEquals(Guides.OFF, Guides.RULERS.next())
    }
}
