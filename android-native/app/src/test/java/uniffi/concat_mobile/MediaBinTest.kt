package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaBinTest {
    private val video = BinItem("/m/b.mp4", "b.mp4", BinItem.Kind.VIDEO, 1L, 10.0)
    private val song = BinItem("/m/a.mp3", "a.mp3", BinItem.Kind.AUDIO, 2L, 30.0)
    private val project = EditProject(
        listOf(ClipView("one", "one", 0u, 0.0, 4.0, "1.mp4"), ClipView("two", "two", 0u, 4.0, 4.0, "2.mp4")),
        emptyList(),
        emptyList(),
        VideoInfo(100u, 100u, 30.0),
    )

    @Test fun theListFiltersAndSorts() {
        val all = listOf(video, song)
        assertEquals(listOf(song, video), MediaBin.shown(all, null, MediaBin.Sort.NEWEST))
        assertEquals(listOf(song, video), MediaBin.shown(all, null, MediaBin.Sort.NAME))
        assertEquals(listOf(video), MediaBin.shown(all, BinItem.Kind.VIDEO, MediaBin.Sort.LENGTH))
        assertEquals(BinItem.Kind.AUDIO, MediaBin.kindOf("x/y.M4A"))
        assertEquals(BinItem.Kind.PHOTO, MediaBin.kindOf("x/y.jpg"))
    }

    @Test fun aMarkedStretchLandsBesideTheClipUnderThePlayhead() {
        val placed = MediaBin.place(project, video, 2.0, 5.0, 3.5)
        assertEquals(listOf("one", "bin_3", "two"), placed.clips.map { it.id })
        assertEquals(4.0, placed.clips[1].start, 1e-9)
        assertEquals(3.0, placed.clips[1].duration, 1e-9)
        assertEquals(2.0, placed.clips[1].sourceOffset, 1e-9)
        assertEquals(7.0, placed.clips[2].start, 1e-9)
        val sound = MediaBin.place(project, song, 5.0, 9.0, 1.0).audios.single()
        assertEquals(5.0, sound.sourceOffset, 1e-9)
        assertEquals(4.0, sound.duration, 1e-9)
        assertEquals(1.0, sound.start, 1e-9)
    }
}
