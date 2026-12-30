package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoColorTest {
    private fun grey(level: Int) = (255 shl 24) or (level shl 16) or (level shl 8) or level
    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun aDarkFlatPictureIsLiftedAndGivenContrast() {
        val suggestion = AutoColor.suggest(IntArray(100) { grey(40 + it % 20) })
        assertTrue(suggestion.exposure > 0.3f)
        assertTrue(suggestion.contrast > 0.1f)
        assertEquals(0f, suggestion.temperature, 0f)
        assertEquals(0f, suggestion.saturation, 0f)
    }

    @Test
    fun aWarmCastIsCooled() {
        val suggestion = AutoColor.suggest(IntArray(100) { rgb(180 + it % 40, 120, 80) })
        assertTrue(suggestion.temperature < 0f)
    }

    @Test
    fun aWellExposedPictureIsLeftAlmostAlone() {
        val suggestion = AutoColor.suggest(IntArray(256) { grey(it) })
        assertEquals(0f, suggestion.contrast, 0f)
        assertTrue(kotlin.math.abs(suggestion.exposure) < 0.1f)
    }
}
