package org.standalones.concat.spike

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

enum class PhotoFilter(val label: String) {
    ASLI("Asli"),
    HANGAT("Hangat"),
    DINGIN("Dingin"),
    BW("Hitam Putih"),
    VINTAGE("Vintage"),
    CERAH("Cerah"),
    KONTRAS("Kontras"),
    SINEMATIK("Sinematik"),
}

enum class PhotoAspect(val label: String, val ratio: Float?) {
    ASLI("Asli", null),
    SQUARE_1_1("1:1", 1f),
    PORTRAIT_4_5("4:5", 4f / 5f),
    STORY_9_16("9:16", 9f / 16f),
    LANDSCAPE_16_9("16:9", 16f / 9f),
    CLASSIC_4_3("4:3", 4f / 3f),
}

data class PhotoTextOverlay(
    val id: String,
    val text: String,
    val colorArgb: Int = Color.WHITE,
    val sizeSp: Float = 26f,
    val yFraction: Float = 0.82f,
)

data class PhotoEditState(
    val filter: PhotoFilter = PhotoFilter.ASLI,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val rotationDeg: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val aspect: PhotoAspect = PhotoAspect.ASLI,
    val texts: List<PhotoTextOverlay> = emptyList(),
) {
    fun isDefault(defaultAspect: PhotoAspect = PhotoAspect.ASLI): Boolean =
        filter == PhotoFilter.ASLI &&
            kotlin.math.abs(brightness) < 0.5f &&
            kotlin.math.abs(contrast - 1f) < 0.01f &&
            kotlin.math.abs(saturation - 1f) < 0.01f &&
            ((rotationDeg % 360 + 360) % 360) == 0 &&
            !flipH &&
            !flipV &&
            aspect == defaultAspect &&
            texts.isEmpty()
}

data class SavedPhotoResult(val uri: Uri, val inPublicGallery: Boolean)

/**
 * Pure Android Graphics pixel processor for photos and cover thumbnails:
 * handles EXIF orientation, safe downsampling, orientation/flip transforms,
 * real aspect-ratio cropping, filter/brightness/contrast/saturation ColorMatrix passes,
 * crisp outlined text rendering, and JPEG export to MediaStore Pictures/Concat.
 */
object PhotoProcessor {
    fun decodeBitmap(file: File, maxDim: Int = 2048): Bitmap {
        require(file.isFile && file.length() > 0L) { "Berkas foto tidak ditemukan." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        require(rawW > 0 && rawH > 0) { "Berkas bukan foto yang valid." }

        var sample = 1
        while (max(rawW / sample, rawH / sample) > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = requireNotNull(BitmapFactory.decodeFile(file.absolutePath, opts)) {
            "Gagal membaca foto."
        }
        val oriented = applyExifOrientation(file, raw)
        if (oriented !== raw) raw.recycle()

        val maxSide = max(oriented.width, oriented.height)
        if (maxSide <= maxDim) return oriented
        val scale = maxDim.toFloat() / maxSide.toFloat()
        val targetW = (oriented.width * scale).roundToInt().coerceAtLeast(2)
        val targetH = (oriented.height * scale).roundToInt().coerceAtLeast(2)
        val scaled = Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    private fun applyExifOrientation(file: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    fun buildColorMatrix(state: PhotoEditState): ColorMatrix {
        val result = ColorMatrix()
        when (state.filter) {
            PhotoFilter.ASLI -> Unit
            PhotoFilter.HANGAT -> result.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.14f, 0f, 0f, 0f, 8f,
                        0f, 1.03f, 0f, 0f, 2f,
                        0f, 0f, 0.86f, 0f, -6f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
            PhotoFilter.DINGIN -> result.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        0.88f, 0f, 0f, 0f, -6f,
                        0f, 1.02f, 0f, 0f, 2f,
                        0f, 0f, 1.16f, 0f, 10f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
            PhotoFilter.BW -> result.postConcat(ColorMatrix().apply { setSaturation(0f) })
            PhotoFilter.VINTAGE -> result.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        0.393f, 0.769f, 0.189f, 0f, 0f,
                        0.349f, 0.686f, 0.168f, 0f, 0f,
                        0.272f, 0.534f, 0.131f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
            PhotoFilter.CERAH -> {
                result.postConcat(ColorMatrix().apply { setSaturation(1.18f) })
                result.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.06f, 0f, 0f, 0f, 16f,
                            0f, 1.06f, 0f, 0f, 16f,
                            0f, 0f, 1.06f, 0f, 16f,
                            0f, 0f, 0f, 1f, 0f,
                        )
                    )
                )
            }
            PhotoFilter.KONTRAS -> {
                val c = 1.32f
                val t = (-0.5f * c + 0.5f) * 255f
                result.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            c, 0f, 0f, 0f, t,
                            0f, c, 0f, 0f, t,
                            0f, 0f, c, 0f, t,
                            0f, 0f, 0f, 1f, 0f,
                        )
                    )
                )
            }
            PhotoFilter.SINEMATIK -> {
                result.postConcat(ColorMatrix().apply { setSaturation(0.92f) })
                result.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.18f, 0f, 0f, 0f, -12f,
                            0f, 1.12f, 0f, 0f, -10f,
                            0f, 0f, 1.22f, 0f, -4f,
                            0f, 0f, 0f, 1f, 0f,
                        )
                    )
                )
            }
        }

        val sat = state.saturation.coerceIn(0f, 2.0f)
        if (kotlin.math.abs(sat - 1f) > 0.01f) {
            result.postConcat(ColorMatrix().apply { setSaturation(sat) })
        }

        val c = state.contrast.coerceIn(0.5f, 2.0f)
        val b = state.brightness.coerceIn(-100f, 100f)
        if (kotlin.math.abs(c - 1f) > 0.01f || kotlin.math.abs(b) > 0.5f) {
            val t = (-0.5f * c + 0.5f) * 255f + b
            result.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
        }
        return result
    }

    fun render(source: Bitmap, state: PhotoEditState): Bitmap {
        val normRot = ((state.rotationDeg % 360) + 360) % 360
        val oriented = if (normRot != 0 || state.flipH || state.flipV) {
            val m = Matrix().apply {
                postRotate(normRot.toFloat())
                postScale(if (state.flipH) -1f else 1f, if (state.flipV) -1f else 1f)
            }
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
        } else {
            source
        }

        val targetRatio = state.aspect.ratio
        val cropped = if (targetRatio != null && oriented.width > 1 && oriented.height > 1) {
            val curRatio = oriented.width.toFloat() / oriented.height.toFloat()
            val cropW: Int
            val cropH: Int
            if (curRatio > targetRatio) {
                cropH = oriented.height
                cropW = (cropH * targetRatio).roundToInt().coerceIn(2, oriented.width)
            } else {
                cropW = oriented.width
                cropH = (cropW / targetRatio).roundToInt().coerceIn(2, oriented.height)
            }
            val left = ((oriented.width - cropW) / 2).coerceAtLeast(0)
            val top = ((oriented.height - cropH) / 2).coerceAtLeast(0)
            Bitmap.createBitmap(oriented, left, top, cropW, cropH)
        } else {
            oriented
        }
        if (oriented !== source && oriented !== cropped) {
            oriented.recycle()
        }

        val out = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildColorMatrix(state))
        }
        canvas.drawBitmap(cropped, 0f, 0f, paint)
        if (cropped !== source && cropped !== out) {
            cropped.recycle()
        }

        drawTexts(canvas, out.width, out.height, state.texts)
        return out
    }

    private fun drawTexts(canvas: Canvas, width: Int, height: Int, texts: List<PhotoTextOverlay>) {
        if (texts.isEmpty()) return
        val scale = (max(width, height) / 720f).coerceAtLeast(0.45f)
        for (item in texts) {
            val clean = item.text.trim()
            if (clean.isEmpty()) continue
            val textPx = (item.sizeSp.coerceIn(12f, 64f) * scale * 1.4f).coerceAtLeast(14f)
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textSize = textPx
                textAlign = Paint.Align.CENTER
                style = Paint.Style.STROKE
                strokeWidth = (textPx * 0.14f).coerceAtLeast(2f)
                strokeJoin = Paint.Join.ROUND
                color = Color.argb(200, 0, 0, 0)
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textSize = textPx
                textAlign = Paint.Align.CENTER
                style = Paint.Style.FILL
                color = item.colorArgb
            }
            val lines = clean.split('\n').flatMap { wrapLine(it, fillPaint, width * 0.88f) }
            val lineHeight = textPx * 1.2f
            val baseCenterY = height * item.yFraction.coerceIn(0.10f, 0.92f)
            val startY = baseCenterY - ((lines.size - 1) * lineHeight) / 2f
            val cx = width / 2f
            for ((idx, line) in lines.withIndex()) {
                val y = startY + idx * lineHeight
                canvas.drawText(line, cx, y, strokePaint)
                canvas.drawText(line, cx, y, fillPaint)
            }
        }
    }

    internal fun wrapLine(paragraph: String, paint: Paint, maxWidth: Float): List<String> {
        if (paragraph.isBlank()) return listOf("")
        if (paint.measureText(paragraph) <= maxWidth) return listOf(paragraph)
        val out = ArrayList<String>()
        val words = paragraph.split(Regex("\\s+"))
        var current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) out.add(current.toString())
                var remaining = word
                while (remaining.isNotEmpty() && paint.measureText(remaining) > maxWidth) {
                    var count = paint.breakText(remaining, true, maxWidth, null)
                    // Always consume a complete code point, even if one glyph is
                    // wider than the available space, and never split a surrogate pair.
                    if (count <= 0) count = Character.charCount(remaining.codePointAt(0))
                    if (count < remaining.length && count > 0 &&
                        Character.isHighSurrogate(remaining[count - 1]) && Character.isLowSurrogate(remaining[count])) {
                        count = if (count == 1) 2 else count - 1
                    }
                    out.add(remaining.substring(0, count))
                    remaining = remaining.substring(count)
                }
                current = StringBuilder(remaining)
            }
        }
        if (current.isNotEmpty()) out.add(current.toString())
        return out
    }

    fun writeJpeg(bitmap: Bitmap, dest: File, quality: Int = 95): File {
        dest.parentFile?.mkdirs()
        dest.outputStream().use { out ->
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(60, 100), out)
            require(ok) { "Gagal mengodekan foto JPEG." }
        }
        require(dest.isFile && dest.length() > 128L) { "Berkas foto gagal ditulis." }
        return dest
    }

    fun saveToGallery(context: Context, bitmap: Bitmap, prefix: String = "Concat_Foto"): SavedPhotoResult {
        val fileName = "${prefix}_${System.currentTimeMillis()}.jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Concat")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Tidak dapat membuat file di Galeri.")
            try {
                resolver.openOutputStream(uri)?.use { stream ->
                    val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)
                    require(ok) { "Gagal menulis foto ke Galeri." }
                } ?: throw IllegalStateException("Gagal membuka stream Galeri.")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return SavedPhotoResult(uri, inPublicGallery = true)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }

        val publicDir = runCatching {
            @Suppress("DEPRECATION")
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Concat").apply {
                mkdirs()
            }
        }.getOrNull()
        val isPublic = publicDir != null && publicDir.isDirectory && publicDir.canWrite()
        val destDir = if (isPublic) {
            publicDir!!
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "Concat").apply {
                mkdirs()
            }
        }
        val dest = writeJpeg(bitmap, File(destDir, fileName), 95)
        if (isPublic) {
            runCatching {
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("image/jpeg"), null)
            }
        }
        return SavedPhotoResult(Uri.fromFile(dest), inPublicGallery = isPublic)
    }
}
