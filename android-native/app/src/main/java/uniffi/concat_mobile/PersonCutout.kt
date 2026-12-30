package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Color
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/** How surely each point belongs to a person, on the segmenter's own grid. */
internal class PersonMask(val width: Int, val height: Int, val confidence: FloatArray) {
    /** How much of the point ([x], [y]) of a [w] by [h] picture to keep, soft along the outline. */
    fun alpha(x: Int, y: Int, w: Int, h: Int): Float {
        val gx = ((x + 0.5f) * width / w - 0.5f).coerceIn(0f, width - 1f)
        val gy = ((y + 0.5f) * height / h - 0.5f).coerceIn(0f, height - 1f)
        val x0 = gx.toInt()
        val y0 = gy.toInt()
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val tx = gx - x0
        val ty = gy - y0
        val top = confidence[y0 * width + x0] * (1f - tx) + confidence[y0 * width + x1] * tx
        val bottom = confidence[y1 * width + x0] * (1f - tx) + confidence[y1 * width + x1] * tx
        val sure = top * (1f - ty) + bottom * ty
        val t = ((sure - 0.35f) / 0.3f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

/** Keeps the people in a picture and removes the rest, with ML Kit's on-device selfie model. */
internal object PersonCutout {
    /** The value of a clip's `cutout` that keeps its people. */
    const val KEY = "person"

    /** The model; tests put their own here, as ML Kit needs a phone. Blocks. */
    @Volatile
    var segment: (Bitmap) -> PersonMask = ::mlKit

    private val segmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                // Each frame on its own: preview and export jump between files and times.
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .enableRawSizeMask()
                .build(),
        )
    }

    private val done = WeakHashMap<Bitmap, Bitmap>()

    private fun mlKit(picture: Bitmap): PersonMask {
        val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(picture, 0)), 30, TimeUnit.SECONDS)
        val buffer = mask.buffer
        buffer.rewind()
        val values = FloatArray(mask.width * mask.height) { buffer.float }
        return PersonMask(mask.width, mask.height, values)
    }

    /** The mask of [picture]. Never call it on the main thread. */
    fun mask(picture: Bitmap): PersonMask {
        val long = max(picture.width, picture.height)
        var small = if (long <= 512) picture else Bitmap.createScaledBitmap(
            picture,
            (picture.width * 512f / long).roundToInt().coerceAtLeast(32),
            (picture.height * 512f / long).roundToInt().coerceAtLeast(32),
            true,
        )
        if (small.config != Bitmap.Config.ARGB_8888) small = small.copy(Bitmap.Config.ARGB_8888, false)
        return segment(small)
    }

    /** [picture] with everything but people see-through. Never call it on the main thread. */
    fun apply(picture: Bitmap): Bitmap {
        synchronized(done) { done[picture] }?.let { return it }
        val mask = mask(picture)
        val w = picture.width
        val h = picture.height
        val pixels = IntArray(w * h)
        picture.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val color = pixels[i]
            val alpha = (Color.alpha(color) * mask.alpha(i % w, i / w, w, h)).roundToInt()
            pixels[i] = (color and 0x00FFFFFF) or (alpha shl 24)
        }
        val out = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        synchronized(done) { done[picture] = out }
        return out
    }
}
