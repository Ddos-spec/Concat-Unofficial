package org.standalones.concat.spike

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProjectPackageTest {
    @Test fun filesComeBackByteForByte() {
        val out = ByteArrayOutputStream()
        val small = byteArrayOf(1, 2, 3)
        val exact = ByteArray(1024) { it.toByte() }
        Tar.add(out, "concat.json", small)
        Tar.add(out, "media/0-a.mp4", exact)
        Tar.end(out)
        val read = LinkedHashMap<String, ByteArray>()
        Tar.read(ByteArrayInputStream(out.toByteArray())) { name, data -> read[name] = data.readBytes() }
        assertEquals(listOf("concat.json", "media/0-a.mp4"), read.keys.toList())
        assertArrayEquals(small, read["concat.json"])
        assertArrayEquals(exact, read["media/0-a.mp4"])
    }

    /** A file from the desktop has no phone draft: its document alone has to do. */
    @Test fun aDesktopProjectOpensWithItsTracks() {
        val document = """
            {"concat":"0.2.8","version":1,"name":"Dari desktop",
             "media":[{"id":"m1","path":"media/0-a.jpg","duration":0},{"id":"m2","path":"media/1-b.mp3","duration":9}],
             "tracks":[{"id":"v1"},{"id":"a1"},{"id":"t1"}],
             "clips":[
               {"id":"c2","trackId":"v1","mediaId":"m1","kind":"image","start":5,"duration":2},
               {"id":"c1","trackId":"v1","mediaId":"m1","kind":"image","start":0,"duration":3},
               {"id":"a","trackId":"a1","mediaId":"m2","kind":"audio","start":1,"duration":4,"sourceStart":2},
               {"id":"x","trackId":"t1","mediaId":"","kind":"text","start":1,"duration":2,
                "text":{"content":"Halo","color":"#FF0000"}}],
             "video":{"width":1920,"height":1080,"rateNum":30000,"rateDen":1001}}
        """.trimIndent()
        val out = ByteArrayOutputStream()
        Tar.add(out, "concat.json", document.toByteArray())
        Tar.add(out, "media/0-a.jpg", byteArrayOf(1))
        Tar.add(out, "media/1-b.mp3", byteArrayOf(2))
        // A path that climbs out is not one of ours and is left alone.
        Tar.add(out, "../evil", byteArrayOf(3))
        Tar.end(out)
        val dir = File(System.getProperty("java.io.tmpdir"), "pkg-${System.nanoTime()}").apply { mkdirs() }
        val (project, name) = ProjectPackage.import(ByteArrayInputStream(out.toByteArray()), dir)
        assertEquals("Dari desktop", name)
        assertEquals(listOf("desk_c1", "desk_c2"), project.clips.map { it.id })
        assertEquals(3.0, project.clips[1].start, 1e-9)
        assertEquals(2.0, project.audios.single().sourceOffset, 1e-9)
        assertEquals("Halo", project.texts.single().text)
        assertEquals(0xFFFF0000.toInt(), project.texts.single().colorArgb)
        assertEquals(1920u, project.video.width)
        assertEquals(2, File(dir, "media").listFiles()!!.size)
        dir.deleteRecursively()
    }
}
