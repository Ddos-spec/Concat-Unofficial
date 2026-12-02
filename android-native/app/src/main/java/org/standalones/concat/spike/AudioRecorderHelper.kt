package org.standalones.concat.spike

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Lightweight voiceover recorder producing AAC `.m4a` files that attach directly
 * onto the Concat timeline and play/export cleanly through MediaPlayer and Media3.
 */
internal class AudioRecorderHelper(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    fun isRecording(): Boolean = recorder != null

    fun start(dest: File) {
        cancel()
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44_100)
            rec.setAudioEncodingBitRate(128_000)
            rec.setOutputFile(dest.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            outputFile = dest
        } catch (e: Throwable) {
            runCatching { rec.release() }
            runCatching { dest.delete() }
            recorder = null
            outputFile = null
            throw e
        }
    }

    fun stop(): File? {
        val rec = recorder ?: return null
        val file = outputFile
        recorder = null
        outputFile = null
        runCatching { rec.stop() }
        runCatching { rec.release() }
        return if (file != null && file.isFile && file.length() > 512L) {
            file
        } else {
            runCatching { file?.delete() }
            null
        }
    }

    fun cancel() {
        val rec = recorder
        val file = outputFile
        recorder = null
        outputFile = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        runCatching { file?.delete() }
    }
}
