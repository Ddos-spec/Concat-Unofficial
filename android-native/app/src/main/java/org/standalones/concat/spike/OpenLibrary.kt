// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Openly licensed music and sounds, searched and downloaded by the user's own
 * device: music from the Internet Archive, sounds from Wikimedia Commons. Only
 * CC0, public domain and CC BY come back, so a video may earn money, with
 * credit where CC BY asks for it. The licence is what the uploader stated. */
internal object OpenLibrary {
    /** [url] is empty for a piece of music until [resolve] has looked up its file. */
    data class Track(
        val id: String,
        val title: String,
        val creator: String,
        val license: String,
        val page: String,
        val url: String,
    ) {
        val credit: String get() = "\"$title\" oleh ${creator.ifBlank { "tanpa nama" }} - $license - $page"
    }

    private const val AGENT = "CipCit/1.0 (video editor)"
    private const val ARCHIVE = "https://archive.org"
    private const val COMMONS = "https://commons.wikimedia.org/w/api.php"
    private const val MAX_BYTES = 30L * 1024 * 1024
    private const val MAX_ANSWER = 6L * 1024 * 1024
    private val TYPES = listOf("mp3", "wav", "ogg", "oga", "flac")

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun words(query: String) = query.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim()

    fun musicSearchUrl(query: String): String {
        val q = "mediatype:audio AND (licenseurl:*licenses\\/by\\/* OR licenseurl:*publicdomain*) " +
            "AND (${words(query).ifBlank { "instrumental" }})"
        return "$ARCHIVE/advancedsearch.php?q=${encode(q)}&fl%5B%5D=identifier&fl%5B%5D=title" +
            "&fl%5B%5D=creator&fl%5B%5D=licenseurl&rows=25&sort%5B%5D=downloads+desc&output=json"
    }

    /** The Archive's recordings whose title carries the words, for when Commons cannot answer. */
    fun soundTitleUrl(query: String): String {
        val q = "mediatype:audio AND (licenseurl:*licenses\\/by\\/* OR licenseurl:*publicdomain*) " +
            "AND title:(${words(query).ifBlank { "applause" }})"
        return "$ARCHIVE/advancedsearch.php?q=${encode(q)}&fl%5B%5D=identifier&fl%5B%5D=title" +
            "&fl%5B%5D=creator&fl%5B%5D=licenseurl&rows=25&sort%5B%5D=downloads+desc&output=json"
    }

    fun soundSearchUrl(query: String): String =
        "$COMMONS?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=30" +
            "&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata" +
            "&gsrsearch=${encode("${words(query).ifBlank { "applause" }} filetype:audio")}"

    /** Titles starting with the words: a lighter lookup that stays up when the
     * full search turns shared addresses away as too busy. */
    fun soundPrefixUrl(query: String): String =
        "$COMMONS?action=query&format=json&generator=prefixsearch&gpsnamespace=6&gpslimit=100" +
            "&prop=imageinfo&iiprop=url%7Cmime%7Csize%7Cextmetadata" +
            "&gpssearch=${encode(words(query).ifBlank { "applause" })}"

    /** The licence's short name, or null when it bars commercial use or change. */
    fun archiveLicense(url: String): String? = when {
        "publicdomain/zero" in url -> "CC0"
        "publicdomain" in url -> "Domain publik"
        "/licenses/by/" in url -> "CC BY " + url.substringAfter("/licenses/by/").substringBefore('/')
        else -> null
    }

    fun commonsLicense(name: String): String? = when {
        name == "CC0" -> "CC0"
        name.equals("Public domain", ignoreCase = true) -> "Domain publik"
        Regex("CC BY \\d(\\.\\d)?( [a-z]{2})?").matches(name) -> name
        else -> null
    }

    private fun text(value: Any?): String = when (value) {
        null, JSONObject.NULL -> ""
        is JSONArray -> (0 until value.length()).joinToString(", ") { value.optString(it) }
        else -> value.toString()
    }

    fun parseMusic(answer: String): List<Track> {
        val docs = JSONObject(answer).getJSONObject("response").getJSONArray("docs")
        return (0 until docs.length()).map { docs.getJSONObject(it) }.mapNotNull { doc ->
            val id = doc.optString("identifier")
            val license = archiveLicense(doc.optString("licenseurl"))
            if (id.isEmpty() || license == null) return@mapNotNull null
            Track(id, text(doc.opt("title")).ifBlank { id }, text(doc.opt("creator")), license, "$ARCHIVE/details/$id", "")
        }
    }

    fun parseSounds(answer: String): List<Track> {
        val root = JSONObject(answer)
        // A busy search backend answers 200 with an error inside: say so, not "no results".
        root.optJSONObject("error")?.let { error(it.optString("info").ifBlank { "Pencarian sedang sibuk. Coba lagi." }) }
        val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        return pages.keys().asSequence().map { pages.getJSONObject(it) }.sortedBy { it.optInt("index") }.mapNotNull { page ->
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val meta = info.optJSONObject("extmetadata") ?: return@mapNotNull null
            val license = commonsLicense(meta.optJSONObject("LicenseShortName")?.optString("value").orEmpty())
            val url = info.optString("url")
            if (license == null || extension(url) !in TYPES || info.optLong("size") > MAX_BYTES) return@mapNotNull null
            val creator = meta.optJSONObject("Artist")?.optString("value").orEmpty()
                .replace(Regex("<[^>]*>"), "").replace(Regex("\\s+"), " ").trim().take(80)
            val title = page.optString("title").removePrefix("File:").substringBeforeLast('.')
            Track(title, title, creator, license, info.optString("descriptionurl"), url)
        }.toList()
    }

    /** The first playable MP3 named by an archive item's file list. */
    fun archiveFile(id: String, answer: String): String? {
        val files = JSONObject(answer).optJSONArray("files") ?: return null
        val name = (0 until files.length()).map { files.getJSONObject(it) }.firstOrNull {
            it.optString("name").endsWith(".mp3", ignoreCase = true) && it.optString("size").toLongOrNull() in 1L..MAX_BYTES
        }?.optString("name") ?: return null
        return "$ARCHIVE/download/$id/" + name.split('/').joinToString("/") { encode(it) }
    }

    private fun extension(url: String) = url.substringBefore('?').substringAfterLast('.').lowercase()

    private fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
        require(url.startsWith("https://")) { "Alamat tidak aman." }
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", AGENT)
        try {
            check(connection.responseCode == 200) { "Server menjawab ${connection.responseCode}." }
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun copy(connection: HttpURLConnection, sink: java.io.OutputStream, limit: Long) {
        connection.inputStream.use { source ->
            val buffer = ByteArray(1 shl 16)
            var total = 0L
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                total += count
                check(total <= limit) { "Berkas terlalu besar." }
                sink.write(buffer, 0, count)
            }
        }
    }

    private fun answer(url: String): String = open(url) {
        val bytes = java.io.ByteArrayOutputStream()
        copy(it, bytes, MAX_ANSWER)
        bytes.toString("UTF-8")
    }

    fun searchMusic(query: String): List<Track> = parseMusic(answer(musicSearchUrl(query)))

    fun searchSounds(query: String): List<Track> {
        fun once(url: String): List<Track> {
            val body = answer(url)
            val found = parseSounds(body)
            // An empty answer is worth a trace: what the server sent decides the next move.
            if (found.isEmpty()) android.util.Log.w("CipCitLibrary", "no sounds in ${body.length} chars: ${body.take(600)}")
            return found
        }
        return runCatching { once(soundSearchUrl(query)) }.getOrElse { refused ->
            android.util.Log.w("CipCitLibrary", "sound search failed, matching titles instead", refused)
            // Neither stand-in is the full search, so finding nothing still reports the refusal.
            runCatching { once(soundPrefixUrl(query)) }.getOrDefault(emptyList())
                .ifEmpty { parseMusic(answer(soundTitleUrl(query))) }
                .ifEmpty { throw refused }
        }
    }

    fun resolve(track: Track): Track {
        if (track.url.isNotEmpty()) return track
        val url = archiveFile(track.id, answer("$ARCHIVE/metadata/${encode(track.id)}"))
        return track.copy(url = requireNotNull(url) { "Item ini tidak punya berkas MP3." })
    }

    /** Saves the file into [folder] and its credit line beside it. */
    fun download(track: Track, folder: File): File {
        folder.mkdirs()
        val found = resolve(track)
        val name = words(found.title).take(48).ifBlank { "audio" }
        val file = File(folder, "${found.url.hashCode().toUInt().toString(16)}_$name.${extension(found.url)}")
        val part = File(folder, file.name + ".part")
        try {
            open(found.url) { connection -> part.outputStream().use { copy(connection, it, MAX_BYTES) } }
            check(part.renameTo(file)) { "Berkas tidak bisa disimpan." }
        } finally {
            part.delete()
        }
        File(file.path + ".credit").writeText(found.credit)
        return file
    }

    /** The credit lines of the library files among [paths]. */
    fun credits(paths: List<String>): List<String> =
        paths.map { File("$it.credit") }.filter { it.isFile }.map { it.readText() }.distinct()
}
