package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProjectLibraryTest {
    private fun folder(name: String) = File(RuntimeEnvironment.getApplication().cacheDir, "library-$name").apply {
        deleteRecursively()
        mkdirs()
    }

    private fun project(dir: File, clipName: String, duration: Double = 3.0): EditProject {
        val media = File(dir, clipName).apply { writeBytes(ByteArray(64) { 1 }) }
        return EditProject(
            clips = listOf(
                ClipView(id = "c-$clipName", name = clipName, lane = 0u, start = 0.0, duration = duration, sourcePath = media.absolutePath),
            ),
            texts = emptyList(),
            effects = emptyList(),
            video = VideoInfo(1080u, 1920u, 30.0),
        )
    }

    @Test
    fun keepsSeveralProjectsNewestFirst() {
        val dir = folder("several")
        ProjectDraftStore.save(dir, project(dir, "pantai.mp4"), "a", now = 1_000L)
        ProjectDraftStore.save(dir, project(dir, "gunung.mp4", 5.0), "b", now = 2_000L)

        val listed = ProjectDraftStore.list(dir)
        assertEquals(listOf("b", "a"), listed.map { it.id })
        assertEquals(listOf("gunung", "pantai"), listed.map { it.name })
        assertEquals(5.0, listed.first().durationSec, 1e-9)
        assertEquals(1, listed.first().clipCount)
        assertEquals("pantai.mp4", ProjectDraftStore.load(dir, "a")!!.clips.single().name)
    }

    @Test
    fun savingWithoutAChangeKeepsTheOrderAndAChangeKeepsTheName() {
        val dir = folder("order")
        val first = project(dir, "satu.mp4")
        ProjectDraftStore.save(dir, first, "a", now = 1_000L)
        ProjectDraftStore.save(dir, project(dir, "dua.mp4"), "b", now = 2_000L)
        ProjectDraftStore.save(dir, ProjectDraftStore.load(dir, "a")!!, "a", now = 3_000L)
        assertEquals(listOf("b", "a"), ProjectDraftStore.list(dir).map { it.id })

        ProjectDraftStore.rename(dir, "a", "  Liburan  ")
        ProjectDraftStore.save(dir, first.copy(effects = listOf("Retro DV")), "a", now = 4_000L)
        val listed = ProjectDraftStore.list(dir)
        assertEquals(listOf("a", "b"), listed.map { it.id })
        assertEquals("Liburan", listed.first().name)
    }

    @Test
    fun duplicateAndDeleteTouchOnlyTheirOwnProject() {
        val dir = folder("copies")
        val original = project(dir, "klip.mp4")
        ProjectDraftStore.save(dir, original, "a", now = 1_000L)
        val copy = ProjectDraftStore.duplicate(dir, "a", now = 2_000L)!!
        assertEquals("klip (salinan)", ProjectDraftStore.list(dir).first { it.id == copy }.name)

        ProjectDraftStore.delete(dir, "a")
        assertNull(ProjectDraftStore.load(dir, "a"))
        assertNotNull(ProjectDraftStore.load(dir, copy))
        assertEquals(true, File(original.clips.single().sourcePath).isFile)
    }

    @Test
    fun theSingleDraftOfEarlierVersionsIsTheFirstProject() {
        val dir = folder("legacy")
        assertEquals(ProjectDraftStore.FIRST_ID, ProjectDraftStore.currentId(dir))
        ProjectDraftStore.save(dir, project(dir, "lama.mp4"))
        assertEquals(true, File(dir, "last_draft.json").isFile)
        assertEquals(listOf(ProjectDraftStore.FIRST_ID), ProjectDraftStore.list(dir).map { it.id })

        ProjectDraftStore.setCurrent(dir, "b")
        assertEquals("b", ProjectDraftStore.currentId(dir))
        assertNull(ProjectDraftStore.load(dir))
    }

    @Test
    fun framingAndBackgroundSurviveARestart() {
        val dir = folder("framing")
        val saved = project(dir, "potong.mp4")
        ProjectDraftStore.save(dir, saved.copy(clips = listOf(saved.clips.single().copy(
            crop = "0.1,0,0.5,1", background = "blur:2", motionX = listOf(0.0 to 0.1, 1.5 to -0.4), motionVolume = listOf(0.5 to 0.0),
        ))), "a")
        val loaded = ProjectDraftStore.load(dir, "a")!!.clips.single()
        assertEquals("0.1,0,0.5,1", loaded.crop)
        assertEquals("blur:2", loaded.background)
        assertEquals(listOf(0.0 to 0.1, 1.5 to -0.4), loaded.motionX)
        assertEquals(listOf(0.5 to 0.0), loaded.motionVolume)
    }

    @Test
    fun aProjectWithoutClipsIsRemoved() {
        val dir = folder("empty")
        val saved = project(dir, "x.mp4")
        ProjectDraftStore.save(dir, saved, "a")
        ProjectDraftStore.save(dir, saved.copy(clips = emptyList()), "a")
        assertEquals(emptyList<ProjectSummary>(), ProjectDraftStore.list(dir))
    }
}
