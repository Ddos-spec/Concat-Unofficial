// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameSource
import uniffi.concat_mobile.LayerPainter
import uniffi.concat_mobile.PackArt
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.VideoInfo

/** The editor's own panels, driven as a finger would, down to what they write into the project. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-xxhdpi")
class PanelProofTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    private fun press(text: String) = compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)

    private fun pressNamed(name: String) =
        compose.onNodeWithContentDescription(name).performSemanticsAction(SemanticsActions.OnClick)

    /**
     * The text editor is a dialog holding a text field, which Compose never reports as idle under
     * Robolectric (issuetracker 503993979), so its frames are stepped by hand.
     */
    private fun openTextEditor(start: TextOverlayItem, onSave: (TextOverlayItem) -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { TextEditorDialog(start, false, 9f / 16f, {}, onSave, null) }
        frames()
    }

    private fun frames() = compose.mainClock.advanceTimeBy(100)

    private fun choose(name: String) {
        pressNamed(name)
        frames()
    }

    /** What the preview and both exporters draw for [item] alone, on a 360 by 640 canvas. */
    private fun drawn(item: TextOverlayItem): IntArray {
        val bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        val painter = LayerPainter(object : FrameSource {
            override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap? = null
        })
        val project = EditProject(emptyList(), listOf(item), emptyList(), VideoInfo(360u, 640u, 30.0))
        painter.draw(Canvas(bitmap), 360, 640, project, 2.0, false)
        return IntArray(360 * 640).also { bitmap.getPixels(it, 0, 360, 0, 0, 360, 640) }
    }

    private fun IntArray.near(argb: Int) = count { pixel ->
        (pixel ushr 24) > 240 && (0..2).all { abs((pixel shr it * 8 and 255) - (argb shr it * 8 and 255)) <= 12 }
    }

    @Test
    fun positionScaleAndRotationAreTypedOrStepped() {
        val placed = mutableListOf<Map<String, Double>>()
        compose.setContent {
            ClipTransformPanel(ClipView("a", "a", 0u, 0.0, 5.0, "a.mp4"), { _, _ -> }, { placed += it }, {})
        }
        compose.onNodeWithContentDescription("Skala (%)").performTextReplacement("150")
        compose.onNodeWithContentDescription("Skala (%)").performImeAction()
        assertEquals(mapOf("scale" to 1.5), placed.last())
        // Out of range is held at the end of it.
        compose.onNodeWithContentDescription("Rotasi (°)").performTextReplacement("720")
        compose.onNodeWithContentDescription("Rotasi (°)").performImeAction()
        assertEquals(mapOf("rotation" to 360.0), placed.last())
        compose.onAllNodesWithText("+")[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(mapOf("x" to 0.01), placed.last())
        press("Kembalikan posisi")
        assertEquals(mapOf("x" to 0.0, "y" to 0.0, "scale" to 1.0, "rotation" to 0.0), placed.last())
    }

    @Test
    fun aFingerDragsPinchesAndTurnsThePicture() {
        var project by mutableStateOf(
            EditProject(
                listOf(ClipView("a", "a", 0u, 0.0, 5.0, "a.mp4")), emptyList(), emptyList(),
                VideoInfo(720u, 1280u, 30.0),
            ),
        )
        compose.setContent {
            PreviewCanvas(
                project, 1.0, project.clips[0], 0f, null, null, {}, {}, {}, {},
                { _, change -> project = change(project) }, Modifier.size(300.dp, 500.dp),
            )
        }
        val canvas = compose.onNodeWithContentDescription("Kanvas pratinjau")
        canvas.performTouchInput { swipe(center, center + Offset(width * 0.2f, 0f), 300) }
        compose.runOnIdle { assertTrue("moved right: ${project.clips[0].posX}", project.clips[0].posX in 0.1..0.3) }
        canvas.performTouchInput {
            pinch(
                center - Offset(100f, 0f), center - Offset(200f, 0f),
                center + Offset(100f, 0f), center + Offset(200f, 0f), 300,
            )
        }
        compose.runOnIdle { assertTrue("grew: ${project.clips[0].zoom}", project.clips[0].zoom > 1.5) }
        canvas.performTouchInput {
            val arm = Offset(150f, 0f)
            down(0, center - arm)
            down(1, center + arm)
            for (step in 1..10) {
                val angle = Math.toRadians(step * 4.5)
                val turned = Offset((cos(angle) * 150).toFloat(), (sin(angle) * 150).toFloat())
                updatePointerTo(0, center - turned)
                updatePointerTo(1, center + turned)
                move()
            }
            up(0)
            up(1)
        }
        compose.runOnIdle { assertTrue("turned: ${project.clips[0].angle}", project.clips[0].angle in 30.0..50.0) }
    }

    @Test
    fun aTextIsDraggedAndResizedOnThePreview() {
        var project by mutableStateOf(
            EditProject(
                emptyList(), listOf(TextOverlayItem("t", "Halo", "Putih", 0.0, 5.0, x = 0.5, y = 0.5)), emptyList(),
                VideoInfo(720u, 1280u, 30.0),
            ),
        )
        var picked by mutableStateOf<String?>(null)
        compose.setContent {
            PreviewCanvas(
                project, 1.0, null, 0f, picked, null, { picked = it }, {}, {}, {},
                { _, change -> project = change(project) }, Modifier.size(300.dp, 500.dp),
            )
        }
        val canvas = compose.onNodeWithContentDescription("Kanvas pratinjau")
        canvas.performTouchInput { swipe(center, center + Offset(width * 0.2f, 0f), 300) }
        compose.runOnIdle {
            assertEquals("t", picked)
            assertTrue("moved right: ${project.texts[0].x}", project.texts[0].x in 0.6..0.8)
        }
        // A pinch that starts beside a small caption still resizes the selected one.
        canvas.performTouchInput {
            pinch(
                center - Offset(150f, 300f), center - Offset(300f, 300f),
                center + Offset(150f, -300f), center + Offset(300f, -300f), 300,
            )
        }
        compose.runOnIdle { assertTrue("grew: ${project.texts[0].scale}", project.texts[0].scale > 1.4) }
    }

    @Test
    fun theTextEditorStylesATitleAndThePainterDrawsIt() {
        var saved: TextOverlayItem? = null
        val start = TextOverlayItem("t", "HALO", "Putih", 0.0, 5.0, x = 0.5, y = 0.5, scale = 2.0)
        openTextEditor(start) { saved = it }
        // A ready-made style first, then the properties on their own over it.
        choose("Gaya Kotak hitam")
        choose("Warna Toska")
        choose("Garis tepi Merah")
        compose.onNodeWithContentDescription("Bayangan").performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        frames()
        choose("Latar Tanpa latar")
        compose.onNodeWithText("Simpan").performClick()
        frames()
        val item = requireNotNull(saved)
        assertEquals("font:poppins", item.font)
        assertEquals(0xFF00C2CB.toInt(), item.colorArgb)
        assertEquals(0xFFFF4D4F.toInt(), item.strokeColor)
        assertEquals(0.5f, item.strokeWidth, 0.01f)
        assertEquals(0.8f, item.shadow, 0.01f)
        assertEquals(0, item.backgroundColor)
        val pixels = drawn(item)
        assertTrue("the fill is drawn", pixels.near(0xFF00C2CB.toInt()) > 100)
        assertTrue("the outline is drawn", pixels.near(0xFFFF4D4F.toInt()) > 100)
    }

    @Test
    fun aPackFontIsOfferedAndChangesTheLetters() {
        PackArt.use(app.assets)
        // CI builds the asset pack before the tests; a checkout without it has no fonts to prove.
        if (System.getenv("CI") != null) assertTrue("the asset pack has fonts", PackArt.faces.isNotEmpty())
        assumeTrue(PackArt.faces.isNotEmpty())
        val face = PackArt.faces.first()
        var saved: TextOverlayItem? = null
        val start = TextOverlayItem("t", "Halo Ag", "Putih", 0.0, 5.0, x = 0.5, y = 0.5, scale = 2.0)
        openTextEditor(start) { saved = it }
        choose("Font ${face.label}")
        compose.onNodeWithText("Simpan").performClick()
        frames()
        val item = requireNotNull(saved)
        assertEquals(face.key, item.font)
        assertTrue("the face changes the picture", !drawn(item).contentEquals(drawn(start)))
    }

    @Test
    fun theExportSheetOffersTheCodecAndShowsProgressWithCancel() {
        var hevc = false
        var cancelled = false
        var exporting by mutableStateOf(false)
        compose.setContent {
            CapCutCleanExportSheet(
                "1080P", 30, exporting, {}, {}, {}, {},
                progress = 0.42f, onCancelExport = { cancelled = true }, hevc = false, onSelectHevc = { hevc = it },
            )
        }
        press("HEVC (lebih kecil)")
        assertTrue(hevc)
        exporting = true
        compose.waitForIdle()
        compose.onNodeWithText("Mengekspor… 42%").assertExists()
        press("Batalkan ekspor")
        assertTrue(cancelled)
    }

    @Test
    fun theTeleprompterKeepsTheScriptAndScrollsIt() {
        app.getSharedPreferences("teleprompter", 0).edit().clear().commit()
        val script = (1..80).joinToString("\n") { "Baris naskah $it" }
        compose.setContent { TeleprompterScreen {} }
        compose.onNode(hasSetTextAction()).performTextInput(script)
        compose.onNodeWithText("Buka pembaca").performClick()
        compose.waitForIdle()
        assertEquals(script, app.getSharedPreferences("teleprompter", 0).getString("script", null))
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Mulai").performClick()
        compose.mainClock.advanceTimeBy(4_000)
        compose.onNodeWithText("Jeda").assertExists()
        compose.onNodeWithText("Posisi 0%").assertDoesNotExist()
    }

    @Test
    fun theAdjustSlidersWriteTheClip() {
        var clip by mutableStateOf(ClipView("a", "a", 0u, 0.0, 5.0, "a.mp4"))
        compose.setContent { ClipAdjustPanel(clip, { _, _, change -> clip = change(clip) }, {}) }
        val sliders = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        sliders.assertCountEquals(11)
        sliders[0].performSemanticsAction(SemanticsActions.SetProgress) { it(0.3f) }
        sliders[10].performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        compose.runOnIdle {
            assertEquals(0.3f, clip.brightness, 0.01f)
            assertEquals(0.5f, clip.fade, 0.01f)
        }
    }

    @Test
    fun anEffectTileShowsTheEffectOnThePictureAndTogglesIt() {
        val frame = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF204080.toInt()) }
        val shown = effectThumbnail(frame, "Negatif", 100).getPixel(32, 32)
        assertTrue("the thumbnail carries the effect", (shown shr 16 and 255) > 180)
        var toggled: String? = null
        compose.setContent {
            EffectPanel(null, emptyList(), 0.0, 5.0, { toggled = it }, { _, _ -> }, { _, _, _ -> }, { _, _, _ -> }, {})
        }
        pressNamed("Efek Sepia")
        assertEquals("Sepia", toggled)
    }
}
