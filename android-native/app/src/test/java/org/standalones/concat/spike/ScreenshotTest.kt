package org.standalones.concat.spike

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * JVM screenshot harness: renders real Compose screens without a device so they can be
 * diffed against the CapCut reference captures (CAPCUT_*.png vs CONCAT_*.png).
 * Record: gradlew testDebugUnitTest -Proborazzi.test.record=true --tests "*ScreenshotTest"
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val out = "build/outputs/roborazzi"

    @Test
    fun home() {
        compose.setContent {
            CapCutCleanHomeScreen(
                projects = emptyList(),
                onVideoBaru = {},
                onEditFoto = {},
                onOpenProject = {},
                onNavigateTab = {},
                onQuickTool = {},
            )
        }
        compose.onRoot().captureRoboImage("$out/CONCAT_01_home.png")
        compose.onNodeWithText("Ruang").assertDoesNotExist()
        compose.onNodeWithText("Kotak Masuk").assertDoesNotExist()
        compose.onNodeWithText("Pembuat AI").assertDoesNotExist()
        compose.onNodeWithText("Keterangan\notomatis").assertDoesNotExist()
        compose.onNodeWithText("Edit foto").assertExists()
        compose.onNodeWithText("Editor foto").assertExists()
        compose.onNodeWithText("Pembuat\nsampul").assertExists()
        compose.onNodeWithText("Editor desktop").assertExists()
        compose.onNodeWithText("Semua alat").assertExists()
        compose.onNodeWithText("Edit").assertExists()
        compose.onNodeWithText("Template").assertExists()
        compose.onNodeWithText("Saya").assertExists()
    }

    @Test
    fun homeListsProjectsAndOffersTheirMenu() {
        val opened = mutableListOf<String>()
        val duplicated = mutableListOf<String>()
        compose.setContent {
            CapCutCleanHomeScreen(
                projects = listOf(
                    ProjectSummary("a", "Liburan", 0L, 65.0, 3, null, ""),
                    // Not a template name: the home screen lists those too.
                    ProjectSummary("b", "Arisan keluarga", 0L, 8.0, 1, null, ""),
                ),
                onVideoBaru = {},
                onEditFoto = {},
                onOpenProject = { opened.add(it) },
                onNavigateTab = {},
                onQuickTool = {},
                onDuplicateProject = { duplicated.add(it) },
            )
        }
        compose.onNodeWithText("3 klip  |  01:05").assertExists()
        compose.onNodeWithText("Arisan keluarga").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Menu Liburan").performScrollTo().performClick()
        compose.onNodeWithText("Ganti nama").assertExists()
        compose.onNodeWithText("Gandakan").performClick()
        compose.runOnIdle {
            assertEquals(listOf("b"), opened)
            assertEquals(listOf("a"), duplicated)
        }
    }

    @Test
    fun semuaAlatShowsOnlyRealWorkingTools() {
        val openedTools = mutableListOf<String>()
        compose.setContent {
            CapCutSemuaAlatScreen(onClose = {}, onSelectTool = { openedTools.add(it) }, onProyekBaru = {})
        }
        compose.onRoot().captureRoboImage("$out/CONCAT_E2E_semua_alat.png")
        compose.onNodeWithText("Avatar AI").assertDoesNotExist()
        compose.onNodeWithText("Teleprompter").assertExists()
        compose.onNodeWithText("Penerjemah\nvideo").assertDoesNotExist()
        compose.onNodeWithText("Perluas AI").assertDoesNotExist()
        compose.onNodeWithText("AutoCut").assertExists()
        compose.onNodeWithText("Editor foto").assertExists()
        compose.onNodeWithText("Editor desktop").assertExists()
        compose.onNodeWithText("Katalog LUT\n& SFX").assertExists()

        compose.onNodeWithText("Pangkas klip").performScrollTo().performClick()
        compose.onNodeWithText("Transisi").performScrollTo().performClick()
        compose.onNodeWithText("Rekam suara").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("Trim", "Transisi", "RekamAudio"), openedTools.map(::editorPanelForTool))
        }
    }

    @Test
    fun photoEditorScreenRendersInteractiveTools() {
        val imgFile = java.io.File.createTempFile("sample_photo_", ".png").apply { deleteOnExit() }
        val bmp = android.graphics.Bitmap.createBitmap(160, 120, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).drawColor(android.graphics.Color.rgb(40, 140, 220))
        imgFile.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, it) }

        compose.setContent {
            PhotoEditorScreen(
                imageFile = imgFile,
                coverMode = false,
                onPickPhoto = {},
                onBack = {},
                onSaved = {},
            )
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                compose.onNodeWithText("Filter").assertExists()
                true
            }.getOrDefault(false)
        }
        compose.onNodeWithText("Sesuaikan").assertExists()
        compose.onNodeWithText("Pangkas").assertExists()
        compose.onNodeWithText("Putar").assertExists()
        compose.onNodeWithText("Teks").assertExists()
        compose.onNodeWithText("Simpan").assertExists()
        compose.onRoot().captureRoboImage("$out/CONCAT_E2E_photo_editor.png")
    }

    @Test
    fun templateGallery() {
        compose.setContent {
            TemplateGalleryScreen(
                saved = emptyList(),
                onUse = {},
                onDelete = {},
                onOpenAutoCut = {},
                onTemplateFromVideo = {},
                onNavigateTab = {},
            )
        }
        compose.onNodeWithText("Vlog harian").assertExists()
        compose.onNodeWithText("Buatanku").assertDoesNotExist()
        compose.onRoot().captureRoboImage("$out/CONCAT_02_template_gallery.png")
        compose.onNodeWithText("Jualan").performClick()
        compose.onNodeWithText("Promo produk").assertExists()
        compose.onNodeWithText("Vlog harian").assertDoesNotExist()
    }

    @Test
    fun pairingLinksAreReadAndOthersRefused() {
        val validPair = "concat://pair?h=192.168.1.50&p=7421&t=0123456789abcdef012345&f=${"a".repeat(64)}"
        val parsed = DesktopPairing.parse(validPair)
        check(parsed?.host == "192.168.1.50" && parsed.port == 7421)
        check(DesktopPairing.parse("https://example.com") == null)
    }

    @Test
    fun exportSheetDirectWithoutTikTok() {
        compose.setContent {
            CapCutCleanExportSheet(
                resolution = "1080P",
                fps = 60,
                exporting = false,
                onSelectRes = {},
                onSelectFps = {},
                onDismiss = {},
                onConfirmExport = {},
            )
        }
        compose.onRoot().captureRoboImage("$out/CONCAT_E2E_export_sheet.png")
    }

    private fun sampleTemplateMeta() = uniffi.concat_mobile.CapCutTemplateMeta(
        id = "7582545467096108293",
        title = "Sample CapCut Template",
        author = "@creator",
        usageText = "1.8M uses",
        ratio = "3:4",
        totalDurationSec = 16.8,
        slotDurations = listOf(8.4, 8.4),
        speedPreset = "Normal",
        beatSync = "",
        effects = emptyList(),
        previewVideoUrl = "",
        segmentCount = 2,
        likeCount = 59_417L,
    )

    @Test
    fun templateDetailScreen() {
        val meta = sampleTemplateMeta()
        compose.setContent {
            CapCutTemplateDetailPlayerScreen(template = meta, onBack = {}, onUseTemplate = {})
        }
        compose.onRoot().captureRoboImage("$out/CONCAT_E2E_template_detail.png")
    }

    @Test
    fun slotPickerScreen() {
        val meta = sampleTemplateMeta()
        val slots = listOf(
            uniffi.concat_mobile.TemplateSlot(index = 1, durationSec = 8.4),
            uniffi.concat_mobile.TemplateSlot(index = 2, durationSec = 8.4),
        )
        compose.setContent {
            CapCutCleanSlotPickerScreen(
                template = meta,
                slots = slots,
                activeSlotCursor = 0,
                onSelectSlotCursor = {},
                onClose = {},
                onPickVideo = {},
                onClearSlot = {},
                onNextStep = {},
            )
        }
        compose.onRoot().captureRoboImage("$out/CONCAT_E2E_slot_picker.png")
    }

    @Test
    fun desktopScreen() {
        val dir = java.io.File.createTempFile("concat_desktop_", "").apply { delete(); mkdirs(); deleteOnExit() }
        val engine = uniffi.concat_mobile.Engine(dir.absolutePath)
        compose.setContent {
            DesktopScreen(engine = engine, onBack = {})
        }
        compose.onNodeWithText("Simpan Proyek ke Download (USB)").assertExists()
        compose.onRoot().captureRoboImage("$out/CONCAT_E2E_desktop_screen.png")
    }
}
