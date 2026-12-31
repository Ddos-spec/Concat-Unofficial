package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.TransitionCut

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TemplateGalleryTest {
    private val saved = listOf(SavedTemplate("milik1", "Liburan Bali", listOf(2.0, 3.0)))

    @Test fun theUsersTemplatesComeFirstUnderTheirOwnCategory() {
        val all = galleryTemplates(saved)
        assertEquals("milik1", all.first().template.id)
        assertEquals(OwnTemplates.all.size + 1, all.size)
        assertEquals(listOf("Semua", "Buatanku"), galleryCategories(all).take(2))
        assertTrue(galleryCategories(all).containsAll(listOf("Cerita", "Jualan", "Aksi", "Momen")))
    }

    @Test fun theSearchLooksAtNamesAndTitlesWithinACategory() {
        val all = galleryTemplates(saved)
        assertEquals(listOf("milik1"), filterTemplates(all, "Semua", " bali ").map { it.template.id })
        assertEquals(listOf("Jalan-jalan"), filterTemplates(all, "Semua", "sampai jumpa").map { it.template.name })
        assertEquals(emptyList<GalleryTemplate>(), filterTemplates(all, "Aksi", "bali"))
        assertTrue(filterTemplates(all, "Jualan", "").all { it.category == "Jualan" })
    }

    @Test fun thePreviewMixesTwoSlotsAroundACutAndStartsOver() {
        val slots = listOf(2.0, 2.0)
        val cuts = listOf(TransitionCut("t", 2.0, 0.5, "a", "b", "wipe"))
        assertEquals(TemplateFrame(0, 0, 1f, ""), templateFrame(slots, cuts, 1.0))
        assertEquals(TemplateFrame(1, 0, 0.5f, "wipe"), templateFrame(slots, cuts, 2.0))
        assertEquals(TemplateFrame(1, 1, 1f, ""), templateFrame(slots, cuts, 3.0))
        assertEquals(TemplateFrame(0, 0, 1f, ""), templateFrame(slots, cuts, 5.0))
    }
}
