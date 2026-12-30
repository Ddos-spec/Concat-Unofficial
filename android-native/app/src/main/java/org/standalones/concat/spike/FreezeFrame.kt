package org.standalones.concat.spike

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.MediaKind

/** The frame a clip shows at [atSec] on the timeline, saved as a picture; null when it cannot be read. */
internal object FreezeFrame {
    /** The clip's footage under [atSec], ungraded; a photo clip is read from its file. */
    fun picture(clip: ClipView, atSec: Double): Bitmap? {
        if (MediaKind.isPhoto(clip.sourcePath)) return BitmapFactory.decodeFile(clip.sourcePath)
        val local = (atSec - clip.start).coerceIn(0.0, clip.duration)
        val sourceSec = EditOps.sampleSourceTime(clip, local)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(clip.sourcePath)
            retriever.getFrameAtTime(
                (sourceSec * 1_000_000.0).toLong().coerceAtLeast(0L),
                MediaMetadataRetriever.OPTION_CLOSEST,
            )
        } catch (_: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    fun grab(context: Context, clip: ClipView, atSec: Double): String? {
        val frame = picture(clip, atSec) ?: return null
        return try {
            val folder = File(context.filesDir, "stills")
            if (!folder.isDirectory && !folder.mkdirs()) return null
            val out = File(folder, "beku-${System.currentTimeMillis()}.png")
            out.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.absolutePath
        } catch (_: java.io.IOException) {
            null
        } finally {
            frame.recycle()
        }
    }
}
