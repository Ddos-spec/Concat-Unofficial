package uniffi.concat_mobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FaceShapeTest {
    private val project = EditProject(
        listOf(ClipView("c", "c", 0u, 0.0, 2.0, "c.mp4")), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0),
    )

    private fun frame(width: Int, height: Int, at: (Int, Int) -> Int) =
        ByteArray(width * height * 3) { i -> (at(i / 3 % width, i / 3 / width) - 128).toByte() }

    @Test
    fun theFaceIsKeptInTheProjectsEffects() {
        val shape = FaceShape().with(FaceShape.Knob.SLIM, 60).with(FaceShape.Knob.TILT, -90)
        assertEquals(-45, shape[FaceShape.Knob.TILT])
        val changed = FaceShape.set(project.copy(effects = listOf("Sepia")), shape)
        assertEquals(listOf("Sepia", "FaceShape:50,38,12,-45,60,0,0,0"), changed.effects)
        assertEquals(shape, FaceShape.of(changed.effects))
        assertEquals(listOf("Sepia"), FaceShape.set(changed, FaceShape()).effects)
        assertNull(FaceShape.parse("SkinSmooth:50"))
        assertNotNull(GlShaderEffects.named(shape.tag()))
    }

    @Test
    fun anUnplacedFaceLeavesThePictureAlone() {
        val data = frame(16, 16) { x, y -> x * 7 + y * 3 }
        val before = data.copyOf()
        FaceShape.apply(data, 16, 16, FaceShape().with(FaceShape.Knob.X, 20))
        assertArrayEquals(before, data)
    }

    @Test
    fun slimmingDrawsTheLowerFaceInAndLeavesTheCornersBe() {
        val shape = FaceShape().with(FaceShape.Knob.SPREAD, 20).with(FaceShape.Knob.SLIM, 100)
        val warp = FaceShape.Warp(shape)
        val at = DoubleArray(4)
        // A point right of the jaw is read from further right.
        warp.locate(0.65, 0.5, 1.0, at)
        assertTrue(at[0] > 0.66)
        assertEquals(0.5, at[1], 1e-9)
        warp.locate(0.02, 0.02, 1.0, at)
        assertEquals(0.02, at[0], 1e-9)
        assertEquals(0.02, at[1], 1e-9)
    }

    @Test
    fun anEnlargedEyeIsReadFromNearerItsMiddle() {
        val shape = FaceShape().with(FaceShape.Knob.SPREAD, 20).with(FaceShape.Knob.EYES, 100)
        val at = DoubleArray(4)
        // The right eye sits at 0.6; a point beyond it is read from closer to it.
        FaceShape.Warp(shape).locate(0.64, 0.38, 1.0, at)
        assertTrue(at[0] < 0.63 && at[0] > 0.6)
    }

    @Test
    fun lipColourMatchesTheDesktopsProbe() {
        // concat.face-shape's "lips" probe, in linear light: 0.4 grey becomes 0.46, 0.30, 0.32.
        val shape = FaceShape()
            .with(FaceShape.Knob.X, 56).with(FaceShape.Knob.Y, 14).with(FaceShape.Knob.SPREAD, 40)
            .with(FaceShape.Knob.LIPS, 100)
        val grey = 170 // 0.4 linear in sRGB bytes
        val data = frame(8, 8) { _, _ -> grey }
        FaceShape.apply(data, 8, 8, shape)
        val middle = (4 * 8 + 4) * 3
        assertEquals(181, data[middle] + 128) // 0.46 linear
        assertEquals(149, data[middle + 1] + 128) // 0.30
        assertEquals(154, data[middle + 2] + 128) // 0.32
    }
}
