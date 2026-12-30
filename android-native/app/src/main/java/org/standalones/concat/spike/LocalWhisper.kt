package org.standalones.concat.spike

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object LocalWhisper {
    const val SAMPLE_RATE = 16_000
    private const val MODEL_SHA = "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7"
    private const val MODEL_NAME = "ggml-tiny-q5_1.bin"
    private const val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/c521a4b02f422512d734391fdf08bb08c0862f68/$MODEL_NAME"
    private const val MAX_MODEL_BYTES = 34L * 1024 * 1024
    private const val MIB = 1024L * 1024
    private val modelLock = Mutex()

    data class DeviceProfile(val threadCount: Int, val lowEnd: Boolean, val lowMemoryNow: Boolean)
    data class Cue(val startSeconds: Double, val endSeconds: Double, val text: String)

    fun deviceProfile(context: Context): DeviceProfile {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val cores = Runtime.getRuntime().availableProcessors()
        val lowEnd = manager.isLowRamDevice || info.totalMem < 3584 * MIB || cores < 4
        return DeviceProfile(
            threadCount = if (lowEnd) cores.coerceIn(1, 2) else cores.coerceIn(1, 4),
            lowEnd = lowEnd,
            lowMemoryNow = info.lowMemory || info.availMem < 384 * MIB,
        )
    }

    val available: Boolean by lazy {
        try {
            System.loadLibrary("concat_whisper")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    suspend fun prepareModel(context: Context): File = withContext(Dispatchers.IO) {
        check(available) { "Subtitle lokal belum didukung di versi aplikasi ini." }
        modelLock.withLock {
            val folder = File(context.noBackupFilesDir, "speech-models")
            check(folder.isDirectory || folder.mkdirs()) { "Folder model tidak bisa dibuat." }
            val model = File(folder, MODEL_NAME)
            if (model.isFile && model.length() in 1..MAX_MODEL_BYTES && sha256(model) == MODEL_SHA) {
                return@withLock model
            }
            check(folder.usableSpace >= MAX_MODEL_BYTES * 2) { "Sediakan ruang sekitar 70 MB untuk memasang model subtitle." }
            val temporary = File.createTempFile("whisper-", ".part", folder)
            try {
                val connection = URL(MODEL_URL).openConnection() as HttpsURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 30_000
                    check(connection.responseCode == 200) { "Model subtitle tidak bisa diunduh. Coba lagi." }
                    connection.inputStream.use { input ->
                        temporary.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= MAX_MODEL_BYTES) { "Ukuran model subtitle tidak sesuai." }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                check(sha256(temporary) == MODEL_SHA) { "Unduhan model subtitle rusak. Coba lagi." }
                check(temporary.renameTo(model)) { "Model subtitle tidak bisa disimpan." }
                model
            } finally {
                temporary.delete()
            }
        }
    }

    /** With [words] every cue is a single word. */
    suspend fun transcribe(model: File, samples: FloatArray, profile: DeviceProfile, words: Boolean = false): List<Cue> =
        withContext(Dispatchers.Default) {
            check(available) { "Subtitle lokal belum didukung di versi aplikasi ini." }
            require(samples.size in 1..(60 * SAMPLE_RATE)) { "Panjang segmen audio harus di bawah satu menit." }
            check(!profile.lowMemoryNow) { "RAM sedang penuh. Tutup aplikasi lain sebelum membuat subtitle." }
            val records = checkNotNull(transcribeNative(model.absolutePath, samples, profile.threadCount, profile.lowEnd, words)) {
                "Mesin subtitle gagal membaca model atau audio."
            }
            records.mapNotNull { record ->
                val fields = record.toString(Charsets.UTF_8).split('\n', limit = 3)
                val start = fields.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                val end = fields.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                val content = fields.getOrNull(2)?.trim().orEmpty()
                if (end <= start || content.isBlank()) null else Cue(start / 100.0, end / 100.0, content)
            }
        }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private external fun transcribeNative(
        modelPath: String,
        pcm16kMono: FloatArray,
        threads: Int,
        lowEnd: Boolean,
        words: Boolean,
    ): Array<ByteArray>?
}
