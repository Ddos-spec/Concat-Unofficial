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

    private fun feed(connected: Boolean, loading: Boolean, error: String?, items: List<CapCutFeedItem>) {
        compose.setContent {
            CapCutCleanTemplateFeedScreen(
                categories = if (connected) listOf(
                    CapCutFeedCategory("editors-pick", "Trending templates"),
                    CapCutFeedCategory("social", "Social"),
                ) else emptyList(),
                items = items,
                selectedTag = "editors-pick",
                onSelectTag = {},
                connected = connected,
                loading = loading,
                errorText = error,
                hasMore = false,
                searchQuery = "",
                onSearchChange = {},
                onResolveLinkOrSearch = {},
                onConnect = {},
                onLoadMore = {},
                onOpenAutoCut = {},
                onSelectItem = {},
                onNavigateTab = {},
            )
        }
    }

    @Test
    fun templateTabsOfferBothSearches() {
        var picked = ""
        compose.setContent { TemplateTabs(TAB_CAPCUT) { picked = it } }
        compose.onNodeWithText("CapCut").assertExists()
        compose.onNodeWithText("Templat CipCit").performClick()
        assertEquals(TAB_OWN, picked)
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
    fun templateFeedDisconnected() {
        feed(connected = false, loading = false, error = null, items = emptyList())
        compose.onRoot().captureRoboImage("$out/CONCAT_02_template_disconnected.png")
    }

    @Test
    fun templateFeedLoading() {
        feed(connected = false, loading = true, error = null, items = emptyList())
        compose.onRoot().captureRoboImage("$out/CONCAT_02_template_loading.png")
    }

    @Test
    fun templateFeedParsesCounts() {
        check(formatCount(1_823_550) == "1.8M")
        check(formatCount(164_300) == "164.3K")
        check(formatCount(908) == "908")
        check(formatCount(2_000_000) == "2M")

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

    @Test
    fun templateFilterMatchesAcrossKeywordsAndSlugs() {
        val sample = listOf(
            CapCutFeedItem(
                id = "1",
                title = "Speed Velocity Jedag Jedug",
                useCount = 1200,
                likeCount = 50,
                durationMs = 8000,
                coverUrl = "https://capcut.com/c1.jpg",
                templateUrl = "https://www.capcut.com/template-detail/1",
                videoUrl = "",
                clips = 3,
                ratio = "9:16",
            ),
            CapCutFeedItem(
                id = "2",
                title = "Happy Birthday Aesthetic",
                useCount = 900,
                likeCount = 30,
                durationMs = 6000,
                coverUrl = "https://capcut.com/c2.jpg",
                templateUrl = "https://www.capcut.com/template/birthday/2",
                videoUrl = "",
                clips = 2,
                ratio = "16:9",
            ),
        )
        val matchedTitle = CapCutFeedClient.filterItems("velocity", sample)
        org.junit.Assert.assertEquals(listOf("1"), matchedTitle.map { it.id })

        val matchedMulti = CapCutFeedClient.filterItems("happy aesthetic", sample)
        org.junit.Assert.assertEquals(listOf("2"), matchedMulti.map { it.id })

        val matchedSlug = CapCutFeedClient.filterItems("birthday", sample)
        org.junit.Assert.assertEquals(listOf("2"), matchedSlug.map { it.id })
    }
}
