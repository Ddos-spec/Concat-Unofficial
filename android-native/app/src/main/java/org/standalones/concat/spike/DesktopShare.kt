package org.standalones.concat.spike

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Zips a Concat desktop project folder for USB transfer (Download/Concat) or the share sheet. */
internal object DesktopShare {
    private fun writeZipStream(dir: File, out: java.io.OutputStream) {
        ZipOutputStream(out.buffered()).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION) // videos are already compressed
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                zip.putNextEntry(ZipEntry("${dir.name}/${file.relativeTo(dir).invariantSeparatorsPath}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** `<name>.zip` holding the project folder (concat.json plus its media folder), in the app's share cache. */
    fun zipProject(context: Context, dir: File): Uri {
        val shared = File(context.cacheDir, "shared").apply { mkdirs() }
        shared.listFiles()?.filter { it.extension == "zip" }?.forEach { it.delete() }
        val out = File(shared, "${dir.name}.zip")
        out.outputStream().use { writeZipStream(dir, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", out)
    }

    /** Writes `<name>.zip` directly into public `Download/Concat/` so it can be copied over a USB cable. */
    fun saveZipToDownloads(context: Context, dir: File): String {
        val name = "${dir.name}.zip"
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(
                    android.provider.MediaStore.Downloads.RELATIVE_PATH,
                    "${android.os.Environment.DIRECTORY_DOWNLOADS}/Concat",
                )
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Tidak bisa membuat file di Download/Concat.")
            try {
                resolver.openOutputStream(uri)?.use { writeZipStream(dir, it) }
                    ?: throw IllegalStateException("Gagal menulis ke Download/Concat.")
                values.clear()
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                throw e
            }
            return "Download/Concat/$name"
        }
        @Suppress("DEPRECATION")
        val folder = File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
            "Concat",
        ).apply { mkdirs() }
        val out = File(folder, name)
        out.outputStream().use { writeZipStream(dir, it) }
        return out.absolutePath
    }

    fun chooser(zip: Uri): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, zip)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Kirim ke desktop",
        )
}
