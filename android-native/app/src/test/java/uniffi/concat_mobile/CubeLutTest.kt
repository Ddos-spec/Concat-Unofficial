package uniffi.concat_mobile

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CubeLutTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** A two-point LUT that maps every colour through [map]; red runs fastest. */
    private fun cube(map: (Int, Int, Int) -> Triple<Int, Int, Int>) = buildString {
        appendLine("# test")
        appendLine("TITLE \"t\"")
        appendLine("LUT_3D_SIZE 2")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) {
            val (x, y, z) = map(r, g, b)
            appendLine("$x.0 $y.0 $z.0")
        }
    }

    private fun graded(table: ByteArray, r: Float, g: Float, b: Float): FloatArray =
        floatArrayOf(r, g, b).also { PackArt.apply(table, 1f, it) }

    @Test
    fun anIdentityCubeLeavesColoursAloneAndAnInverseOneFlipsThem() {
        val same = graded(CubeLut.parse(cube { r, g, b -> Triple(r, g, b) }), 0.25f, 0.5f, 0.75f)
        assertArrayEquals(floatArrayOf(0.25f, 0.5f, 0.75f), same, 0.01f)
        val flipped = graded(CubeLut.parse(cube { r, g, b -> Triple(1 - r, 1 - g, 1 - b) }), 0.25f, 0.5f, 0.75f)
        assertArrayEquals(floatArrayOf(0.75f, 0.5f, 0.25f), flipped, 0.01f)
    }

    @Test
    fun aBrokenFileIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("LUT_3D_SIZE 2\n0 0 0\n") }
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("hello") }
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("LUT_1D_SIZE 16\n") }
    }

    @Test
    fun anImportedLookIsListedUnderItsFileName() {
        PackArt.useImported(File(folder.root, "luts"))
        val look = PackArt.importLut("Senja:hangat.cube", cube { r, g, b -> Triple(r, g, b) })
        assertEquals("lut:user-Senjahangat", look.key)
        assertEquals(PackArt.IMPORTED, PackArt.look(look.key)?.category)
        assertEquals(17 * 17 * 17 * 3, PackArt.table(look.key)?.size)
        PackArt.useImported(File(folder.root, "none"))
    }
}
