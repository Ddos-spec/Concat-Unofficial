package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.Lanes
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LanesTest {
    private val project = EditProject(
        clips = listOf(
            ClipView("a", "a", 0u, 0.0, 4.0, "a.mp4", sourceDuration = 4.0),
            ClipView("o", "o", 1u, 1.0, 2.0, "o.mp4", sourceDuration = 2.0),
        ),
        texts = listOf(TextOverlayItem("t", "Halo", "Bold", 0.0, 2.0)),
        effects = emptyList(),
        video = VideoInfo(720u, 1280u, 30.0),
        audios = listOf(AudioItem("s", "s.wav", 0.0, 3.0, 0.0, 1.0, 0.0, 0.0)),
    )

    private fun flagged(vararg flags: String) = project.copy(laneFlags = flags.toSet())

    @Test
    fun hidingAndMutingReachThePicturePreviewAndExportRead() {
        val seen = EditOps.rendered(flagged("overlay:hide", "text:hide", "main:mute", "audio:mute"))
        assertEquals(0.0, seen.clips.single { it.id == "o" }.opacity, 1e-9)
        assertEquals(1.0, seen.clips.single { it.id == "a" }.opacity, 1e-9)
        assertEquals(0.0, seen.clips.single { it.id == "a" }.volume, 1e-9)
        assertTrue(seen.texts.isEmpty())
        assertEquals(0.0, seen.audios.single().volume, 1e-9)
    }

    @Test
    fun aLockedRowRefusesChangesButTakesNewThings() {
        val locked = flagged("main:lock")
        val moved = locked.copy(clips = locked.clips.map { if (it.id == "a") it.copy(duration = 3.0) else it })
        assertTrue(Lanes.breaksLock(locked, moved))
        assertTrue(Lanes.breaksLock(locked, locked.copy(clips = locked.clips.filter { it.id != "a" })))
        val added = locked.copy(clips = locked.clips + ClipView("b", "b", 0u, 4.0, 1.0, "b.mp4"))
        assertFalse(Lanes.breaksLock(locked, added))
        // The overlay row is not locked, and unlocking is always possible.
        assertFalse(Lanes.breaksLock(locked, locked.copy(clips = locked.clips.filter { it.id != "o" })))
        assertFalse(Lanes.breaksLock(locked, Lanes.toggle(locked, Lanes.MAIN, Lanes.LOCK)))
    }

    @Test
    fun theTrackHeadsAreSaved() {
        val folder = File(System.getProperty("java.io.tmpdir"), "cipcit-lanes-${System.nanoTime()}").apply { mkdirs() }
        val media = File(folder, "a.mp4").apply { writeText("x") }.absolutePath
        val kept = flagged("main:lock", "audio:mute")
            .copy(clips = listOf(ClipView("a", "a", 0u, 0.0, 4.0, media)), texts = emptyList(), audios = emptyList())
        ProjectDraftStore.save(folder, kept, "lanes")
        assertEquals(kept.laneFlags, ProjectDraftStore.load(folder, "lanes")?.laneFlags)
    }
}
