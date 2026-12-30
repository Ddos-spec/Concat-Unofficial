package uniffi.concat_mobile

import kotlin.math.PI
import kotlin.math.sin

/** Animations a sticker can wear: the titles' entrances, and a few that keep going. */
internal object StickerMotion {
    val options: Map<String, String> = linkedMapOf(
        "" to "Tanpa",
        "POP" to "Muncul",
        "SPRING" to "Pegas",
        "SLIDE" to "Naik",
        "ZOOM" to "Perbesar",
        "FADE" to "Pudar",
        "WAVE" to "Melayang",
        "PULSE" to "Denyut",
        "SPIN" to "Putar",
        "SWING" to "Ayun",
    )

    /** Size factor [seconds] into the sticker. */
    fun scale(animation: String, seconds: Double): Float =
        if (animation == "PULSE") (1.0 + 0.12 * sin(seconds * 2.0 * PI * 1.2)).toFloat() else 1f

    /** Extra clockwise degrees [seconds] into the sticker. */
    fun turn(animation: String, seconds: Double): Float = when (animation) {
        "SPIN" -> ((seconds * 180.0) % 360.0).toFloat()
        "SWING" -> (15.0 * sin(seconds * 2.0 * PI)).toFloat()
        else -> 0f
    }
}
