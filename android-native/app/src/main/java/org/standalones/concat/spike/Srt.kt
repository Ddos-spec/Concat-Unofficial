package org.standalones.concat.spike

import java.util.Locale
import kotlin.math.roundToLong
import uniffi.concat_mobile.CaptionLine
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.stickerPlacement
import uniffi.concat_mobile.isAdjust

/** SubRip subtitle files. Times here are timeline seconds. */
internal object Srt {
    private val timing = Regex("""(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})\s*-->\s*(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")
    private val markup = Regex("""</?[a-zA-Z][^>]*>|\{\\[^}]*\}""")

    fun parse(file: String): List<CaptionLine> {
        val lines = file.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val found = ArrayList<CaptionLine>()
        var i = 0
        while (i < lines.size) {
            val match = timing.find(lines[i++]) ?: continue
            val parts = match.groupValues.drop(1)
            fun seconds(at: Int): Double =
                parts[at].toLong() * 3600.0 + parts[at + 1].toInt() * 60.0 + parts[at + 2].toInt() +
                    parts[at + 3].padEnd(3, '0').toInt() / 1000.0
            val text = ArrayList<String>()
            while (i < lines.size && lines[i].isNotBlank() && !timing.containsMatchIn(lines[i])) {
                text.add(lines[i++].replace(markup, "").trim())
            }
            val words = text.filter { it.isNotEmpty() }.joinToString("\n")
            val start = seconds(0)
            val end = seconds(4)
            if (words.isNotEmpty() && end > start) found.add(CaptionLine(start, end, words))
        }
        return found
    }

    /** Titles and captions as a subtitle file, in time order. Stickers carry no words. */
    fun write(texts: List<TextOverlayItem>): String = buildString {
        texts.filter { it.stickerPlacement == null && it.text.isNotBlank() && !it.isAdjust }
            .sortedBy { it.startSec }
            .forEachIndexed { index, item ->
                append(index + 1).append('\n')
                append(stamp(item.startSec)).append(" --> ").append(stamp(item.startSec + item.durationSec)).append('\n')
                // A blank line would end the subtitle early.
                append(item.text.lines().filter { it.isNotBlank() }.joinToString("\n")).append("\n\n")
            }
    }

    private fun stamp(seconds: Double): String {
        val ms = (seconds.coerceAtLeast(0.0) * 1000.0).roundToLong()
        return "%02d:%02d:%02d,%03d".format(Locale.US, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    }
}
