package uniffi.concat_mobile

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jcodec.common.model.Picture

/** Exports that are not a video: the frame under the playhead, a GIF, or the sound alone. */
internal object OtherExport {
    enum class Kind(val label: String) { STILL("Bingkai PNG"), GIF("GIF"), AUDIO("Audio saja") }

    private const val GIF_FPS = 10
    const val GIF_MAX_SEC = 20.0

    suspend fun run(
        context: Context,
        kind: Kind,
        project: EditProject,
        time: Double,
        onProgress: (Float) -> Unit = {},
    ): Uri {
        val stamp = System.currentTimeMillis()
        val extension = if (kind == Kind.GIF) "gif" else "png"
        var file = File(context.cacheDir, "CipCit_$stamp.$extension")
        try {
            when (kind) {
                Kind.STILL -> withContext(Dispatchers.Default) { still(project, time, file) }
                Kind.GIF -> withContext(Dispatchers.Default) {
                    val job = coroutineContext
                    gif(project, file, onProgress) { !job.isActive }
                }
                Kind.AUDIO -> {
                    TimelineExporter.requireMixableSound(project)
                    file = HardwareExporter.renderAudio(context, project)
                }
            }
            return withContext(Dispatchers.IO) { publish(context, kind, file) }
        } finally {
            runCatching { file.delete() }
        }
    }

    /** The finished picture at [time], at the size a full export would have. */
    fun still(project: EditProject, time: Double, dest: File) {
        TimelineExporter.Renderer(project, 2160).use { renderer ->
            val last = (TimelineOps.duration(project.clips) - 1.0 / renderer.sourceFps).coerceAtLeast(0.0)
            val picture = renderer.frame(time.coerceIn(0.0, last))
            val bitmap = Bitmap.createBitmap(pixels(picture), picture.width, picture.height, Bitmap.Config.ARGB_8888)
            dest.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    /** The first [GIF_MAX_SEC] seconds, no larger than 480 lines, at ten frames a second. */
    fun gif(project: EditProject, dest: File, onProgress: (Float) -> Unit, cancelled: () -> Boolean) {
        val length = TimelineOps.duration(project.clips).coerceAtMost(GIF_MAX_SEC)
        val total = (length * GIF_FPS).roundToInt().coerceAtLeast(1)
        TimelineExporter.Renderer(project, 480).use { renderer ->
            GifWriter(dest.outputStream().buffered(), renderer.width, renderer.height, 100 / GIF_FPS).use { writer ->
                for (i in 0 until total) {
                    if (cancelled()) throw kotlin.coroutines.cancellation.CancellationException("Ekspor dibatalkan.")
                    writer.frame(pixels(renderer.frame(i.toDouble() / GIF_FPS)))
                    onProgress((i + 1f) / total)
                }
            }
        }
    }

    private fun pixels(picture: Picture): IntArray {
        val data = picture.getPlaneData(0)
        return IntArray(picture.width * picture.height) { i ->
            android.graphics.Color.rgb(data[i * 3] + 128, data[i * 3 + 1] + 128, data[i * 3 + 2] + 128)
        }
    }

    private fun publish(context: Context, kind: Kind, file: File): Uri {
        val (mime, folder) = when (kind) {
            Kind.STILL -> "image/png" to Environment.DIRECTORY_PICTURES
            Kind.GIF -> "image/gif" to Environment.DIRECTORY_PICTURES
            Kind.AUDIO -> "audio/mp4" to Environment.DIRECTORY_MUSIC
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = if (kind == Kind.AUDIO) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/CipCit")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
            if (uri != null) {
                val written = runCatching {
                    resolver.openOutputStream(uri).use { sink ->
                        requireNotNull(sink)
                        file.inputStream().use { it.copyTo(sink) }
                    }
                    val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    check(resolver.update(uri, done, null, null) == 1)
                }
                if (written.isSuccess) return uri
                runCatching { resolver.delete(uri, null, null) }
            }
        }
        // Older phones, or a gallery that refuses: keep it in the app's own folder.
        val dir = File(context.getExternalFilesDir(folder) ?: context.filesDir, "CipCit").apply { mkdirs() }
        return Uri.fromFile(file.copyTo(File(dir, file.name), overwrite = true))
    }
}
