package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsTest {
    /** Twelve sentences of five seconds, the seventh a question said fast and loud. */
    private val cues = (0 until 12).map { i ->
        val text = if (i == 6) "kenapa video pendek bisa ramai sekali di mana mana hari ini?" else "ini kalimat biasa."
        Spoken(i * 5.0, i * 5.0 + 4.8, text)
    }
    private val loud = FloatArray(120) { if (it in 60 until 70) 0.6f else 0.2f }

    @Test
    fun theLoudQuestionIsPickedAndPartsDoNotOverlap() {
        val found = Shorts.pick(60.0, cues, loud, 15.0, 3)
        assertEquals(3, found.size)
        assertTrue(found.any { it.from <= 30.0 && it.to >= 34.0 })
        assertTrue(found.zipWithNext().all { (a, b) -> a.to <= b.from })
        assertTrue(found.all { it.to - it.from in 10.5..19.5 })
        // Parts start and end where sentences do.
        assertTrue(found.all { part -> cues.any { it.from == part.from } && cues.any { it.to == part.to } })
    }

    @Test
    fun withoutSpeechTheLoudestStretchWins() {
        val found = Shorts.pick(60.0, emptyList(), loud, 15.0, 1).single()
        assertTrue(found.from <= 30.0 && found.to >= 35.0)
        assertThrows(IllegalArgumentException::class.java) { Shorts.pick(5.0, emptyList(), loud, 15.0, 1) }
    }

    @Test
    fun aCutHoldsThatPartOfTheSourceWithItsWords() {
        val clip = ClipView("a", "a", 0u, 10.0, 60.0, "a.mp4", sourceOffset = 2.0, sourceDuration = 70.0)
        val project = EditProject(listOf(clip), emptyList(), emptyList(), VideoInfo(1920u, 1080u, 30.0))
        val cut = Shorts.cut(project, clip, 30.0, 45.0, cues, captions = true, upright = true)
        val part = cut.clips.single()
        assertEquals(0.0, part.start, 1e-6)
        assertEquals(15.0, part.duration, 1e-6)
        assertEquals(32.0, part.sourceOffset, 1e-6)
        assertEquals(1080u, cut.video.width)
        assertEquals(3, cut.texts.size)
        assertEquals(0.0, cut.texts.first().startSec, 1e-6)

        val added = Timelines.append(project, listOf("Pendek 1" to cut, "Pendek 2" to cut))
        assertEquals(listOf("Linimasa 1", "Pendek 1", "Pendek 2"), Timelines.entries(added).map { it.name })
        assertEquals(listOf(clip), added.clips)
    }
}
