package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class SfxCatalogTest {
    private val names = listOf("Klik", "Whoosh: Fast 1", "Whoosh: Slow 2", "Pop: Bubble", "Music: Lo-Fi - Rain")

    @Test
    fun soundsAreGroupedByTheirCategory() {
        assertEquals(listOf("Dasar", "Whoosh", "Pop", "Music"), ConcatCatalog.sfxGroups(names).keys.toList())
        assertEquals("Fast 1", ConcatCatalog.sfxTitle("Whoosh: Fast 1"))
        assertEquals("Klik", ConcatCatalog.sfxTitle("Klik"))
    }

    @Test
    fun aSearchLooksThroughEveryCategory() {
        assertEquals(listOf("Whoosh: Fast 1", "Whoosh: Slow 2"), ConcatCatalog.findSfx("Whoosh", "", names))
        assertEquals(listOf("Music: Lo-Fi - Rain"), ConcatCatalog.findSfx("Pop", "rain", names))
        assertEquals(emptyList<String>(), ConcatCatalog.findSfx("Tidak ada", "", names))
    }
}
