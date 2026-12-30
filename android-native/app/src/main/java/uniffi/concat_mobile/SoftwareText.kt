package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.jcodec.common.model.Picture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** 12 deterministic CapCut-grade kinetic typography presets matching Rust `concat_text::kinetic::Preset`. */
enum class KineticPreset {
    POP, SPRING, TYPEWRITER, WAVE, KARAOKE, HIGHLIGHT, NEON, SLIDE, BLUR, GLITCH, ZOOM, FADE
}

/** Deterministic kinetic animation sample for a text clip at local `elapsed` seconds. */
data class KineticSample(
    val alpha: Float,
    val scale: Float,
    val offsetYEm: Float,
    val revealFraction: Float,
    val plateAlpha: Float,
    val glow: Float,
)

/** Render shaped Android text into the software compositor's signed RGB frame. */
internal object SoftwareText {
    /**
     * How many characters of [text] a karaoke caption has lit after [elapsed] seconds, or null
     * when the word times do not fit the words (the text was edited, or it never had any).
     */
    fun karaokeChars(text: String, wordStarts: List<Double>, elapsed: Double): Int? {
        val words = Regex("\\S+").findAll(text).toList()
        if (wordStarts.isEmpty() || words.size != wordStarts.size) return null
        val spoken = wordStarts.indexOfLast { it <= elapsed + 1e-6 }
        return if (spoken < 0) 0 else words[spoken].range.last + 1
    }

    fun sampleKinetic(
        preset: KineticPreset,
        elapsed: Double,
        duration: Double,
        charCount: Int = 8,
    ): KineticSample {
        if (elapsed < 0.0 || duration <= 0.0) {
            return KineticSample(0f, 1f, 0f, 0f, 0f, 0f)
        }
        val win = duration.coerceAtMost(0.5).coerceAtLeast(1e-4)
        val p = (elapsed / win).coerceIn(0.0, 1.0)
        val smooth = p * p * (3.0 - 2.0 * p)
        var alpha = 1.0
        var scale = 1.0
        var yEm = 0.0
        var reveal = 1.0
        var plate = 0.0
        var glow = 0.0
        when (preset) {
            KineticPreset.POP -> scale = 0.65 + 0.35 * smooth + 0.20 * sin(p * PI)
            KineticPreset.SPRING -> scale = 1.0 - 0.5 * exp(-5.0 * p) * cos(12.0 * p) * (1.0 - p)
            KineticPreset.TYPEWRITER -> {
                val n = charCount.coerceAtLeast(1).toDouble()
                reveal = floor(p * n) / n
            }
            KineticPreset.WAVE -> yEm = 0.18 * sin(elapsed * 8.0)
            KineticPreset.KARAOKE -> reveal = (elapsed / duration).coerceIn(0.0, 1.0)
            KineticPreset.HIGHLIGHT -> plate = if (elapsed <= duration) smooth else 0.0
            KineticPreset.NEON -> glow = 0.3 + 0.7 * sin(elapsed * 8.0).pow(2)
            KineticPreset.SLIDE -> { yEm = 0.6 * (1.0 - smooth); alpha = smooth }
            KineticPreset.BLUR -> alpha = smooth
            KineticPreset.GLITCH -> {
                val frame = floor(elapsed * 30.0).toLong()
                alpha = if (p < 1.0 && (frame * 37L) % 5L == 0L) 0.25 else 1.0
            }
            KineticPreset.ZOOM -> scale = 0.4 + 0.6 * smooth + 0.35 * sin(p * PI).pow(2)
            KineticPreset.FADE -> alpha = smooth
        }
        return KineticSample(
            alpha = alpha.toFloat().coerceIn(0f, 1f),
            scale = scale.toFloat(),
            offsetYEm = yEm.toFloat(),
            revealFraction = reveal.toFloat().coerceIn(0f, 1f),
            plateAlpha = plate.toFloat().coerceIn(0f, 1f),
            glow = glow.toFloat().coerceIn(0f, 1f),
        )
    }

    fun apply(picture: Picture, texts: List<TextOverlayItem>, time: Double) {
        val active = texts.mapNotNull { item ->
            val opacity = EditOps.textOpacity(item, time).coerceIn(0.0, 1.0)
            if (opacity <= 0.0 || item.text.isEmpty()) null else item to opacity
        }
        if (active.isEmpty()) return
        val width = picture.width
        val height = picture.height
        if (width < 2 || height < 2) return
        val availableWidth = (width * 0.9f).roundToInt().coerceAtLeast(1)
        val availableHeight = (height * 0.8f).roundToInt().coerceAtLeast(1)
        var size = (height * 0.04f).coerceAtLeast(14f)
        fun layouts(textSize: Float): List<StaticLayout> = active.map { (item, opacity) ->
            val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.textSize = textSize
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                color = item.colorArgb
                alpha = (Color.alpha(item.colorArgb) * opacity).roundToInt().coerceIn(0, 255)
            }
            StaticLayout.Builder.obtain(item.text, 0, item.text.length, paint, availableWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(true)
                .build()
        }
        var layouts = layouts(size)
        while (layouts.sumOf { it.height } > availableHeight && size > 6f) {
            size = (size * 0.85f).coerceAtLeast(6f)
            layouts = layouts(size)
        }
        require(layouts.sumOf { it.height } <= height) { "Teks terlalu panjang untuk ukuran video ini." }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val layoutHeight = layouts.sumOf { it.height }
            var y = (height * 0.9f - layoutHeight).coerceIn(0f, (height - layoutHeight).toFloat())
            val x = (width - availableWidth) / 2f
            for (layout in layouts) {
                canvas.save()
                canvas.translate(x, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height
            }
            val overlay = IntArray(width * height)
            bitmap.getPixels(overlay, 0, width, 0, 0, width, height)
            val rgb = picture.getPlaneData(0)
            for (i in overlay.indices) {
                val pixel = overlay[i]
                val alpha = Color.alpha(pixel)
                if (alpha == 0) continue
                val offset = i * 3
                val inverse = 255 - alpha
                for (channel in 0..2) {
                    val background = rgb[offset + channel].toInt() + 128
                    val foreground = when (channel) { 0 -> Color.red(pixel); 1 -> Color.green(pixel); else -> Color.blue(pixel) }
                    rgb[offset + channel] = (((background * inverse + foreground * alpha + 127) / 255) - 128).toByte()
                }
            }
        } finally {
            bitmap.recycle()
        }
    }
}
