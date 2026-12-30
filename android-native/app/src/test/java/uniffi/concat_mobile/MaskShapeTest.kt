package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskShapeTest {
    private fun at(shape: MaskShape, x: Int, y: Int) = shape.coverage(x.toFloat(), y.toFloat(), 200, 100)

    @Test fun everyShapeKeepsItsMiddleAndDropsTheCorners() {
        for (kind in listOf("mirror", "circle", "rect", "heart", "star")) {
            val shape = MaskShape(kind, size = 0.8f, feather = 0f)
            assertEquals(kind, 1f, at(shape, 100, 50), 0f)
            assertEquals(kind, 0f, at(shape, 2, 2), 0f)
        }
    }

    @Test fun theLineKeepsOneSideAndTurns() {
        val line = MaskShape("linear", feather = 0f)
        assertEquals(1f, at(line, 100, 10), 0f)
        assertEquals(0f, at(line, 100, 90), 0f)
        val turned = line.copy(turn = 90f)
        assertEquals(1f, at(turned, 150, 50) + at(turned, 50, 50), 0f)
    }

    @Test fun movingInvertingAndSoftening() {
        val dot = MaskShape("circle", x = 0.25f, size = 0.4f, feather = 0f)
        assertEquals(1f, at(dot, 50, 50), 0f)
        assertEquals(0f, at(dot, 150, 50), 0f)
        assertEquals(0f, at(dot.copy(invert = true), 50, 50), 0f)
        val soft = dot.copy(feather = 0.2f)
        // On the edge itself, half of the pixel is kept.
        assertEquals(0.5f, at(soft, 70, 50), 0.01f)
        assertTrue(at(soft, 65, 50) in 0.6f..0.9f)
    }

    @Test fun textRoundTripsAndOldMaskNamesAreNotShapes() {
        val shape = MaskShape("star", 0.3f, 0.7f, 0.9f, -45f, 0.1f, true)
        assertEquals(shape, MaskShape.parse(shape.encode()))
        assertEquals(6, shape.code)
        assertNull(MaskShape.parse("Lingkaran"))
        assertNull(MaskShape.parse("bentuk:blob,0,0,0,0,0,0"))
        assertNull(MaskShape.parse("bentuk:star,x,0,0,0,0,0"))
    }
}
