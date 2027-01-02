package org.standalones.concat.spike

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The sound side of dubbing: which words are spoken as one sentence, how fast a sentence has to be
 * read to fit its place, and the one track the spoken sentences are laid out on.
 */
internal object Dubbing {
    /** Faster than this a phone's voice is hard to follow. */
    const val MAX_RATE = 1.8

    data class Sentence(val start: Double, val end: Double, val text: String)

    class Pcm(val rate: Int, val samples: ShortArray) {
        val seconds: Double get() = samples.size.toDouble() / rate
    }

    /** [late] counts the sentences that had to start noticeably after their time. */
    class Track(val sound: Pcm, val late: Int)

    /** Cues joined into sentences, so that each is translated and spoken as one. */
    fun sentences(cues: List<LocalWhisper.Cue>): List<Sentence> {
        val out = ArrayList<Sentence>()
        for (cue in cues) {
            val text = cue.text.trim()
            // Whisper writes noises as [Music] or (applause).
            val noise = (text.startsWith("[") && text.endsWith("]")) || (text.startsWith("(") && text.endsWith(")"))
            if (text.isEmpty() || noise) continue
            val last = out.lastOrNull()
            val carriesOn = last != null && cue.startSeconds - last.end < 0.5 &&
                last.text.last() !in ".?!。？！" && cue.endSeconds - last.start <= 12.0
            if (last != null && carriesOn) {
                out[out.lastIndex] = Sentence(last.start, cue.endSeconds, "${last.text} $text")
            } else {
                out.add(Sentence(cue.startSeconds, cue.endSeconds, text))
            }
        }
        return out
    }

    /** How much faster than usual a line that takes [spoken] seconds is read to fit [slot]. */
    fun rate(spoken: Double, slot: Double): Float =
        if (slot <= 0.0) MAX_RATE.toFloat() else (spoken / slot).coerceIn(1.0, MAX_RATE).toFloat()

    /** Each line at its time, or right after the one before it when that one is still speaking. */
    fun track(lines: List<Pair<Double, Pcm>>): Track {
        require(lines.isNotEmpty()) { "Tidak ada kalimat untuk diucapkan." }
        val rate = lines.first().second.rate
        require(lines.all { it.second.rate == rate }) { "Mesin suara memberi format yang berubah-ubah." }
        var end = 0
        var late = 0
        val places = lines.map { (start, sound) ->
            val wanted = (start * rate).roundToInt().coerceAtLeast(0)
            val at = max(wanted, end)
            if (at - wanted > rate / 2) late++
            end = at + sound.samples.size
            at
        }
        val samples = ShortArray(end)
        lines.forEachIndexed { i, (_, sound) -> sound.samples.copyInto(samples, places[i]) }
        return Track(Pcm(rate, samples), late)
    }

    /** A 16-bit PCM WAV file, mixed down to one channel. */
    fun readWav(file: File): Pcm {
        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int) = String(ByteArray(4) { bytes.get(at + it) }, Charsets.US_ASCII)
        require(bytes.capacity() > 44 && tag(0) == "RIFF" && tag(8) == "WAVE") { "Suara dari mesin ponsel tidak terbaca." }
        var at = 12
        var channels = 0
        var rate = 0
        var bits = 0
        while (at + 8 <= bytes.capacity()) {
            val name = tag(at)
            val declared = bytes.getInt(at + 4)
            val body = at + 8
            if (name == "fmt ") {
                channels = bytes.getShort(body + 2).toInt()
                rate = bytes.getInt(body + 4)
                bits = bytes.getShort(body + 14).toInt()
            } else if (name == "data") {
                require(bits == 16 && channels in 1..2 && rate > 0) { "Format suara mesin ponsel belum didukung." }
                // An engine that streams may leave the size unset.
                val size = if (declared <= 0 || declared > bytes.capacity() - body) bytes.capacity() - body else declared
                val frames = size / (2 * channels)
                val samples = ShortArray(frames) { i ->
                    var sum = 0
                    for (c in 0 until channels) sum += bytes.getShort(body + (i * channels + c) * 2)
                    (sum / channels).toShort()
                }
                return Pcm(rate, samples)
            }
            require(declared >= 0) { "Suara dari mesin ponsel tidak terbaca." }
            at = body + declared + (declared and 1)
        }
        error("Suara dari mesin ponsel kosong.")
    }

    fun writeWav(file: File, sound: Pcm) {
        val size = sound.samples.size * 2
        val out = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + size)
        out.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1).putShort(1)
        out.putInt(sound.rate).putInt(sound.rate * 2).putShort(2).putShort(16)
        out.put("data".toByteArray(Charsets.US_ASCII)).putInt(size)
        for (sample in sound.samples) out.putShort(sample)
        file.writeBytes(out.array())
    }
}
