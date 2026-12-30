package uniffi.concat_mobile

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * The asset pack's colour looks and stickers, as `scripts/assets/build_pack.py
 * --android` puts them in the APK. An APK built without the pack lists none.
 */
object PackArt {
    data class Look(val key: String, val label: String, val category: String, val file: String)

    data class Sticker(val key: String, val label: String, val file: String)

    data class Face(val key: String, val label: String, val file: String)

    /** A clip's `filterName` starting with this names a pack look. */
    const val LOOK_PREFIX = "lut:"

    /** A sticker preset's asset key starting with this names a pack picture. */
    const val STICKER_PREFIX = "pack/"

    private const val FILTERS = "pack-filters"
    private const val STICKERS = "pack-stickers"
    private const val FONTS = "pack-fonts"
    private const val SIZE = 17

    /** A title's font key starting with this names a pack font. */
    const val FONT_PREFIX = "font:"

    @Volatile
    private var assets: AssetManager? = null

    /** The category that holds the looks the user brought in. */
    const val IMPORTED = "Impor"
    private const val IMPORTED_PREFIX = LOOK_PREFIX + "user-"

    @Volatile
    private var packLooks: List<Look> = emptyList()

    @Volatile
    private var importedLooks: List<Look> = emptyList()

    @Volatile
    private var importFolder: File? = null

    val looks: List<Look>
        get() = packLooks + importedLooks

    @Volatile
    var stickers: List<Sticker> = emptyList()
        private set

    @Volatile
    private var packFaces: List<Face> = emptyList()

    @Volatile
    private var importedFaces: List<Face> = emptyList()

    /** Fonts of the asset pack, then the ones the user brought in. */
    val faces: List<Face>
        get() = packFaces + importedFaces

    private val typefaces = ConcurrentHashMap<String, Typeface>()
    private val tables = ConcurrentHashMap<String, ByteArray>()
    private val pictures = ConcurrentHashMap<String, Bitmap>()

    fun use(from: AssetManager) {
        assets = from
        read(from, "$FILTERS/manifest.json")?.let { packLooks = runCatching { parseLooks(it) }.getOrDefault(emptyList()) }
        read(from, "$STICKERS/manifest.json")?.let {
            stickers = runCatching { parseStickers(it) }.getOrDefault(emptyList())
        }
        read(from, "$FONTS/manifest.json")?.let { packFaces = runCatching { parseFaces(it) }.getOrDefault(emptyList()) }
    }

    @Volatile
    private var fontFolder: File? = null

    /** Offer the fonts saved in [folder] by [importFont]. */
    fun useImportedFonts(folder: File) {
        fontFolder = folder
        importedFaces = folder.listFiles().orEmpty()
            .filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf", "ttc") }
            .sortedBy { it.name }
            .map { Face(FONT_PREFIX + "user-" + it.nameWithoutExtension, it.nameWithoutExtension, it.absolutePath) }
    }

    /** Keep the TrueType or OpenType file [bytes] under [name]; the returned face is ready to use. */
    fun importFont(name: String, bytes: ByteArray): Face {
        val folder = checkNotNull(fontFolder) { "Penyimpanan font belum siap." }
        require(bytes.size in 12..20_000_000) { "Ukuran berkas font tidak wajar." }
        val magic = bytes.copyOfRange(0, 4)
        val extension = when {
            magic.contentEquals(byteArrayOf(0, 1, 0, 0)) || magic.contentEquals("true".toByteArray()) -> "ttf"
            magic.contentEquals("OTTO".toByteArray()) -> "otf"
            magic.contentEquals("ttcf".toByteArray()) -> "ttc"
            else -> throw IllegalArgumentException("Berkas ini bukan font TTF atau OTF.")
        }
        val plain = name.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " -_" }
            .trim().take(40).ifEmpty { "Font" }
        check(folder.isDirectory || folder.mkdirs()) { "Font tidak bisa disimpan." }
        File(folder, "$plain.$extension").writeBytes(bytes)
        typefaces.remove(FONT_PREFIX + "user-" + plain)
        useImportedFonts(folder)
        return importedFaces.first { it.key == FONT_PREFIX + "user-" + plain }
    }

    /** The files behind those of [keys] that are fonts the user brought in. */
    fun importedFontFiles(keys: Set<String>): List<File> =
        importedFaces.filter { it.key in keys }.map { File(it.file) }.filter { it.isFile }

    fun importedLookFiles(keys: Set<String>): List<File> {
        val folder = importFolder ?: return emptyList()
        return importedLooks.filter { it.key in keys }.map { File(folder, it.file) }.filter { it.isFile }
    }

    /** Put back a font or table that came in a project file, under the name it had. */
    fun restoreFont(name: String, bytes: ByteArray) {
        if (fontFolder != null && !File(fontFolder, name).exists()) runCatching { importFont(name, bytes) }
    }

    fun restoreLook(name: String, bytes: ByteArray) {
        val folder = importFolder ?: return
        val file = File(folder, name)
        if (!name.endsWith(".lut17") || file.exists()) return
        folder.mkdirs()
        file.writeBytes(bytes)
        useImported(folder)
    }

    /** Offer the tables saved in [folder] by [importLut]. */
    fun useImported(folder: File) {
        importFolder = folder
        importedLooks = folder.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".lut17") }
            .sortedBy { it.name }
            .map { Look(IMPORTED_PREFIX + it.name.removeSuffix(".lut17"), it.name.removeSuffix(".lut17"), IMPORTED, it.name) }
    }

    /** Keep the `.cube` text [cube] under [name]; the returned look is ready to apply. */
    fun importLut(name: String, cube: String): Look {
        val folder = checkNotNull(importFolder) { "Penyimpanan LUT belum siap." }
        val table = CubeLut.parse(cube)
        val plain = name.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " -_" }
            .trim().take(40).ifEmpty { "LUT" }
        check(folder.isDirectory || folder.mkdirs()) { "LUT tidak bisa disimpan." }
        File(folder, "$plain.lut17").writeBytes(table)
        tables.remove(IMPORTED_PREFIX + plain)
        useImported(folder)
        return importedLooks.first { it.key == IMPORTED_PREFIX + plain }
    }

    private fun read(from: AssetManager, path: String): String? =
        runCatching { from.open(path).bufferedReader().use { it.readText() } }.getOrNull()

    private fun plainName(file: String) = '/' !in file && '\\' !in file && !file.startsWith(".")

    internal fun parseLooks(manifest: String): List<Look> {
        val list = JSONObject(manifest).getJSONArray("filters")
        return (0 until list.length()).map { list.getJSONObject(it) }.filter { plainName(it.getString("file")) }.map {
            Look(LOOK_PREFIX + it.getString("id"), it.getString("name"), it.getString("category"), it.getString("file"))
        }
    }

    internal fun parseStickers(manifest: String): List<Sticker> {
        val list = JSONObject(manifest).getJSONArray("stickers")
        return (0 until list.length()).map { list.getJSONObject(it) }.filter { plainName(it.getString("file")) }.map {
            Sticker(STICKER_PREFIX + it.getString("id"), it.getString("name"), it.getString("file"))
        }
    }

    internal fun parseFaces(manifest: String): List<Face> {
        val list = JSONObject(manifest).getJSONArray("fonts")
        return (0 until list.length()).map { list.getJSONObject(it) }.filter { plainName(it.getString("file")) }.map {
            Face(FONT_PREFIX + it.getString("id"), it.getString("name"), it.getString("file"))
        }
    }

    /** The pack font behind [key], or null when this build does not carry it. */
    fun typeface(key: String): Typeface? {
        typefaces[key]?.let { return it }
        val face = faces.firstOrNull { it.key == key } ?: return null
        val made = runCatching {
            // An imported face keeps its full path; a pack face is named inside the APK.
            if (File(face.file).isAbsolute) Typeface.createFromFile(face.file)
            else assets?.let { Typeface.createFromAsset(it, "$FONTS/${face.file}") }
        }.getOrNull() ?: return null
        typefaces[key] = made
        return made
    }

    fun look(key: String): Look? = if (key.startsWith(LOOK_PREFIX)) looks.firstOrNull { it.key == key } else null

    fun sticker(key: String): Sticker? = stickers.firstOrNull { it.key == key }

    /** The look's table, or null for any other filter name. */
    fun table(key: String): ByteArray? {
        val look = look(key) ?: return null
        tables[key]?.let { return it }
        val bytes = runCatching {
            if (look.category == IMPORTED) importFolder?.let { File(it, look.file).readBytes() }
            else assets?.open("$FILTERS/${look.file}")?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.size != SIZE * SIZE * SIZE * 3) return null
        tables[key] = bytes
        return bytes
    }

    fun picture(key: String): Bitmap? {
        pictures[key]?.let { return it }
        val sticker = sticker(key) ?: return null
        val bitmap = runCatching {
            assets?.open("$STICKERS/${sticker.file}")?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull() ?: return null
        pictures[key] = bitmap
        return bitmap
    }

    /** Grades one 0..1 pixel in [rgb] by [table] (red fastest), mixed in by [intensity]. */
    fun apply(table: ByteArray, intensity: Float, rgb: FloatArray) {
        val amount = intensity.coerceIn(0f, 1f)
        val last = SIZE - 1
        val r = rgb[0].coerceIn(0f, 1f) * last
        val g = rgb[1].coerceIn(0f, 1f) * last
        val b = rgb[2].coerceIn(0f, 1f) * last
        val r0 = r.toInt().coerceAtMost(last - 1)
        val g0 = g.toInt().coerceAtMost(last - 1)
        val b0 = b.toInt().coerceAtMost(last - 1)
        val fr = r - r0
        val fg = g - g0
        val fb = b - b0
        var red = 0f
        var green = 0f
        var blue = 0f
        for (corner in 0 until 8) {
            val dr = corner and 1
            val dg = (corner shr 1) and 1
            val db = corner shr 2
            val weight = (if (dr == 1) fr else 1f - fr) * (if (dg == 1) fg else 1f - fg) *
                (if (db == 1) fb else 1f - fb)
            val at = (((b0 + db) * SIZE + g0 + dg) * SIZE + r0 + dr) * 3
            red += weight * (table[at].toInt() and 0xFF)
            green += weight * (table[at + 1].toInt() and 0xFF)
            blue += weight * (table[at + 2].toInt() and 0xFF)
        }
        rgb[0] += (red / 255f - rgb[0]) * amount
        rgb[1] += (green / 255f - rgb[1]) * amount
        rgb[2] += (blue / 255f - rgb[2]) * amount
    }

    /** The table as Media3 takes it: `[red][green][blue]` of ARGB, mixed in by [intensity]. */
    fun cube(table: ByteArray, intensity: Float): Array<Array<IntArray>> {
        val amount = intensity.coerceIn(0f, 1f)
        fun channel(at: Int, step: Int): Int {
            val from = step * 255f / (SIZE - 1)
            val to = (table[at].toInt() and 0xFF).toFloat()
            return (from + (to - from) * amount).roundToInt().coerceIn(0, 255)
        }
        return Array(SIZE) { r ->
            Array(SIZE) { g ->
                IntArray(SIZE) { b ->
                    val at = ((b * SIZE + g) * SIZE + r) * 3
                    (0xFF shl 24) or (channel(at, r) shl 16) or (channel(at + 1, g) shl 8) or channel(at + 2, b)
                }
            }
        }
    }
}
