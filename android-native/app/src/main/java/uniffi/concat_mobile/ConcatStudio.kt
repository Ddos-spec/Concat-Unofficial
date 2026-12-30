package uniffi.concat_mobile

import android.content.res.AssetManager
import java.io.File
import org.jcodec.api.SequenceEncoder
import org.jcodec.common.model.ColorSpace
import org.jcodec.common.model.Picture

data class BrandKit(val name: String, val accent: Int)

object ConcatCatalog {
    val luts = listOf("Hangat", "Dingin", "Film", "Mono")
    val stickers = StickerAsset.entries.map { it.title }
    val fonts = listOf("Sans", "Serif", "Mono")
    private val tones = listOf("Klik", "Whoosh", "Pop")

    /** Where `scripts/assets/build_pack.py --android` puts the asset pack's sounds in the APK. */
    private const val PACK = "pack-audio"

    @Volatile
    private var packFiles: Map<String, String> = emptyMap()

    @Volatile
    private var packAssets: AssetManager? = null

    /** The three made-up tones, then the asset pack's sounds when this APK carries them. */
    val sfx: List<String> get() = tones + packFiles.keys

    /** Reads the pack's list from the APK. An APK built without the pack keeps the tones alone. */
    fun usePackSounds(assets: AssetManager) {
        val manifest = runCatching {
            assets.open("$PACK/manifest.json").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return
        packFiles = runCatching { parsePackSounds(manifest) }.getOrDefault(emptyMap())
        packAssets = assets
    }

    /** [names] sorted into their categories; the made-up tones have none and go under "Dasar". */
    fun sfxGroups(names: List<String> = sfx): Map<String, List<String>> =
        names.groupBy { if (": " in it) it.substringBefore(": ") else "Dasar" }

    /** What a chip or a row calls [name], without the category in front. */
    fun sfxTitle(name: String): String = name.substringAfter(": ")

    /** The sounds of [group], or of every group when [query] is being searched. */
    fun findSfx(group: String, query: String, names: List<String> = sfx): List<String> {
        val wanted = query.trim()
        return if (wanted.isEmpty()) sfxGroups(names)[group].orEmpty() else names.filter { it.contains(wanted, ignoreCase = true) }
    }

    /** Label ("Category: Name") to file name, in the manifest's order. */
    internal fun parsePackSounds(manifest: String): Map<String, String> {
        val sounds = org.json.JSONObject(manifest).getJSONArray("sounds")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until sounds.length()) {
            val sound = sounds.getJSONObject(i)
            val file = sound.getString("file")
            if ('/' in file || '\\' in file || file.startsWith(".")) continue
            out["${sound.getString("category")}: ${sound.getString("name")}"] = file
        }
        return out
    }

    /** Whether [name] is one of the pack's sounds, which are Ogg Vorbis rather than WAV. */
    fun isPackSound(name: String) = name in packFiles

    fun writeSfx(name: String, dest: File): File {
        val packed = packFiles[name]
        val assets = packAssets
        if (packed != null && assets != null) {
            dest.parentFile?.mkdirs()
            assets.open("$PACK/$packed").use { input -> dest.outputStream().use { input.copyTo(it) } }
            return dest
        }
        val rate = 8000
        val seconds = 0.4
        val n = (rate * seconds).toInt()
        val freq = when (name.lowercase()) {
            "whoosh" -> 180
            "pop" -> 640
            else -> 880
        }
        val samples = ShortArray(n) { i ->
            val env = 1.0 - i.toDouble() / n
            (kotlin.math.sin(2.0 * Math.PI * freq * i / rate) * 12000.0 * env).toInt().toShort()
        }
        dest.parentFile?.mkdirs()
        dest.writeBytes(wav(samples, rate))
        return dest
    }

    private fun wav(samples: ShortArray, rate: Int): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArray(44 + dataBytes)
        fun le(at: Int, value: Int) {
            out[at] = value.toByte()
            out[at + 1] = (value ushr 8).toByte()
            out[at + 2] = (value ushr 16).toByte()
            out[at + 3] = (value ushr 24).toByte()
        }
        "RIFF".toByteArray().copyInto(out, 0)
        le(4, 36 + dataBytes)
        "WAVE".toByteArray().copyInto(out, 8)
        "fmt ".toByteArray().copyInto(out, 12)
        le(16, 16)
        out[20] = 1
        out[22] = 1
        le(24, rate)
        le(28, rate * 2)
        out[32] = 2
        out[34] = 16
        "data".toByteArray().copyInto(out, 36)
        le(40, dataBytes)
        var p = 44
        for (s in samples) {
            out[p++] = s.toByte()
            out[p++] = (s.toInt() ushr 8).toByte()
        }
        return out
    }
}

object PromptVideo {
    fun durationSec(prompt: String): Double = lines(prompt).size * 2.0

    fun render(prompt: String, dest: File): File {
        val script = lines(prompt)
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        val encoder = SequenceEncoder.createSequenceEncoder(dest, 8)
        for ((index, line) in script.withIndex()) {
            val rgb = Picture.create(160, 90, ColorSpace.RGB)
            paint(rgb, line, index)
            repeat(16) { encoder.encodeNativeFrame(rgb) }
        }
        encoder.finish()
        return dest
    }

    fun solid(dest: File, seconds: Double, seed: Int): File {
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        val frames = (seconds * 8).toInt().coerceAtLeast(8)
        val encoder = SequenceEncoder.createSequenceEncoder(dest, 8)
        val rgb = Picture.create(96, 96, ColorSpace.RGB)
        val data = rgb.getPlaneData(0)
        val red = (40 + seed * 70).coerceIn(0, 255).toByte()
        var i = 0
        while (i < data.size) {
            data[i++] = red
            data[i++] = 90.toByte()
            data[i++] = 140.toByte()
        }
        repeat(frames) { encoder.encodeNativeFrame(rgb) }
        encoder.finish()
        return dest
    }

    private fun lines(prompt: String): List<String> {
        val parts = prompt.split(Regex("[.!?\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        return parts.ifEmpty { listOf(if (prompt.isBlank()) "Video" else prompt.trim()) }
    }

    private fun paint(pic: Picture, line: String, index: Int) {
        val data = pic.getPlaneData(0)
        val tint = (40 + index * 50).coerceIn(0, 180).toByte()
        var i = 0
        while (i < data.size) {
            data[i++] = tint
            data[i++] = 30.toByte()
            data[i++] = 80.toByte()
        }
        var pen = 8
        val top = 40
        for (ch in line.uppercase().take(16)) {
            for (row in 0 until 7) {
                val y = top + row
                if (y !in 0 until pic.height) continue
                for (col in 0 until 5) {
                    val x = pen + col
                    if (x !in 0 until pic.width) continue
                    val at = (y * pic.width + x) * 3
                    data[at] = 255.toByte()
                    data[at + 1] = 255.toByte()
                    data[at + 2] = 255.toByte()
                }
            }
            pen += 6
        }
    }
}
