package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Still frames for photos and for video layers that are drawn on a Canvas. */
internal interface FrameSource {
    fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap?

    /**
     * The picture at [sourceSec] made from the frames either side of it, for smooth slow motion;
     * null while it is not ready.
     */
    fun between(path: String, sourceSec: Double, maxSide: Int): Bitmap? {
        val position = sourceSec * 30.0
        val index = position.toLong()
        val t = (position - index).toFloat()
        val first = frame(path, index / 30.0, maxSide) ?: return null
        if (t < 0.05f) return first
        val second = frame(path, (index + 1) / 30.0, maxSide) ?: return first
        if (second.width != first.width || second.height != first.height) return first
        val w = first.width
        val h = first.height
        val a = IntArray(w * h).also { first.getPixels(it, 0, w, 0, 0, w, h) }
        val b = IntArray(w * h).also { second.getPixels(it, 0, w, 0, 0, w, h) }
        return Bitmap.createBitmap(FrameInterpolation.between(a, b, w, h, t), w, h, Bitmap.Config.ARGB_8888)
    }

    /** [frame] with everything but people see-through; null while it is not ready. */
    fun cutout(path: String, sourceSec: Double, maxSide: Int): Bitmap? =
        frame(path, sourceSec, maxSide)?.let(PersonCutout::apply)

    /** The frame with the body effect [style] drawn round the people in it. */
    fun body(path: String, sourceSec: Double, maxSide: Int, style: String): Bitmap? =
        frame(path, sourceSec, maxSide)?.let { BodyFx.apply(it, style, sourceSec) }
}

/** Small LRU of decoded frames. Calls are synchronised: MediaMetadataRetriever is not thread safe. */
internal class FrameCache(private val capacity: Int = 12) : FrameSource {
    private val frames = LinkedHashMap<Triple<String, Long, Int>, Bitmap>(16, 0.75f, true)
    private val retrievers = HashMap<String, MediaMetadataRetriever>()

    @Synchronized
    override fun frame(path: String, sourceSec: Double, maxSide: Int): Bitmap? {
        val photo = MediaKind.isPhoto(path)
        val index = if (photo) 0L else (sourceSec * 30.0).roundToLong().coerceAtLeast(0L)
        val key = Triple(path, index, maxSide)
        frames[key]?.let { return it }
        val bitmap = runCatching {
            if (photo) loadPhoto(path, maxSide) else loadVideoFrame(path, index * 1_000_000L / 30L, maxSide)
        }.getOrNull() ?: return null
        frames[key] = bitmap
        // Dropped bitmaps are left to the garbage collector: Compose may still be drawing them.
        while (frames.size > capacity) frames.remove(frames.keys.first())
        return bitmap
    }

    private fun loadVideoFrame(path: String, timeUs: Long, maxSide: Int): Bitmap? {
        val retriever = retrievers.getOrPut(path) { MediaMetadataRetriever().apply { setDataSource(path) } }
        val full = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        return bounded(full, maxSide)
    }

    @Synchronized
    fun close() {
        retrievers.values.forEach { runCatching { it.release() } }
        retrievers.clear()
        frames.clear()
    }

    companion object {
        private fun bounded(source: Bitmap, maxSide: Int): Bitmap {
            val longest = max(source.width, source.height)
            if (longest <= maxSide) return source
            val scale = maxSide.toFloat() / longest
            return Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        }

        /** Width and height after EXIF rotation, or null when the file is not an image. */
        fun photoSize(path: String): Pair<Int, Int>? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val turned = exifDegrees(path) % 180 != 0
            return if (turned) bounds.outHeight to bounds.outWidth else bounds.outWidth to bounds.outHeight
        }

        fun loadPhoto(path: String, maxSide: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val options = BitmapFactory.Options()
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            options.inSampleSize = sample
            val decoded = BitmapFactory.decodeFile(path, options) ?: return null
            val sized = bounded(decoded, maxSide)
            val degrees = exifDegrees(path)
            if (degrees == 0) return sized
            val turn = Matrix().apply { postRotate(degrees.toFloat()) }
            return Bitmap.createBitmap(sized, 0, 0, sized.width, sized.height, turn, true)
        }

        private fun exifDegrees(path: String): Int = runCatching {
            when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
                else -> 0
            }
        }.getOrDefault(0)
    }
}
