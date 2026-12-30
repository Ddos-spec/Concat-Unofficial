package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BodyFxTest {
    private val size = 60
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()

    /** A green square of a person in the middle of a red picture. */
    private fun inside(x: Int, y: Int) = x in 25 until 35 && y in 20 until 40
    private val mask = PersonMask(size, size, FloatArray(size * size) { if (inside(it % size, it / size)) 1f else 0f })
    private val picture = IntArray(size * size) { if (inside(it % size, it / size)) green else red }

    private fun at(pixels: IntArray, x: Int, y: Int) = pixels[y * size + x]

    @Test
    fun everyStyleLeavesThePersonOrTheBackgroundAsItSays() {
        fun drawn(style: String) = BodyFx.apply(picture, size, size, mask, style, 0.0)
        for (style in listOf("sorot", "kabur", "abu", "garis", "aura", "gema", "klon")) {
            assertEquals(style, green, at(drawn(style), 30, 30))
        }
        assertEquals(0xFF400000.toInt(), at(drawn("sorot"), 2, 2))
        assertEquals(0xFF4C4C4C.toInt(), at(drawn("abu"), 2, 2))
        // The outline sits right beside the person and nowhere far from them.
        assertEquals(-1, at(drawn("garis"), 23, 30))
        assertEquals(red, at(drawn("garis"), 2, 2))
        assertNotEquals(red, at(drawn("aura"), 22, 30))
        assertEquals(red, at(drawn("aura"), 2, 2))
        // The double stands a third of the width to each side.
        assertEquals(green, at(drawn("klon"), 12, 30))
        assertEquals(green, at(drawn("klon"), 48, 30))
        assertNotEquals(red, at(drawn("gema"), 17, 30))
        assertEquals(red, at(drawn("sensor"), 2, 2))
        assertEquals(picture.toList(), drawn("").toList())
    }
}
