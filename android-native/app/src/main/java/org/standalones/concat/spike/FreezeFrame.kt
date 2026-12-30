package org.standalones.concat.spike

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps

/** The frame a clip shows at [atSec] on the timeline, saved as a picture; null when it cannot be read. */
internal object FreezeFrame {
    fun grab(context: Context, clip: ClipView, atSec: Double): String? {
        val local = (atSec - clip.start).coerceIn(0.0, clip.duration)
        val sourceSec = EditOps.sampleSourceTime(clip, local)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(clip.sourcePath)
            val frame = retriever.getFrameAtTime(
                (sourceSec * 1_000_000.0).toLong().coerceAtLeast(0L),
                MediaMetadataRetriever.OPTION_CLOSEST,
            ) ?: return null
            val folder = File(context.filesDir, "stills")
            if (!folder.isDirectory && !folder.mkdirs()) return null
            val out = File(folder, "beku-${System.currentTimeMillis()}.png")
            out.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            frame.recycle()
            out.absolutePath
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: java.io.IOException) {
            null
        } catch (_: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }
}
