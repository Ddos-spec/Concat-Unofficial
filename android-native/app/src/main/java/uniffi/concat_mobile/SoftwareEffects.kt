package uniffi.concat_mobile

import org.jcodec.common.model.Picture
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Spatial treatments for the software compositor's packed, signed RGB frames. */
internal object SoftwareEffects {
    /** [time] is the timeline second; effects limited to another part of it are left out. */
    fun apply(picture: Picture, effects: List<String>, time: Double) {
        val active = effects.filter { EffectStrength.activeAt(it, time) }
        FaceShape.of(active)?.let { FaceShape.apply(picture.getPlaneData(0), picture.width, picture.height, it) }
        glows(picture, active, time)
        active.distinct().forEach { tag ->
            look(
                picture, EffectStrength.name(tag).lowercase(), EffectStrength.of(tag).toDouble(),
                (time * EffectStrength.speed(tag)) % 60.0,
                EffectStrength.size(tag).toDouble(), EffectStrength.value(tag, EffectStrength.Param.HUE),
            )
        }
    }

    private fun random(a: Double, b: Double): Double {
        val value = sin(a * 12.9898 + b * 78.233) * 43758.5453
        return value - floor(value)
    }

    /** The CPU twin of the look modes in [GlShaderEffects]; other names are left alone. */
    private fun look(picture: Picture, name: String, s: Double, time: Double, size: Double, hue: Int) {
        val leak = EffectStrength.turn(LEAK, hue)
        val dark = EffectStrength.turn(DARK, hue)
        val pale = EffectStrength.turn(PALE, hue)
        if (name !in looks || s <= 0.0) return
        val width = picture.width
        val height = picture.height
        val data = picture.getPlaneData(0)
        val source = data.copyOf()
        fun get(x: Int, y: Int, c: Int): Int =
            source[(y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)) * 3 + c] + 128
        fun pick(u: Double, v: Double, c: Int): Int = get(floor(u * width).toInt(), floor(v * height).toInt(), c)
        val block = max(1.0, floor(min(width, height) * s / 24.0))
        val grainSize = max(1.0, floor(max(1.0, floor(min(width, height) / 540.0)) * size))
        val tick = floor(time * 12.0)
        val flash = max(0.0, 1.0 - (time * 2.0 - floor(time * 2.0)) * 5.0) * s
        val beat = 1.0 - (time * 1.6 - floor(time * 1.6))
        val zoom = 1.0 + 0.15 * s * beat * beat * beat
        val joltX = sin(time * 47.0) * 0.025 * s
        val joltY = sin(time * 61.0 + 1.7) * 0.025 * s
        val reach = max(1, (max(1.0, min(width, height) / 720.0) * size).roundToInt())
        val clean = DoubleArray(3)
        for (y in 0 until height) {
            val v = (y + 0.5) / height
            val band = floor(v * 24.0)
            val move = if (random(band, tick) >= 0.7) (random(tick, band) - 0.5) * 0.15 * s else 0.0
            for (x in 0 until width) {
                val u = (x + 0.5) / width
                val r = get(x, y, 0).toDouble()
                val g = get(x, y, 1).toDouble()
                val b = get(x, y, 2).toDouble()
                val lum = (r * 0.299 + g * 0.587 + b * 0.114) / 255.0
                // What the effect works out once for the whole pixel.
                val mark: Double = when (name) {
                    "sketsa" -> {
                        val near = max(1, floor(max(1.0, floor(min(width, height) / 540.0)) * size).toInt())
                        fun light(px: Int, py: Int) =
                            (get(px, py, 0) * 0.299 + get(px, py, 1) * 0.587 + get(px, py, 2) * 0.114) / 255.0
                        val gx = light(x + near, y) - light(x - near, y)
                        val gy = light(x, y + near) - light(x, y - near)
                        1.0 - (sqrt(gx * gx + gy * gy) * 3.0).coerceIn(0.0, 1.0)
                    }
                    "hujan" -> {
                        val column = floor(u * 60.0 / size)
                        val drift = v * 1.5 / size - time * (1.5 + random(column, 1.0)) + random(column, 2.0)
                        if (drift - floor(drift) >= 0.85 && u * 60.0 / size - column <= 0.25) 1.0 else 0.0
                    }
                    "salju" -> {
                        val cells = 14.0 / size
                        val qx = u * cells + sin(time + v * 6.0) * 0.3
                        val qy = v * cells * height / width - time * 1.5
                        val cellX = floor(qx)
                        val cellY = floor(qy)
                        val dx = qx - cellX - 0.5 - (random(cellX, cellY) - 0.5) * 0.6
                        val dy = qy - cellY - 0.5 - (random(cellY, cellX) - 0.5) * 0.6
                        val edge = ((sqrt(dx * dx + dy * dy) - 0.08) / 0.08).coerceIn(0.0, 1.0)
                        if (random(cellX + 7.0, cellY + 3.0) >= 0.4) 1.0 - edge * edge * (3.0 - 2.0 * edge) else 0.0
                    }
                    "bocor cahaya" -> {
                        val dx = u - (0.2 + 0.6 * (0.5 + 0.5 * sin(time * 0.7)))
                        val dy = (v - 0.1) * height / width
                        val glow = max(0.0, 1.0 - sqrt(dx * dx + dy * dy) / (0.9 * size))
                        glow * glow * s
                    }
                    else -> 0.0
                }
                if (name == "kurangi noise") {
                    var total = 0.0
                    clean.fill(0.0)
                    for (dy in -2..2) for (dx in -2..2) {
                        val nr = get(x + dx * reach, y + dy * reach, 0)
                        val ng = get(x + dx * reach, y + dy * reach, 1)
                        val nb = get(x + dx * reach, y + dy * reach, 2)
                        val apart = ((nr - r) * (nr - r) + (ng - g) * (ng - g) + (nb - b) * (nb - b)) / 65025.0
                        val weight = exp(-(dx * dx + dy * dy) * 0.2 - apart * 40.0)
                        clean[0] += nr * weight
                        clean[1] += ng * weight
                        clean[2] += nb * weight
                        total += weight
                    }
                    for (channel in 0..2) clean[channel] /= total
                }
                if (name == "buram zoom" || name == "buram") {
                    // Averaged in light, as the shader does.
                    var total = 0.0
                    clean.fill(0.0)
                    fun take(atU: Double, atV: Double, weight: Double) {
                        for (channel in 0..2) clean[channel] += LINEAR[pick(atU, atV, channel)] * weight
                        total += weight
                    }
                    if (name == "buram zoom") {
                        val far = -ln(1.0 - 0.4 * s)
                        for (i in 0 until 24) {
                            val scale = exp(-far * i / 24.0)
                            take(0.5 + (u - 0.5) * scale, 0.5 + (v - 0.5) * scale, 1.0)
                        }
                    } else {
                        val radius = min(width, height) * 0.03 * s * size
                        for (i in 0 until 48) {
                            val k = (i + 0.5) / 48.0
                            val angle = i * 2.3999632
                            take(u + sqrt(k) * radius * cos(angle) / width, v + sqrt(k) * radius * sin(angle) / height, exp(-2.0 * k))
                        }
                    }
                    for (channel in 0..2) {
                        val light = clean[channel] / total
                        clean[channel] = 255.0 * if (light <= 0.0031308) light * 12.92 else 1.055 * light.pow(1.0 / 2.4) - 0.055
                    }
                }
                // Where a bent picture takes this pixel from.
                var fromU = u
                var fromV = v
                if (name == "mata ikan") {
                    val aspect = width.toDouble() / height
                    val qx = (u - 0.5) * aspect
                    val qy = v - 0.5
                    val out = sqrt(qx * qx + qy * qy) / sqrt(aspect * aspect * 0.25 + 0.25)
                    val pulled = 1.0 - 0.6 * s + 0.6 * s * out * out
                    fromU = 0.5 + qx * pulled / aspect
                    fromV = 0.5 + qy * pulled
                } else if (name == "pusaran") {
                    val qx = (u - 0.5) * width
                    val qy = (v - 0.5) * height
                    val near = (sqrt(qx * qx + qy * qy) / height / (0.7 * size)).coerceIn(0.0, 1.0)
                    val angle = 4.0 * s * (1.0 - near * near * (3.0 - 2.0 * near))
                    fromU = (qx * cos(angle) - qy * sin(angle)) / width + 0.5
                    fromV = (qx * sin(angle) + qy * cos(angle)) / height + 0.5
                }
                var dot = 0.0
                if (name == "halftone") {
                    val cell = max(4.0, floor(min(width, height) / 120.0 * size))
                    val middleX = (floor((x + 0.5) / cell) + 0.5) * cell
                    val middleY = (floor((y + 0.5) / cell) + 0.5) * cell
                    val level = (
                        pick(middleX / width, middleY / height, 0) * 0.299 + pick(middleX / width, middleY / height, 1) * 0.587 +
                            pick(middleX / width, middleY / height, 2) * 0.114
                        ) / 255.0
                    val radius = sqrt(1.0 - level.coerceIn(0.0, 1.0)) * cell * 0.7071
                    val away = sqrt((x + 0.5 - middleX) * (x + 0.5 - middleX) + (y + 0.5 - middleY) * (y + 0.5 - middleY))
                    val edge = ((away - radius + 0.75) / 1.5).coerceIn(0.0, 1.0)
                    dot = 1.0 - edge * edge * (3.0 - 2.0 * edge)
                }
                for (c in 0..2) {
                    val own = if (c == 0) r else if (c == 1) g else b
                    val value: Double = when (name) {
                        "kurangi noise" -> own + (clean[c] - own) * s
                        "mata ikan", "pusaran" -> pick(fromU, fromV, c).toDouble()
                        "halftone" -> own + ((1.0 - dot) * 255.0 - own) * s
                        "buram zoom", "buram" -> clean[c]
                        "negatif" -> own + (255.0 - 2.0 * own) * s
                        "piksel" -> pick(
                            (floor(u * width / block) + 0.5) * block / width,
                            (floor(v * height / block) + 0.5) * block / height, c,
                        ).toDouble()
                        "glitch" -> pick(u + move + (1 - c) * 0.012 * s, v, c).toDouble()
                        "vinyet" -> {
                            val distance = sqrt((u - 0.5) * (u - 0.5) + (v - 0.5) * (v - 0.5)) * 1.414 / size
                            val edge = ((distance - 0.35) / 0.65).coerceIn(0.0, 1.0)
                            own * (1.0 - s * edge * edge * (3.0 - 2.0 * edge))
                        }
                        "bintik" -> own + (random(floor(x / grainSize) + floor(time * 24.0), floor(y / grainSize)) - 0.5) * 89.25 * s
                        "cermin ganda" -> own + (pick(min(u, 1.0 - u), v, c) - own) * s
                        "kaleidoskop" -> own + (pick(min(u, 1.0 - u), min(v, 1.0 - v), c) - own) * s
                        "kilat" -> own + (255.0 - own) * flash
                        "zoom denyut" -> pick((u - 0.5) / zoom + 0.5, (v - 0.5) / zoom + 0.5, c).toDouble()
                        "getar" -> pick(
                            (u - 0.5) / (1.0 + 0.06 * s) + 0.5 + joltX, (v - 0.5) / (1.0 + 0.06 * s) + 0.5 + joltY, c,
                        ).toDouble()
                        "aberasi" -> if (c == 1) own else {
                            val way = if (c == 0) 0.03 * s else -0.03 * s
                            pick(u + (u - 0.5) * way, v + (v - 0.5) * way, c).toDouble()
                        }
                        "posterisasi" -> {
                            val levels = floor(24.0 - 21.0 * s + 0.5)
                            floor(own / 255.0 * levels + 0.5) / levels * 255.0
                        }
                        "termal" -> {
                            val stop = when {
                                lum < 0.33 -> lum / 0.33
                                lum < 0.66 -> (lum - 0.33) / 0.33
                                else -> (lum - 0.66) / 0.34
                            }
                            val band = if (lum < 0.33) 0 else if (lum < 0.66) 1 else 2
                            val from = HEAT[band][c]
                            own + ((from + (HEAT[band + 1][c] - from) * stop) * 255.0 - own) * s
                        }
                        "sketsa" -> own + (mark * 255.0 - own) * s
                        "gelombang" -> pick(u + sin(v * 22.0 / size + time * 4.0) * 0.02 * s, v, c).toDouble()
                        "hujan" -> {
                            val dim = own * (1.0 - 0.15 * s)
                            dim + (RAIN[c] * 255.0 - dim) * 0.6 * s * mark
                        }
                        "salju" -> {
                            val cold = own + (SNOW[c] * 255.0 - own) * 0.08 * s
                            cold + (255.0 - cold) * mark * s
                        }
                        "bocor cahaya" -> 255.0 - (255.0 - own) * (1.0 - leak[c] * mark)
                        "dua warna" -> own + ((dark[c] + (pale[c] - dark[c]) * lum) * 255.0 - own) * s
                        "layar lebar" -> if (kotlin.math.abs(v - 0.5) > 0.5 - 0.14 * s) 0.0 else own
                        "ubin" -> {
                            val n = max(2.0, floor(2.0 * size + 0.5))
                            own + (pick(u * n - floor(u * n), v * n - floor(v * n), c) - own) * s
                        }
                        "garis tv" -> {
                            val line = v * 120.0 / size
                            if (line - floor(line) >= 0.5) own * (1.0 - 0.45 * s) else own
                        }
                        "malam hijau" -> {
                            val speck = random(floor(x / 2.0) + floor(time * 24.0), floor(y / 2.0)) - 0.5
                            val glow = (lum * 1.4 + speck * 0.12).coerceIn(0.0, 1.0)
                            val tint = if (c == 0) 0.2 else if (c == 1) 1.0 else 0.25
                            own + (glow * tint * 255.0 - own) * s
                        }
                        "gema" -> {
                            val near = 1.0 + 0.08 * s * size
                            val far = 1.0 + 0.16 * s * size
                            own * 0.5 + pick((u - 0.5) / near + 0.5, (v - 0.5) / near + 0.5, c) * 0.3 +
                                pick((u - 0.5) / far + 0.5, (v - 0.5) / far + 0.5, c) * 0.2
                        }
                        "pelangi" -> {
                            val angle = time * 2.0 + u * 6.2831853
                            val grey = (r + g + b) / 3.0
                            val cross = 0.57735 * if (c == 0) b - g else if (c == 1) r - b else g - r
                            val hued = (own * cos(angle) + cross * sin(angle) + grey * (1.0 - cos(angle))).coerceIn(0.0, 255.0)
                            own + (hued - own) * s
                        }
                        else -> {
                            val brown = when (c) {
                                0 -> 0.393 * r + 0.769 * g + 0.189 * b
                                1 -> 0.349 * r + 0.686 * g + 0.168 * b
                                else -> 0.272 * r + 0.534 * g + 0.131 * b
                            }
                            own + (min(brown, 255.0) - own) * s
                        }
                    }
                    data[(y * width + x) * 3 + c] = (value.roundToInt().coerceIn(0, 255) - 128).toByte()
                }
            }
        }
    }

    private val LINEAR = DoubleArray(256) {
        val v = it / 255.0
        if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    // The same colours as the shader.
    private val HEAT = arrayOf(
        doubleArrayOf(0.05, 0.0, 0.3), doubleArrayOf(0.6, 0.0, 0.6),
        doubleArrayOf(1.0, 0.35, 0.0), doubleArrayOf(1.0, 1.0, 0.6),
    )
    private val RAIN = doubleArrayOf(0.8, 0.85, 1.0)
    private val SNOW = doubleArrayOf(0.85, 0.9, 1.0)
    private val LEAK = doubleArrayOf(1.0, 0.55, 0.2)
    private val DARK = doubleArrayOf(0.16, 0.05, 0.36)
    private val PALE = doubleArrayOf(0.55, 1.0, 0.9)

    private val looks = setOf(
        "negatif", "piksel", "glitch", "vinyet", "bintik", "cermin ganda", "kaleidoskop", "kilat", "zoom denyut",
        "getar", "aberasi", "sepia", "posterisasi", "termal", "sketsa", "gelombang", "hujan", "salju",
        "bocor cahaya", "dua warna", "kurangi noise", "mata ikan", "pusaran", "halftone", "buram zoom", "buram",
        "layar lebar", "ubin", "garis tv", "malam hijau", "gema", "pelangi",
    )

    private fun glows(picture: Picture, effects: List<String>, time: Double) {
        fun tagOf(name: String): String? = effects.firstOrNull { EffectStrength.name(it).equals(name, true) }
        fun strengthOf(name: String): Double = tagOf(name)?.let { EffectStrength.of(it).toDouble() } ?: 0.0
        val halo = strengthOf("Halo Blur")
        val bloom = strengthOf("Bloom Pulse")
        val neon = strengthOf("Neon Glow")
        val retro = strengthOf("Retro DV")
        val smooth = effects.firstOrNull {
            it.contains("Skin Smooth", true) || it.startsWith("SkinSmooth:", true)
        }?.substringBefore('@')
        if (halo == 0.0 && bloom == 0.0 && neon == 0.0 && retro == 0.0 && smooth == null) return
        val width = picture.width
        val height = picture.height
        if (width < 2 || height < 2) return
        val pixels = picture.getPlaneData(0)
        val source = IntArray(width * height * 3) { pixels[it].toInt() + 128 }
        // Each glow has its own size; glows of the same size share one blur.
        val base = (minOf(width, height) / 180).coerceIn(1, 8)
        val blurs = HashMap<Int, IntArray>()
        fun blurred(name: String?): IntArray {
            val size = name?.let(::tagOf)?.let(EffectStrength::size) ?: 1f
            val radius = (base * size).roundToInt().coerceIn(1, 24)
            return blurs.getOrPut(radius) { boxBlur(source, width, height, radius) }
        }
        val soft = blurred(null)
        val haloBlur = blurred("Halo Blur")
        val bloomBlur = blurred("Bloom Pulse")
        val neonBlur = blurred("Neon Glow")
        val skinStrength = if (smooth == null) 0.0 else
            if (':' in smooth) EffectStrength.of(smooth).toDouble() else 0.65
        val retouch = effects.firstOrNull { it.startsWith("Skin") }.orEmpty()
        val bright = EffectStrength.value(retouch, EffectStrength.Param.BRIGHT) / 100.0
        val tone = EffectStrength.value(retouch, EffectStrength.Param.TONE) / 100.0
        val beat = time * (tagOf("Bloom Pulse")?.let(EffectStrength::speed) ?: 1f)
        val pulse = 0.25 + 0.15 * (0.5 + 0.5 * sin(beat * 3.0))
        val tint = EffectStrength.turn(
            doubleArrayOf(0.85, 0.35, 1.0),
            tagOf("Neon Glow")?.let { EffectStrength.value(it, EffectStrength.Param.HUE) } ?: 0,
        )
        for (i in 0 until width * height) {
            val p = i * 3
            val r = source[p]; val g = source[p + 1]; val b = source[p + 2]
            val skin = r > 60 && r > g && g > b && r - b > 12 && r - g > 4
            val light = (r * 0.299 + g * 0.587 + b * 0.114) / 255.0
            for (c in 0..2) {
                var value = source[p + c].toDouble()
                if (skin && skinStrength > 0) value += (soft[p + c] - value) * skinStrength * 0.65
                if (skin) {
                    value += bright * 0.18 * (255.0 - value)
                    value += tone * 0.06 * 255.0 * (1 - c)
                }
                if (halo > 0) value += (haloBlur[p + c] - value) * 0.5 * halo
                if (bloom > 0) value += bloomBlur[p + c] * pulse * ((light - 0.45) / 0.55).coerceIn(0.0, 1.0) * bloom
                if (neon > 0) {
                    val edge = kotlin.math.abs(source[p + c] - neonBlur[p + c]).toDouble()
                    value += (edge * tint[c] * 0.65 + neonBlur[p + c] * tint[c] * light * 0.12) * neon
                }
                if (retro > 0 && (i / width) % 3 == 0) value *= 1.0 - 0.12 * retro
                pixels[p + c] = (value.roundToInt().coerceIn(0, 255) - 128).toByte()
            }
        }
    }

    /** A separable box blur has constant work per pixel, independent of radius. */
    private fun boxBlur(source: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val temp = IntArray(source.size)
        val blurred = IntArray(source.size)
        for (y in 0 until height) for (c in 0..2) {
            var sum = 0
            for (dx in -radius..radius) sum += source[(y * width + dx.coerceIn(0, width - 1)) * 3 + c]
            for (x in 0 until width) {
                temp[(y * width + x) * 3 + c] = sum / (2 * radius + 1)
                sum -= source[(y * width + (x - radius).coerceIn(0, width - 1)) * 3 + c]
                sum += source[(y * width + (x + radius + 1).coerceIn(0, width - 1)) * 3 + c]
            }
        }
        for (x in 0 until width) for (c in 0..2) {
            var sum = 0
            for (dy in -radius..radius) sum += temp[(dy.coerceIn(0, height - 1) * width + x) * 3 + c]
            for (y in 0 until height) {
                blurred[(y * width + x) * 3 + c] = sum / (2 * radius + 1)
                sum -= temp[((y - radius).coerceIn(0, height - 1) * width + x) * 3 + c]
                sum += temp[((y + radius + 1).coerceIn(0, height - 1) * width + x) * 3 + c]
            }
        }
        return blurred
    }
}
