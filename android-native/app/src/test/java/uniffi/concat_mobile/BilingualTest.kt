package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class BilingualTest {
    private val project = EditProject(
        emptyList(),
        listOf(TextOverlayItem("a", "Selamat pagi", "Bold", 0.0, 2.0)),
        emptyList(),
        VideoInfo(100u, 100u, 30.0),
    )

    @Test fun theTranslationGoesUnderTheWordsAndComesOffAgain() {
        val both = Bilingual.added(project, mapOf("a" to "Good morning"))
        assertEquals("Selamat pagi\nGood morning", both.texts[0].text)
        // Translating again starts from the original words, not from both lines.
        assertEquals(mapOf("a" to "Selamat pagi"), Bilingual.sources(both))
        assertEquals("Selamat pagi\nBonjour", Bilingual.added(both, mapOf("a" to "Bonjour")).texts[0].text)
        assertEquals("Selamat pagi", Bilingual.removed(both).texts[0].text)
    }
}
