package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TextCurveGlowTest {
    private val frames = object : FrameSource {
        override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap? = null
    }

    private fun drawn(item: TextOverlayItem): IntArray {
        val out = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val project = EditProject(emptyList(), listOf(item), emptyList(), VideoInfo(400u, 400u, 30.0))
        LayerPainter(frames).draw(Canvas(out), 400, 400, project, 1.0)
        return IntArray(400 * 400).also { out.getPixels(it, 0, 400, 0, 0, 400, 400) }
    }

    private val title = TextOverlayItem("t", "MELENGKUNG SEKALI", "Bold", 0.0, 2.0, y = 0.5, scale = 2.0)

    private fun inkedRows(pixels: IntArray) = (0 until 400).count { y -> (0 until 400).any { Color.alpha(pixels[y * 400 + it]) > 0 } }

    @Test fun aBentTitleCoversMoreRowsAndHitsStillFindIt() {
        // One word, so that it stays on one line: a wrapped title already covers two bands of rows,
        // and bends each line on an arc of its own.
        val word = title.copy(text = "LENGKUNG")
        val straight = drawn(word)
        val bent = drawn(word.copy(curve = 1f))
        assertTrue("${inkedRows(straight)} -> ${inkedRows(bent)}", inkedRows(bent) > inkedRows(straight) * 2)
        assertTrue(LayerPainter.textBox(word.copy(curve = 1f), 400, 400).halfH > LayerPainter.textBox(word, 400, 400).halfH)
        assertEquals(0f, LayerPainter.arcSag(100f, 0f), 0f)
    }

    @Test fun glowSpreadsColourAroundTheLetters() {
        fun inked(pixels: IntArray) = pixels.count { Color.alpha(it) > 0 }
        assertTrue(inked(drawn(title.copy(glow = 1f, glowColor = Color.GREEN))) > inked(drawn(title)) * 1.3)
    }

    @Test fun onlyFontFilesAreImported() {
        val folder = File.createTempFile("fonts", "").apply { delete() }
        PackArt.useImportedFonts(folder)
        assertThrows(IllegalArgumentException::class.java) { PackArt.importFont("catatan.ttf", "bukan font sama sekali".toByteArray()) }
    }
}
