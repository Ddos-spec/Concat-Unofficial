package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay

/** One texture for all stickers, so overlapping assets do not exhaust GL texture units. */
@UnstableApi
internal class StickerBitmapOverlay(items: List<TextOverlayItem>) : BitmapOverlay() {
    private val stickers = items.mapNotNull { item -> item.stickerPlacement?.let { item to it } }
    private var bitmap: Bitmap? = null
    private var canvas: Canvas? = null
    private var previousOpacity: FloatArray? = null

    override fun configure(videoSize: Size) {
        val current = bitmap
        if (current?.width == videoSize.width && current.height == videoSize.height) return
        current?.recycle()
        val raster = Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888)
        bitmap = raster
        canvas = Canvas(raster)
        previousOpacity = null
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val raster = checkNotNull(bitmap)
        val drawing = checkNotNull(canvas)
        val timelineSec = presentationTimeUs / 1_000_000.0
        val opacity = FloatArray(stickers.size) { EditOps.textOpacity(stickers[it].first, timelineSec).toFloat() }
        if (previousOpacity?.contentEquals(opacity) == true) return raster
        previousOpacity = opacity
        raster.eraseColor(Color.TRANSPARENT)
        val shortest = minOf(raster.width, raster.height)
        stickers.forEachIndexed { index, (_, placement) ->
            StickerAssets.draw(
                drawing,
                placement.asset,
                raster.width * placement.x,
                raster.height * placement.y,
                shortest * placement.scale,
                opacity[index],
            )
        }
        return raster
    }

    override fun release() {
        try {
            super.release()
        } finally {
            canvas = null
            previousOpacity = null
            bitmap?.recycle()
            bitmap = null
        }
    }
}
