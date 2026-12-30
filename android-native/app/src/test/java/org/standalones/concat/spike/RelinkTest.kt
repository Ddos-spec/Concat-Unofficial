package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelinkTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aMovedFileIsNamedAndCanBePointedAtAgain() {
        val dir = folder.root
        val old = File(dir, "old.mp4").apply { writeText("x") }
        val project = EditProject(
            listOf(ClipView("c1", "c1", 0u, 0.0, 2.0, old.absolutePath)),
            emptyList(),
            emptyList(),
            VideoInfo(100u, 100u, 30.0),
        )
        ProjectDraftStore.save(dir, project, "p1", 1L)
        assertEquals(emptyList<String>(), ProjectDraftStore.missing(dir, "p1"))
        val moved = File(dir, "new.mp4")
        old.renameTo(moved)
        assertEquals(listOf(old.absolutePath), ProjectDraftStore.missing(dir, "p1"))
        ProjectDraftStore.relink(dir, "p1", old.absolutePath, moved.absolutePath)
        assertEquals(emptyList<String>(), ProjectDraftStore.missing(dir, "p1"))
        assertEquals(moved.absolutePath, ProjectDraftStore.load(dir, "p1")!!.clips.single().sourcePath)
    }
}
