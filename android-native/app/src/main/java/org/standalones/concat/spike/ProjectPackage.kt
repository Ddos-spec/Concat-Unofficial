package org.standalones.concat.spike

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import org.json.JSONObject
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.DesktopProjectWriter
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.PackArt
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.VideoInfo
import uniffi.concat_mobile.isAdjust

/**
 * A project as one `.cipcit` file, the same container the desktop reads: a tar archive with the
 * desktop document as `concat.json` and every file the project uses under `media/`.
 *
 * The phone adds `android.json`, its own draft, so that nothing is lost between two phones, and
 * `fonts/` and `luts/` for the user's own. The desktop leaves those three alone.
 */
internal object ProjectPackage {
    private const val MANIFEST = "concat.json"
    private const val DRAFT = "android.json"

    fun export(out: OutputStream, name: String, project: EditProject) {
        val timelines = listOf(project) + project.timelines.map { it.project }
        val allClips = timelines.flatMap { it.clips }
        val missing = (allClips.map { it.sourcePath } + timelines.flatMap { line -> line.audios.map { it.sourcePath } })
            .filterNot { File(it).isFile }
        require(missing.isEmpty()) { "Media hilang: ${File(missing.first()).name}" }
        val names = LinkedHashMap<String, String>()
        fun place(file: File): String = names.getOrPut(file.absolutePath) {
            "media/${names.size}-${file.name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(70)}"
        }
        val desktop = DesktopProjectWriter.document(
            name, project.clips, project.texts.filterNot { it.isAdjust }, project.video, project.audios, ::place,
        )
        val draft = ProjectDraftStore.toJson(project).put("name", name)
        repath(draft) { path -> File(path).takeIf { it.isFile }?.let(::place).orEmpty() }

        Tar.add(out, MANIFEST, desktop.toString(2).toByteArray())
        Tar.add(out, DRAFT, draft.toString().toByteArray())
        names.forEach { (source, entry) -> Tar.add(out, entry, File(source)) }
        // Only what the project actually uses of the user's own fonts and tables.
        val fonts = timelines.flatMap { line -> line.texts.map { it.font } }.toSet()
        PackArt.importedFontFiles(fonts).forEach { Tar.add(out, "fonts/${it.name}", it) }
        val looks = allClips.map { it.filterName }.toSet()
        PackArt.importedLookFiles(looks).forEach { Tar.add(out, "luts/${it.name}", it) }
        Tar.end(out)
    }

    /**
     * Unpacks a project file into the app: its media under [filesDir]/media, and the project
     * itself, with its name. Takes a desktop's file as well as a phone's.
     */
    fun import(input: InputStream, filesDir: File): Pair<EditProject, String> {
        val media = File(filesDir, "media").apply { mkdirs() }
        val unpacked = LinkedHashMap<String, String>()
        var manifest: JSONObject? = null
        var draft: JSONObject? = null
        var finished = false
        try {
            Tar.read(input) { entry, data ->
                // Names are taken apart: only these places, and only a bare file name in each.
                val base = entry.substringAfterLast('/')
                val folder = entry.substringBeforeLast('/', "")
                if (base.isEmpty() || base == "." || base == "..") return@read
                when {
                    entry == MANIFEST -> manifest = JSONObject(data.readBytes().decodeToString())
                    entry == DRAFT -> draft = JSONObject(data.readBytes().decodeToString())
                    folder == "media" -> {
                        val file = File(media, "${UUID.randomUUID()}_${base.substringAfter('-')}")
                        unpacked[entry] = file.absolutePath
                        file.outputStream().use { data.copyTo(it, 1 shl 20) }
                    }
                    folder == "fonts" -> PackArt.restoreFont(base, data.readBytes())
                    folder == "luts" -> PackArt.restoreLook(base, data.readBytes())
                }
                Unit
            }
            val own = draft
            val desktop = requireNotNull(manifest) { "Ini bukan berkas proyek CipCit." }
            val project = if (own != null) {
                repath(own) { unpacked[it].orEmpty() }
                requireNotNull(ProjectDraftStore.fromJson(own)) { "Proyek tidak bisa dibaca." }
            } else {
                fromDesktop(desktop, unpacked)
            }
            require(project.clips.isNotEmpty() || project.timelines.any { it.project.clips.isNotEmpty() }) {
                "Berkas proyek tidak berisi klip yang bisa dibuka."
            }
            finished = true
            return project to desktop.optString("name").ifBlank { "Proyek impor" }
        } finally {
            if (!finished) unpacked.values.forEach { File(it).delete() }
        }
    }

    /** Rewrites every file the draft names through [to]. */
    private fun repath(draft: JSONObject, to: (String) -> String) {
        ProjectDraftStore.sourceEntries(draft).forEach { it.put("sourcePath", to(it.optString("sourcePath"))) }
        fun move(doc: JSONObject, key: String) {
            val path = doc.optString(key, "")
            if (path.isNotEmpty()) doc.put(key, to(path))
        }
        move(draft, "coverImagePath")
        // A compound clip is known by the file it plays, so these move with the clips.
        move(draft, "openRender")
        val lines = draft.optJSONArray("timelines")
        for (i in 0 until (lines?.length() ?: 0)) {
            val line = lines?.optJSONObject(i) ?: continue
            move(line, "render")
            line.optJSONObject("content")?.let { move(it, "coverImagePath") }
        }
    }

    /**
     * What the phone can use of a desktop document: the busiest picture track as the main one, the
     * other picture tracks as layers over it, the sounds, and the words of the titles.
     */
    private fun fromDesktop(document: JSONObject, unpacked: Map<String, String>): EditProject {
        class Source(val path: String, val seconds: Double)

        fun objects(key: String): List<JSONObject> {
            val list = document.optJSONArray(key)
            return (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it) }
        }
        val sources = objects("media").mapNotNull { item ->
            val path = unpacked["media/" + item.optString("path").substringAfterLast('/').substringAfterLast('\\')]
                ?: return@mapNotNull null
            item.optString("id") to Source(path, item.optDouble("duration", 0.0))
        }.toMap()
        val clips = objects("clips")
        val pictures = clips.filter { it.optString("kind") in setOf("video", "image") && it.optString("mediaId") in sources }
        val main = pictures.groupBy { it.optString("trackId") }
            .maxByOrNull { (_, list) -> list.sumOf { it.optDouble("duration", 0.0) } }?.key
        val layers = objects("tracks").map { it.optString("id") }.filter { it != main }

        fun view(item: JSONObject, lane: Int): ClipView {
            val source = sources.getValue(item.optString("mediaId"))
            val photo = MediaKind.isPhoto(source.path)
            return ClipView(
                id = "desk_${item.optString("id")}",
                name = item.optString("name", "Klip"),
                lane = lane.toUInt(),
                start = item.optDouble("start", 0.0).coerceAtLeast(0.0),
                duration = item.optDouble("duration", 1.0).coerceAtLeast(0.1),
                sourcePath = source.path,
                sourceOffset = item.optDouble("sourceStart", 0.0).coerceAtLeast(0.0),
                sourceDuration = if (photo) 0.0 else source.seconds,
                playbackRate = item.optDouble("speed", 1.0).coerceIn(0.25, 4.0),
                volume = item.optDouble("volume", 1.0).coerceIn(0.0, 2.0),
                fadeIn = item.optDouble("fadeIn", 0.0).coerceAtLeast(0.0),
                fadeOut = item.optDouble("fadeOut", 0.0).coerceAtLeast(0.0),
                opacity = item.optDouble("opacity", 1.0).coerceIn(0.0, 1.0),
            )
        }
        val views = pictures.sortedBy { it.optDouble("start", 0.0) }.map { item ->
            val track = item.optString("trackId")
            view(item, if (track == main) 0 else 1 + layers.indexOf(track).coerceAtLeast(0))
        }
        val audios = clips.filter { it.optString("kind") == "audio" && it.optString("mediaId") in sources }.map {
            AudioItem(
                id = "desk_${it.optString("id")}",
                sourcePath = sources.getValue(it.optString("mediaId")).path,
                start = it.optDouble("start", 0.0).coerceAtLeast(0.0),
                duration = it.optDouble("duration", 1.0).coerceAtLeast(0.1),
                sourceOffset = it.optDouble("sourceStart", 0.0).coerceAtLeast(0.0),
                volume = it.optDouble("volume", 1.0).coerceIn(0.0, 2.0),
                fadeIn = it.optDouble("fadeIn", 0.0).coerceAtLeast(0.0),
                fadeOut = it.optDouble("fadeOut", 0.0).coerceAtLeast(0.0),
                playbackRate = it.optDouble("speed", 1.0).coerceIn(0.25, 4.0),
                pitchPreserve = it.optBoolean("preservePitch", true),
            )
        }
        val texts = clips.filter { it.optString("kind") == "text" }.mapNotNull { item ->
            val words = item.optJSONObject("text")?.optString("content").orEmpty()
            if (words.isBlank()) return@mapNotNull null
            val color = item.optJSONObject("text")?.optString("color").orEmpty()
            TextOverlayItem(
                id = "desk_${item.optString("id")}",
                text = words,
                stylePreset = "Bold",
                startSec = item.optDouble("start", 0.0).coerceAtLeast(0.0),
                durationSec = item.optDouble("duration", 2.0).coerceAtLeast(0.1),
                colorArgb = color.removePrefix("#").take(6).toIntOrNull(16)?.let { it or (0xFF shl 24) } ?: -1,
            )
        }
        val video = document.optJSONObject("video")
        val den = video?.optDouble("rateDen", 1.0)?.takeIf { it > 0 } ?: 1.0
        return EditProject(
            clips = EditOps.repack(views),
            texts = texts,
            effects = emptyList(),
            video = VideoInfo(
                (video?.optInt("width", 1080) ?: 1080).coerceAtLeast(2).toUInt(),
                (video?.optInt("height", 1920) ?: 1920).coerceAtLeast(2).toUInt(),
                (video?.optDouble("rateNum", 30.0) ?: 30.0) / den,
            ),
            audios = audios,
        )
    }
}

/** The small part of tar that a project file needs. */
internal object Tar {
    private const val BLOCK = 512

    fun add(out: OutputStream, name: String, bytes: ByteArray) {
        out.write(header(name, bytes.size.toLong()))
        out.write(bytes)
        pad(out, bytes.size.toLong())
    }

    fun add(out: OutputStream, name: String, file: File) {
        val size = file.length()
        out.write(header(name, size))
        val copied = file.inputStream().use { it.copyTo(out, 1 shl 20) }
        check(copied == size) { "Berkas berubah saat disalin: ${file.name}" }
        pad(out, size)
    }

    fun end(out: OutputStream) = out.write(ByteArray(BLOCK * 2))

    private fun pad(out: OutputStream, size: Long) {
        val over = (size % BLOCK).toInt()
        if (over != 0) out.write(ByteArray(BLOCK - over))
    }

    private fun header(name: String, size: Long): ByteArray {
        val bytes = name.toByteArray()
        require(bytes.size <= 100) { "Nama berkas terlalu panjang: $name" }
        require(size in 0..0x1FFFFFFFFL) { "Berkas lebih dari 8 GB: $name" }
        val head = ByteArray(BLOCK)
        fun put(at: Int, value: String) = value.toByteArray().copyInto(head, at)
        bytes.copyInto(head, 0)
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, size.toString(8).padStart(11, '0') + "\u0000")
        put(136, "00000000000\u0000")
        put(148, "        ")
        put(156, "0")
        put(257, "ustar\u000000")
        val sum = head.sumOf { it.toInt() and 255 }
        put(148, sum.toString(8).padStart(6, '0') + "\u0000 ")
        return head
    }

    /** Calls [onFile] for every plain file in the archive, with a stream of just its bytes. */
    fun read(input: InputStream, onFile: (String, InputStream) -> Unit) {
        val head = ByteArray(BLOCK)
        var longName: String? = null
        while (fill(input, head)) {
            if (head.all { it == 0.toByte() }) return
            fun text(at: Int, length: Int): String {
                var end = at
                while (end < at + length && head[end] != 0.toByte()) end++
                return head.decodeToString(at, end)
            }
            val size = sizeOf(head)
            val type = head[156].toInt().toChar()
            val entry = Entry(input, size)
            var name = longName ?: text(0, 100)
            // Only the POSIX form keeps the start of a long path here; GNU uses it for times.
            if (longName == null && text(257, 6) == "ustar" && head[262] == 0.toByte()) {
                val prefix = text(345, 155)
                if (prefix.isNotEmpty()) name = "$prefix/$name"
            }
            longName = null
            when (type) {
                'L' -> {
                    require(size in 1..4096) { "Berkas proyek rusak." }
                    longName = entry.readBytes().decodeToString().trimEnd('\u0000')
                }
                '0', '\u0000' -> onFile(name.removePrefix("./"), entry)
            }
            entry.drain()
            val over = (size % BLOCK).toInt()
            if (over != 0) skip(input, (BLOCK - over).toLong())
        }
    }

    private fun sizeOf(head: ByteArray): Long {
        // Very large files are written as a binary number, marked by the top bit.
        if (head[124].toInt() and 0x80 != 0) {
            var value = 0L
            for (i in 125 until 136) value = (value shl 8) or (head[i].toLong() and 255)
            return value
        }
        val digits = head.decodeToString(124, 136).trim(' ', '\u0000')
        return requireNotNull(if (digits.isEmpty()) 0L else digits.toLongOrNull(8)) { "Berkas proyek rusak." }
    }

    private fun fill(input: InputStream, into: ByteArray): Boolean {
        var at = 0
        while (at < into.size) {
            val got = input.read(into, at, into.size - at)
            if (got < 0) {
                require(at == 0) { "Berkas proyek terpotong." }
                return false
            }
            at += got
        }
        return true
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        val bin = ByteArray(8192)
        while (left > 0) {
            val got = input.read(bin, 0, minOf(left, bin.size.toLong()).toInt())
            require(got >= 0) { "Berkas proyek terpotong." }
            left -= got
        }
    }

    private class Entry(private val input: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            if (len == 0) return 0
            val got = input.read(b, off, minOf(len.toLong(), left).toInt())
            require(got >= 0) { "Berkas proyek terpotong." }
            left -= got
            return got
        }

        fun drain() {
            val bin = ByteArray(8192)
            while (read(bin, 0, bin.size) >= 0) Unit
        }
    }
}
