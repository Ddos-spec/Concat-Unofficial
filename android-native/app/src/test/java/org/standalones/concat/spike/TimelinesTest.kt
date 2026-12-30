package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.Timelines
import uniffi.concat_mobile.TransitionCut
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimelinesTest {
    private val folder = File(System.getProperty("java.io.tmpdir"), "cipcit-timelines-${System.nanoTime()}").apply { mkdirs() }

    private fun media(name: String) = File(folder, name).apply { if (!isFile) writeText("x") }.absolutePath

    private fun clip(id: String, start: Double, duration: Double) =
        ClipView(id, id, 0u, start, duration, media("$id.mp4"), sourceDuration = duration)

    private fun three() = EditProject(
        clips = listOf(clip("a", 0.0, 4.0), clip("b", 4.0, 4.0), clip("c", 8.0, 2.0)),
        texts = emptyList(),
        effects = emptyList(),
        video = VideoInfo(720u, 1280u, 30.0),
        transitions = listOf(
            TransitionCut("inner", 4.0, 0.5, "a", "b"),
            TransitionCut("outer", 8.0, 0.5, "b", "c"),
        ),
    )

    @Test
    fun aCompoundClipStandsWhereItsClipsStoodAndComesApartAgain() {
        val render = media("render.mp4")
        val inside = Timelines.contents(three(), setOf("a", "b"))
        assertEquals(8.0, TimelineOps.duration(inside.clips), 1e-6)
        assertEquals(listOf("inner"), inside.transitions.map { it.id })

        val grouped = Timelines.compound(three(), setOf("a", "b"), render)
        val compound = grouped.clips.first()
        assertEquals(listOf(render, media("c.mp4")), grouped.clips.map { it.sourcePath })
        assertEquals(8.0, compound.duration, 1e-6)
        assertEquals(10.0, TimelineOps.duration(grouped.clips), 1e-6)
        assertEquals(compound.id, grouped.transitions.single().outgoingId)
        // The switcher does not list what only the clip leads to.
        assertEquals(1, Timelines.entries(grouped).size)

        val apart = Timelines.uncompound(grouped, compound.id)
        assertEquals(listOf("a", "b", "c"), apart.clips.map { it.id })
        assertEquals(listOf(0.0, 4.0, 8.0), apart.clips.map { it.start })
        assertEquals(setOf("a" to "b", "b" to "c"), apart.transitions.map { it.outgoingId to it.incomingId }.toSet())
        assertTrue(apart.timelines.isEmpty())
    }

    @Test
    fun onlyNeighboursCanBeGrouped() {
        assertThrows(IllegalArgumentException::class.java) { Timelines.contents(three(), setOf("a", "c")) }
    }

    @Test
    fun aTrimmedCompoundGivesBackOnlyWhatItShows() {
        val grouped = Timelines.compound(three(), setOf("a", "b"), media("render.mp4"))
        val trimmed = grouped.copy(
            clips = grouped.clips.mapIndexed { i, it -> if (i == 0) it.copy(sourceOffset = 1.0, duration = 5.0) else it },
        )
        val apart = Timelines.uncompound(trimmed, trimmed.clips.first().id)
        assertEquals(3.0, apart.clips[0].duration, 1e-6)
        assertEquals(1.0, apart.clips[0].sourceOffset, 1e-6)
        assertEquals(2.0, apart.clips[1].duration, 1e-6)
    }

    @Test
    fun closingAnEditedCompoundGivesItsClipTheNewPicture() {
        val grouped = Timelines.compound(three(), setOf("a", "b"), media("render.mp4"))
        val open = Timelines.openCompound(grouped, grouped.clips.first().id)
        assertEquals(listOf("a", "b"), open.clips.map { it.id })
        val shorter = TimelineOps.removeClips(open, setOf("b"))

        val closed = Timelines.closeCompound(shorter, media("render2.mp4"))
        assertEquals("", closed.openRender)
        assertEquals(media("render2.mp4"), closed.clips.first().sourcePath)
        assertEquals(4.0, closed.clips.first().duration, 1e-6)
        assertEquals(4.0, closed.clips[1].start, 1e-6)
        assertEquals(media("render2.mp4"), closed.timelines.single().render)
    }

    @Test
    fun timelinesAreAddedSwitchedAndRemoved() {
        val second = Timelines.add(three())
        assertTrue(second.clips.isEmpty())
        assertEquals(listOf("Linimasa 1", "Linimasa 2"), Timelines.entries(second).map { it.name })
        val back = Timelines.open(second, Timelines.FIRST)
        assertEquals(3, back.clips.size)
        val copy = Timelines.duplicate(back)
        assertEquals(3, copy.clips.size)
        assertEquals(3, Timelines.entries(copy).size)
        assertEquals(2, Timelines.entries(Timelines.removeOpen(copy)).size)
    }

    @Test
    fun aProjectKeepsItsTimelinesOnDisk() {
        val render = media("render.mp4")
        val project = Timelines.add(Timelines.compound(three(), setOf("a", "b"), render))
        ProjectDraftStore.save(folder, project, "tl")
        val loaded = requireNotNull(ProjectDraftStore.load(folder, "tl"))
        assertTrue(loaded.clips.isEmpty())
        assertEquals(project.timelineId, loaded.timelineId)
        assertEquals(2, loaded.timelines.size)
        assertEquals(listOf(render), loaded.timelines.filter { it.render.isNotEmpty() }.map { it.render })
        // The open timeline is empty, and the list still shows the project by another one.
        assertEquals(2, ProjectDraftStore.list(folder).single { it.id == "tl" }.clipCount)
        // A file a compound timeline needs is reported as missing too.
        File(media("a.mp4")).delete()
        assertEquals(listOf(File(folder, "a.mp4").absolutePath), ProjectDraftStore.missing(folder, "tl"))
    }
}
