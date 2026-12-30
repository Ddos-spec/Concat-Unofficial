// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/** Robolectric because the answers are read with Android's JSONObject. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenLibraryTest {
    @Test fun onlyLicencesThatAllowSellingAndChangingAreKept() {
        assertEquals("CC0", OpenLibrary.archiveLicense("http://creativecommons.org/publicdomain/zero/1.0/"))
        assertEquals("CC BY 4.0", OpenLibrary.archiveLicense("https://creativecommons.org/licenses/by/4.0/"))
        for (barred in listOf("by-nc", "by-sa", "by-nd", "by-nc-sa")) {
            assertNull(OpenLibrary.archiveLicense("https://creativecommons.org/licenses/$barred/4.0/"))
        }
        assertEquals("CC BY 3.0", OpenLibrary.commonsLicense("CC BY 3.0"))
        assertNull(OpenLibrary.commonsLicense("CC BY-SA 4.0"))
        assertNull(OpenLibrary.commonsLicense(""))
    }

    @Test fun musicAnswersBecomeTracksAndAFileIsChosen() {
        val tracks = OpenLibrary.parseMusic(
            """{"response":{"docs":[
                {"identifier":"a","title":"Calm","creator":["X","Y"],"licenseurl":"https://creativecommons.org/licenses/by/4.0/"},
                {"identifier":"b","title":"No","licenseurl":"https://creativecommons.org/licenses/by-nc/4.0/"}]}}""",
        )
        assertEquals(listOf("a"), tracks.map { it.id })
        assertEquals("X, Y", tracks.single().creator)
        val url = OpenLibrary.archiveFile(
            "a",
            """{"files":[{"name":"cover.jpg","size":"10"},{"name":"disc 1/song one.mp3","size":"2048"}]}""",
        )
        assertEquals("https://archive.org/download/a/disc%201/song%20one.mp3", url)
        assertNull(OpenLibrary.archiveFile("a", """{"files":[{"name":"huge.mp3","size":"99999999999"}]}"""))
    }

    @Test fun soundAnswersDropSharedAlikeAndUnplayableFiles() {
        fun page(index: Int, name: String, license: String) =
            """"$index":{"index":$index,"title":"File:$name","imageinfo":[{"url":"https://upload.example/$name?x=1",
                "descriptionurl":"https://commons.example/$name","size":100,"extmetadata":{
                "LicenseShortName":{"value":"$license"},"Artist":{"value":"<a href=\"x\">Ann</a>"}}}]}"""
        val tracks = OpenLibrary.parseSounds(
            """{"query":{"pages":{${page(2, "Clap.ogg", "CC0")},${page(1, "Bell.wav", "CC BY 4.0")},
                ${page(3, "Drum.ogg", "CC BY-SA 4.0")},${page(4, "Tune.mid", "CC0")}}}}""",
        )
        assertEquals(listOf("Bell", "Clap"), tracks.map { it.title })
        assertEquals("\"Bell\" oleh Ann - CC BY 4.0 - https://commons.example/Bell.wav", tracks.first().credit)
    }

    @Test fun anErrorAnswerIsNotAnEmptyResult() {
        val failed = runCatching { OpenLibrary.parseSounds("""{"error":{"info":"Search is busy"}}""") }
        assertEquals("Search is busy", failed.exceptionOrNull()?.message)
    }

    @Test fun theFallbackLookupAsksForTitlesStartingWithTheWords() {
        val url = OpenLibrary.soundPrefixUrl("door bell!")
        assertTrue(url, "generator=prefixsearch" in url && url.endsWith("gpssearch=door%20bell"))
        assertTrue("title%3A%28door%20bell%29" in OpenLibrary.soundTitleUrl("door bell"))
    }

    @Test fun creditsComeFromTheNotesBesideTheFiles() {
        val folder = Files.createTempDirectory("credits").toFile()
        val song = File(folder, "song.mp3")
        File(song.path + ".credit").writeText("\"Song\" oleh X")
        assertEquals(listOf("\"Song\" oleh X"), OpenLibrary.credits(listOf(song.path, song.path, "/gone.mp3")))
        folder.deleteRecursively()
    }
}
