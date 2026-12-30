package uniffi.concat_mobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric because the manifests are read with Android's JSONObject. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackArtTest {
    @Test fun aFontNamingAFolderIsLeftOut() {
        val faces = PackArt.parseFaces(
            """{"fonts":[{"id":"lobster","name":"Lobster","file":"Lobster.ttf"},{"id":"x","name":"X","file":"../x.ttf"}]}""",
        )
        assertEquals(listOf("font:lobster"), faces.map { it.key })
    }

    private val size = 17

    /** A table in the pack's byte order, red changing fastest. */
    private fun table(pixel: (Int, Int, Int) -> Triple<Int, Int, Int>): ByteArray {
        val bytes = ByteArray(size * size * size * 3)
        var at = 0
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val (red, green, blue) = pixel(r, g, b)
            bytes[at++] = red.toByte()
            bytes[at++] = green.toByte()
            bytes[at++] = blue.toByte()
        }
        return bytes
    }

    private fun level(step: Int) = Math.round(step * 255f / (size - 1))

    private val identity = table { r, g, b -> Triple(level(r), level(g), level(b)) }
    private val swapped = table { r, g, b -> Triple(level(b), level(g), level(r)) }

    @Test
    fun identityTableLeavesAColourAlone() {
        val rgb = floatArrayOf(0.2f, 0.6f, 0.9f)
        PackArt.apply(identity, 1f, rgb)
        assertArrayEquals(floatArrayOf(0.2f, 0.6f, 0.9f), rgb, 0.01f)
    }

    @Test
    fun intensityMixesBetweenTheSourceAndTheLook() {
        val rgb = floatArrayOf(1f, 0f, 0f)
        PackArt.apply(swapped, 0.5f, rgb)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 0.5f), rgb, 0.01f)
    }

    @Test
    fun theCubeIsIndexedRedGreenBlue() {
        val cube = PackArt.cube(swapped, 1f)
        // Pure red in comes out pure blue, and pure blue comes out pure red.
        assertEquals(0xFF0000FF.toInt(), cube[size - 1][0][0])
        assertEquals(0xFFFF0000.toInt(), cube[0][0][size - 1])
        assertEquals(0xFFFF0000.toInt(), PackArt.cube(swapped, 0f)[size - 1][0][0])
    }
}
