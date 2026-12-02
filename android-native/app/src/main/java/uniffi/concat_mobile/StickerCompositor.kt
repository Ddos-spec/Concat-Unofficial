package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.jcodec.common.model.Picture
import kotlin.math.roundToInt

internal class StickerCompositor(stickers: List<TextOverlayItem>) {
    private val timedStickers = stickers.mapNotNull { item -> item.stickerPlacement?.let { item to it } }
    private val rasters = LinkedHashMap<Pair<StickerAsset, Int>, IntArray>(8, 0.75f, true)
    private var cachedPixels = 0

    private fun raster(asset: StickerAsset, side: Int): IntArray {
        val key = asset to side
        rasters[key]?.let { return it }
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val pixels = try {
            StickerAssets.draw(Canvas(bitmap), asset, side / 2f, side / 2f, side.toFloat(), 1f)
            IntArray(side * side).also { bitmap.getPixels(it, 0, side, 0, 0, side, side) }
        } finally {
            bitmap.recycle()
        }
        // Typical previews keep every distinct asset cached. Large exports have a fixed memory budget.
        val budget = 2_097_152
        val iterator = rasters.entries.iterator()
        while (cachedPixels + pixels.size > budget && iterator.hasNext()) {
            cachedPixels -= iterator.next().value.size
            iterator.remove()
        }
        if (pixels.size <= budget) {
            rasters[key] = pixels
            cachedPixels += pixels.size
        }
        return pixels
    }

    /** Render only a sticker's bounding square, then composite it into the signed RGB frame. */
    fun apply(picture: Picture, time: Double) {
        val width = picture.width
        val height = picture.height
        val rgb = picture.getPlaneData(0)
        for ((item, placement) in timedStickers) {
            val opacity = EditOps.textOpacity(item, time).toFloat()
            if (opacity <= 0f) continue
            val side = (minOf(width, height) * placement.scale).roundToInt().coerceAtLeast(1)
            val left = (width * placement.x - side / 2f).roundToInt()
            val top = (height * placement.y - side / 2f).roundToInt()
            val visibleLeft = maxOf(left, 0)
            val visibleTop = maxOf(top, 0)
            val visibleWidth = minOf(left + side, width) - visibleLeft
            val visibleHeight = minOf(top + side, height) - visibleTop
            if (visibleWidth <= 0 || visibleHeight <= 0) continue
            val overlay = raster(placement.asset, side)
            val cropX = visibleLeft - left
            val cropY = visibleTop - top
            for (y in 0 until visibleHeight) {
                for (x in 0 until visibleWidth) {
                    val color = overlay[(cropY + y) * side + cropX + x]
                    val alpha = (Color.alpha(color) * opacity).roundToInt()
                    if (alpha == 0) continue
                    val offset = ((visibleTop + y) * width + visibleLeft + x) * 3
                    for (channel in 0..2) {
                        val background = rgb[offset + channel].toInt() + 128
                        val foreground = when (channel) {
                            0 -> Color.red(color)
                            1 -> Color.green(color)
                            else -> Color.blue(color)
                        }
                        rgb[offset + channel] =
                            (((background * (255 - alpha) + foreground * alpha + 127) / 255) - 128).toByte()
                    }
                }
            }
        }
    }
}
