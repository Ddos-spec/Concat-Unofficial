package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.TextOverlayItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SrtTest {
    @Test
    fun readsWindowsFilesWithMarkupAndTwoLineSubtitles() {
        val lines = Srt.parse(
            "\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>Halo</i>\r\nsemua\r\n\r\n" +
                "2\r\n00:01:00.25 --> 00:01:02.000\r\n{\\an8}Dadah\r\n\r\n3\r\n00:00:05,000 --> 00:00:04,000\r\nterbalik\r\n",
        )
        assertEquals(listOf("Halo\nsemua", "Dadah"), lines.map { it.text })
        assertEquals(1.5, lines[0].start, 1e-9)
        assertEquals(3.0, lines[0].end, 1e-9)
        assertEquals(60.25, lines[1].start, 1e-9)
        assertTrue(Srt.parse("bukan subtitle").isEmpty())
    }

    @Test
    fun writtenFilesReadBackInTimeOrder() {
        val texts = listOf(
            TextOverlayItem(id = "b", text = "kedua", stylePreset = "Bold", startSec = 3661.0, durationSec = 1.0),
            TextOverlayItem(id = "a", text = "pertama\n\nbaris", stylePreset = "Bold", startSec = 0.5, durationSec = 2.0),
        )
        val file = Srt.write(texts)
        assertTrue(file.startsWith("1\n00:00:00,500 --> 00:00:02,500\npertama\nbaris\n\n2\n01:01:01,000"))
        assertEquals(listOf("pertama\nbaris", "kedua"), Srt.parse(file).map { it.text })
    }
}
