package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProjectTemplatesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name).apply { writeText("x") }

    @Test fun newMediaTakesTheSlotsAndTheTimingStays() {
        val dir = folder.root
        val first = file("one.mp4")
        val second = file("two.mp4")
        val project = EditProject(
            listOf(
                ClipView("a", "a", 0u, 0.0, 2.0, first.absolutePath, filterName = "Mono"),
                ClipView("b", "b", 0u, 2.0, 4.0, second.absolutePath),
            ),
            listOf(TextOverlayItem(id = "t", text = "Judul", stylePreset = "Bold", startSec = 0.0, durationSec = 2.0)),
            emptyList(),
            VideoInfo(720u, 1280u, 30.0),
        )
        TemplateStore.save(dir, "Liburan", project, "tpl1")
        // The media the template was made from may be gone by the time it is used.
        first.delete()
        second.delete()
        val listed = TemplateStore.list(dir).single()
        assertEquals("Liburan", listed.name)
        assertEquals(listOf(2.0, 4.0), listed.slots)

        val long = file("long.mp4")
        val short = file("short.mp4")
        val filled = TemplateStore.fill(
            dir, "tpl1",
            listOf(SlotMedia(long.absolutePath, "long.mp4", 30.0), SlotMedia(short.absolutePath, "short.mp4", 2.0)),
        )
        val (a, b) = filled.clips.sortedBy { it.start }
        assertEquals(long.absolutePath, a.sourcePath)
        assertEquals("Mono", a.filterName)
        assertEquals(1.0, a.playbackRate, 1e-9)
        // Two seconds of video in a four second slot plays at half speed.
        assertEquals(short.absolutePath, b.sourcePath)
        assertEquals(4.0, b.duration, 1e-9)
        assertEquals(0.5, b.playbackRate, 1e-9)
        assertEquals("Judul", filled.texts.single().text)

        TemplateStore.delete(dir, "tpl1")
        assertTrue(TemplateStore.list(dir).isEmpty())
    }
}
