package uniffi.concat_mobile

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Effect tags carry their intensity as "Name:NN" (percent); a bare name is 100%. An effect that
 * only covers part of the video ends in "@start-end", in timeline seconds. Sliders moved off their
 * default follow the intensity, as in "Salju:80;v=150;u=200".
 */
internal object EffectStrength {
    fun name(tag: String): String = tag.substringBefore('@').substringBefore(';').substringBefore(':').trim()

    /** A slider an effect has besides its intensity. */
    enum class Param(val key: String, val label: String, val min: Int, val max: Int, val default: Int) {
        SPEED("v", "Kecepatan", 25, 300, 100),
        SIZE("u", "Ukuran", 25, 300, 100),
        HUE("w", "Warna", 0, 359, 0),
        BRIGHT("b", "Cerahkan Kulit", 0, 100, 0),
        TONE("t", "Rona Kulit", -100, 100, 0),
    }

    private val retouched = setOf("skinsmooth", "skin smooth")

    private val moving = setOf(
        "glitch", "getar", "zoom denyut", "kilat", "bintik", "bloom pulse", "gelombang", "hujan", "salju",
        "bocor cahaya", "malam hijau", "pelangi",
    )
    private val sized = setOf(
        "halo blur", "bloom pulse", "neon glow", "vinyet", "bintik", "gelombang", "hujan", "salju", "sketsa",
        "bocor cahaya", "kurangi noise", "pusaran", "halftone", "buram", "ubin", "garis tv", "gema",
    )
    private val tinted = setOf("neon glow", "bocor cahaya", "dua warna")

    /** The sliders [name] has, in the order the panel shows them. */
    fun params(name: String): List<Param> {
        val key = name(name).lowercase()
        return listOfNotNull(
            Param.SPEED.takeIf { key in moving },
            Param.SIZE.takeIf { key in sized },
            Param.HUE.takeIf { key in tinted },
            Param.BRIGHT.takeIf { key in retouched },
            Param.TONE.takeIf { key in retouched },
        )
    }

    fun value(tag: String, param: Param): Int {
        val stored = tag.substringBefore('@').split(';').drop(1)
            .firstOrNull { it.substringBefore('=') == param.key }
        return stored?.substringAfter('=', "")?.toIntOrNull()?.coerceIn(param.min, param.max) ?: param.default
    }

    /** [tag] with one slider moved; a slider back at its default leaves no trace. */
    fun with(tag: String, param: Param, value: Int): String {
        val plain = tag.substringBefore('@')
        val window = tag.substring(plain.length)
        val parts = plain.split(';')
        val others = parts.drop(1).filterNot { it.substringBefore('=') == param.key }
        val kept = value.coerceIn(param.min, param.max)
        val added = if (kept == param.default) emptyList() else listOf("${param.key}=$kept")
        return (listOf(parts.first()) + others + added).joinToString(";") + window
    }

    /** Every slider of [from] that was moved, applied to [to]. */
    fun carry(from: String, to: String): String =
        Param.entries.fold(to) { tag, param -> with(tag, param, value(from, param)) }

    fun speed(tag: String): Float = value(tag, Param.SPEED) / 100f

    fun size(tag: String): Float = value(tag, Param.SIZE) / 100f

    /** [color] turned around the grey axis by [degrees], the same sum as the shader's. */
    fun turn(color: DoubleArray, degrees: Int): DoubleArray {
        if (degrees % 360 == 0) return color
        val angle = Math.toRadians(degrees.toDouble())
        val co = kotlin.math.cos(angle)
        val si = kotlin.math.sin(angle)
        val axis = 0.57735
        val dot = axis * (color[0] + color[1] + color[2])
        val cross = doubleArrayOf(
            axis * color[2] - axis * color[1],
            axis * color[0] - axis * color[2],
            axis * color[1] - axis * color[0],
        )
        return DoubleArray(3) { (color[it] * co + cross[it] * si + axis * dot * (1.0 - co)).coerceIn(0.0, 1.0) }
    }

    fun window(tag: String): ClosedFloatingPointRange<Double>? {
        val text = tag.substringAfter('@', "")
        val start = text.substringBefore('-').toDoubleOrNull() ?: return null
        val end = text.substringAfter('-', "").toDoubleOrNull() ?: return null
        return if (end > start) start..end else null
    }

    fun activeAt(tag: String, seconds: Double): Boolean {
        val window = window(tag) ?: return true
        return seconds >= window.start && seconds < window.endInclusive
    }

    /** [tag] limited to [start]..[end]. */
    fun windowed(tag: String, start: Double, end: Double): String =
        "%s@%.2f-%.2f".format(java.util.Locale.US, tag.substringBefore('@'), start, end)

    fun of(tag: String): Float {
        val percent = tag.substringBefore('@').substringBefore(';').substringAfter(':', "100").trim().toFloatOrNull()
            ?: return 1f
        return if (percent.isFinite()) (percent / 100f).coerceIn(0f, 1f) else 1f
    }
    fun tag(name: String, percent: Int): String =
        if (percent >= 100 && name != "SkinSmooth") name else "$name:${percent.coerceIn(0, 100)}"
}

/** Shared, bounded single-texture effects. Media3 owns framebuffer allocation
 * and output texture lifetimes; each instance owns exactly one GL program. */
@OptIn(UnstableApi::class)
internal object GlShaderEffects {
    private enum class Mode(val code: Int) {
        SKIN(1), HALO(2), BLOOM(3), NEON(4), RETRO(5), CIRCLE(6), LEFT(7), GREEN(8), BLUE(9), OPACITY(10),
        MONO(11), INVERT(12), PIXEL(13), GLITCH(14), VIGNETTE(15), GRAIN(16), MIRROR(17), KALEIDOSCOPE(18),
        FLASH(19), ZOOM(20), SHAKE(21), ABERRATION(22), SEPIA(23), KEY(24), SHAPE(25), POSTER(26), THERMAL(27),
        SKETCH(28), WAVE(29), RAIN(30), SNOW(31), LEAK(32), DUOTONE(33), DENOISE(34), FACE(35), FISHEYE(36), SWIRL(37),
        HALFTONE(38), ZOOM_BLUR(39), DEFOCUS(40), LETTERBOX(41), TILES(42), SCANLINES(43), NIGHT(44), ECHO(45),
        RAINBOW(46)
    }

    /** Effects beyond the retouch and glow family, by the name the editor shows. */
    private val looks = mapOf(
        "negatif" to Mode.INVERT, "piksel" to Mode.PIXEL, "glitch" to Mode.GLITCH, "vinyet" to Mode.VIGNETTE,
        "bintik" to Mode.GRAIN, "cermin ganda" to Mode.MIRROR, "kaleidoskop" to Mode.KALEIDOSCOPE,
        "kilat" to Mode.FLASH, "zoom denyut" to Mode.ZOOM, "getar" to Mode.SHAKE, "aberasi" to Mode.ABERRATION,
        "sepia" to Mode.SEPIA, "posterisasi" to Mode.POSTER, "termal" to Mode.THERMAL, "sketsa" to Mode.SKETCH,
        "gelombang" to Mode.WAVE, "hujan" to Mode.RAIN, "salju" to Mode.SNOW, "bocor cahaya" to Mode.LEAK,
        "dua warna" to Mode.DUOTONE, "kurangi noise" to Mode.DENOISE, "mata ikan" to Mode.FISHEYE,
        "pusaran" to Mode.SWIRL, "halftone" to Mode.HALFTONE, "buram zoom" to Mode.ZOOM_BLUR, "buram" to Mode.DEFOCUS,
        "layar lebar" to Mode.LETTERBOX, "ubin" to Mode.TILES, "garis tv" to Mode.SCANLINES,
        "malam hijau" to Mode.NIGHT, "gema" to Mode.ECHO, "pelangi" to Mode.RAINBOW,
    )

    /**
     * Compile only named effects whose pixels this shader actually changes. [clock] gives the
     * timeline second when frame timestamps do not (the preview player).
     */
    fun named(name: String, clock: (() -> Double)? = null): Effect? {
        val full = name.trim()
        val key = EffectStrength.name(full)
        FaceShape.parse(full)?.let { return ShaderEffect(Mode.FACE, 1f, clock = clock, face = it) }
        val mode = when {
            key.equals("SkinSmooth", true) || key.equals("Skin Smooth", true) -> Mode.SKIN
            key.equals("Halo Blur", true) -> Mode.HALO
            key.equals("Bloom Pulse", true) -> Mode.BLOOM
            key.equals("Neon Glow", true) -> Mode.NEON
            key.equals("Retro DV", true) -> Mode.RETRO
            // Black and white is a plain colour filter unless it has to switch on and off.
            key.equals("Hitam Putih", true) && EffectStrength.window(full) != null -> Mode.MONO
            else -> looks[key.lowercase()] ?: return null
        }
        val strength = if (mode == Mode.SKIN && !full.contains(':')) 0.65f else EffectStrength.of(full)
        return ShaderEffect(
            mode, strength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.65f, EffectStrength.window(full), clock,
            speed = EffectStrength.speed(full), size = EffectStrength.size(full),
            hue = EffectStrength.value(full, EffectStrength.Param.HUE),
            bright = EffectStrength.value(full, EffectStrength.Param.BRIGHT) / 100f,
            tone = EffectStrength.value(full, EffectStrength.Param.TONE) / 100f,
        )
    }

    /** Only the masks and key colors defined by EditOps are accepted. */
    fun supportsMatte(clip: ClipView): Boolean =
        (clip.mask in listOf("", "Lingkaran", "Kiri") || MaskShape.parse(clip.mask) != null) &&
            (clip.chroma in listOf("", "Hijau", "Biru") || ChromaKey.parse(clip.chroma) != null) &&
            clip.opacity.isFinite() && clip.opacity in 0.0..1.0

    /** Matte a single opaque video over black; this is not a multi-layer blend. */
    fun matte(clip: ClipView): List<Effect> = buildList {
        when (clip.mask) {
            "Lingkaran" -> add(ShaderEffect(Mode.CIRCLE, 1f))
            "Kiri" -> add(ShaderEffect(Mode.LEFT, 1f))
            else -> MaskShape.parse(clip.mask)?.let { add(ShaderEffect(Mode.SHAPE, 1f, shape = it)) }
        }
        when (clip.chroma) {
            "Hijau" -> add(ShaderEffect(Mode.GREEN, 1f))
            "Biru" -> add(ShaderEffect(Mode.BLUE, 1f))
            // A picked colour: the strength is the key's radius.
            else -> ChromaKey.parse(clip.chroma)?.let { add(ShaderEffect(Mode.KEY, it.radius.toFloat(), key = it.rgb)) }
        }
        if (clip.opacity < 0.999) add(ShaderEffect(Mode.OPACITY, clip.opacity.toFloat().coerceIn(0f, 1f)))
    }

    private data class ShaderEffect(
        val mode: Mode,
        val strength: Float,
        val window: ClosedFloatingPointRange<Double>? = null,
        val clock: (() -> Double)? = null,
        val key: Int = 0,
        val shape: MaskShape? = null,
        val speed: Float = 1f,
        val size: Float = 1f,
        val hue: Int = 0,
        val bright: Float = 0f,
        val tone: Float = 0f,
        val face: FaceShape? = null,
    ) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = try {
            Program(this, useHdr)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
            (mode == Mode.SKIN && strength == 0f && bright == 0f && tone == 0f) || (mode == Mode.OPACITY && strength == 1f) ||
                (mode == Mode.FACE && face?.changes != true)
    }

    private class Program(private val effect: ShaderEffect, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
        private val mode = effect.mode
        private val strength = effect.strength
        private val window = effect.window
        private val clock = effect.clock
        private val key = effect.key
        private val shape = effect.shape
        // Media3 1.5.1 uses ES2 for some SDR contexts and ES3 for HDR. Both
        // versions run the same algorithm; do not require a context upgrade.
        private val es3 = GLES20.glGetString(GLES20.GL_VERSION)?.contains("OpenGL ES 3") == true
        private val program = GlProgram(vertex(es3), fragment(es3))
        private val vertices = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        private var width = 1
        private var height = 1
        private var released = false

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            require(inputWidth > 0 && inputHeight > 0)
            width = inputWidth
            height = inputHeight
            return Size(width, height)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setBufferAttribute("aPosition", vertices, 2)
                program.setSamplerTexIdUniform("uTexture", inputTexId, 0)
                program.setIntUniform("uMode", mode.code)
                val seconds = clock?.invoke() ?: (presentationTimeUs / 1_000_000.0)
                val on = window == null || (seconds >= window.start && seconds < window.endInclusive)
                program.setFloatUniform("uStrength", if (on) strength else 0f)
                program.setFloatUniform("uTime", ((seconds * effect.speed) % 60.0).toFloat())
                program.setFloatUniform("uScale", effect.size)
                program.setFloatUniform("uHue", Math.toRadians(effect.hue.toDouble()).toFloat())
                program.setFloatsUniform("uSkin", if (on) floatArrayOf(effect.bright, effect.tone) else floatArrayOf(0f, 0f))
                program.setFloatsUniform("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
                val warp = effect.face?.let(FaceShape::Warp)
                program.setFloatsUniform(
                    "uFace",
                    floatArrayOf(
                        warp?.centreX?.toFloat() ?: 0f, warp?.centreY?.toFloat() ?: 0f,
                        warp?.spread?.toFloat() ?: 0.1f, warp?.turn?.toFloat() ?: 0f,
                    ),
                )
                program.setFloatsUniform(
                    "uShaping",
                    floatArrayOf(
                        warp?.slim?.toFloat() ?: 0f, warp?.eyes?.toFloat() ?: 0f,
                        warp?.blush?.toFloat() ?: 0f, warp?.lips?.toFloat() ?: 0f,
                    ),
                )
                program.setFloatsUniform(
                    "uKey",
                    floatArrayOf((key shr 16 and 255) / 255f, (key shr 8 and 255) / 255f, (key and 255) / 255f),
                )
                program.setIntUniform("uShape", shape?.code ?: 0)
                program.setFloatsUniform(
                    "uMask",
                    floatArrayOf(shape?.x ?: 0f, shape?.y ?: 0f, shape?.size ?: 0f, Math.toRadians((shape?.turn ?: 0f).toDouble()).toFloat()),
                )
                program.setFloatsUniform("uSoft", floatArrayOf(shape?.feather ?: 0f, if (shape?.invert == true) 1f else 0f))
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            if (released) return
            released = true
            try { super.release() } finally {
                try { program.delete() } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e) }
            }
        }
    }

    private fun vertex(es3: Boolean): String = if (es3) """#version 300 es
        in vec2 aPosition;
        out vec2 vUv;
        void main() { gl_Position=vec4(aPosition,0.0,1.0); vUv=aPosition*0.5+0.5; }
    """.trimIndent() else """
        attribute vec2 aPosition;
        varying vec2 vUv;
        void main() { gl_Position=vec4(aPosition,0.0,1.0); vUv=aPosition*0.5+0.5; }
    """.trimIndent()

    internal fun fragment(es3: Boolean): String {
        val source = """
            precision highp float;
            precision mediump int;
            varying vec2 vUv;
            uniform sampler2D uTexture;
            uniform int uMode;
            uniform float uStrength;
            uniform float uTime;
            uniform vec2 uSize;
            uniform vec3 uKey;
            uniform int uShape;
            uniform vec4 uMask;
            uniform vec2 uSoft;
            uniform float uScale;
            uniform float uHue;
            uniform vec2 uSkin;
            uniform vec4 uFace;
            uniform vec4 uShaping;
            vec4 sampleAt(vec2 uv) { return texture2D(uTexture,clamp(uv,vec2(0.0),vec2(1.0))); }
            vec3 srgb(vec3 v) {
                v=max(v,vec3(0.0));
                return mix(v*12.92,1.055*pow(v,vec3(1.0/2.4))-0.055,step(vec3(0.0031308),v));
            }
            vec3 lin(vec3 v) {
                v=clamp(v,vec3(0.0),vec3(1.0));
                return mix(v/12.92,pow((v+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),v));
            }
            float rnd(float a, float b) { return fract(sin(a*12.9898+b*78.233)*43758.5453); }
            // Picture coordinates with the origin at the top left, like the software renderer.
            vec3 pick(vec2 p) { return sampleAt(vec2(p.x,1.0-p.y)).rgb; }
            float luma(vec3 c) { return dot(c,vec3(0.299,0.587,0.114)); }
            // A colour turned around the grey axis, as EffectStrength.turn does.
            vec3 turn(vec3 c) {
                vec3 k=vec3(0.57735);
                return clamp(c*cos(uHue)+cross(k,c)*sin(uHue)+k*dot(k,c)*(1.0-cos(uHue)),0.0,1.0);
            }
            // The face retouch: the same sums as FaceShape.Warp.
            float faceFall(vec2 p, vec2 r) { vec2 q=p/r; float k=max(1.0-dot(q,q),0.0); return k*k; }
            float faceDisc(vec2 p, vec2 r) { vec2 q=p/r; return 1.0-smoothstep(0.5,1.0,dot(q,q)); }
            vec2 enlarge(vec2 f, float side, float d) {
                vec2 eye=vec2(side*0.5*d,0.0);
                vec2 p=f-eye;
                return eye+p*(1.0-0.4*uShaping.y*faceFall(p,vec2(0.48*d)));
            }
            vec3 shapeFace(vec2 p) {
                float aspect=uSize.x/uSize.y;
                float d=uFace.z;
                float co=cos(uFace.w);
                float si=sin(uFace.w);
                vec2 q=vec2(p.x-uFace.x,(p.y-uFace.y)/aspect);
                vec2 f=vec2(co*q.x+si*q.y,co*q.y-si*q.x);
                f.x+=f.x*0.22*uShaping.x*faceFall(f-vec2(0.0,0.9*d),vec2(1.6*d));
                f=enlarge(enlarge(f,-1.0,d),1.0,d);
                vec2 t=vec2(co*f.x-si*f.y,si*f.x+co*f.y);
                vec3 rgb=pick(uFace.xy+vec2(t.x,t.y*aspect));
                float cheeks=faceDisc(f-vec2(-0.75*d,0.75*d),vec2(0.45*d))+faceDisc(f-vec2(0.75*d,0.75*d),vec2(0.45*d));
                rgb=mix(rgb,rgb*vec3(1.12,0.82,0.86),uShaping.z*min(cheeks,1.0));
                return mix(rgb,rgb*vec3(1.15,0.75,0.8),uShaping.w*faceDisc(f-vec2(0.0,1.05*d),vec2(0.45*d,0.2*d)));
            }
            // Every look returns by itself. As one chain of "else if", some compilers run out of
            // memory on it, and then no effect, mask or hidden track shows at all.
            vec3 look(vec3 rgb, vec2 p) {
                float s=uStrength;
                vec3 c=srgb(rgb);
                if(uMode==11) return lin(mix(c,vec3(dot(c,vec3(0.299,0.587,0.114))),s));
                if(uMode==35) return s>0.0 ? shapeFace(p) : rgb;
                if(uMode==12) return lin(mix(c,1.0-c,s));
                if(uMode==13) {
                    float block=max(1.0,floor(min(uSize.x,uSize.y)*s/24.0));
                    return pick((floor(p*uSize/block)+0.5)*block/uSize);
                }
                if(uMode==14) {
                    float band=floor(p.y*24.0);
                    float tick=floor(uTime*12.0);
                    float move=step(0.7,rnd(band,tick))*(rnd(tick,band)-0.5)*0.15*s;
                    return vec3(pick(p+vec2(move+0.012*s,0.0)).r,pick(p+vec2(move,0.0)).g,pick(p+vec2(move-0.012*s,0.0)).b);
                }
                if(uMode==15) return lin(c*(1.0-s*smoothstep(0.35,1.0,length(p-0.5)*1.414/uScale)));
                if(uMode==16) {
                    vec2 grain=floor(p*uSize/max(1.0,floor(max(1.0,floor(min(uSize.x,uSize.y)/540.0))*uScale)));
                    return lin(c+(rnd(grain.x+floor(uTime*24.0),grain.y)-0.5)*0.35*s);
                }
                if(uMode==17) return mix(rgb,pick(vec2(min(p.x,1.0-p.x),p.y)),s);
                if(uMode==18) return mix(rgb,pick(vec2(min(p.x,1.0-p.x),min(p.y,1.0-p.y))),s);
                if(uMode==19) return lin(mix(c,vec3(1.0),max(0.0,1.0-fract(uTime*2.0)*5.0)*s));
                if(uMode==20) {
                    float beat=1.0-fract(uTime*1.6);
                    return pick((p-0.5)/(1.0+0.15*s*beat*beat*beat)+0.5);
                }
                if(uMode==21) {
                    vec2 jolt=vec2(sin(uTime*47.0),sin(uTime*61.0+1.7))*0.025*s;
                    return pick((p-0.5)/(1.0+0.06*s)+0.5+jolt);
                }
                if(uMode==22) {
                    vec2 away=(p-0.5)*0.03*s;
                    return vec3(pick(p+away).r,rgb.g,pick(p-away).b);
                }
                if(uMode==23) {
                    vec3 brown=vec3(dot(c,vec3(0.393,0.769,0.189)),dot(c,vec3(0.349,0.686,0.168)),dot(c,vec3(0.272,0.534,0.131)));
                    return lin(mix(c,brown,s));
                }
                if(uMode==26) {
                    float levels=floor(mix(24.0,3.0,s)+0.5);
                    return lin(floor(c*levels+0.5)/levels);
                }
                if(uMode==27) {
                    float l=luma(c);
                    vec3 heat=l<0.33 ? mix(vec3(0.05,0.0,0.3),vec3(0.6,0.0,0.6),l/0.33)
                    : l<0.66 ? mix(vec3(0.6,0.0,0.6),vec3(1.0,0.35,0.0),(l-0.33)/0.33)
                    : mix(vec3(1.0,0.35,0.0),vec3(1.0,1.0,0.6),(l-0.66)/0.34);
                    return lin(mix(c,heat,s));
                }
                if(uMode==28) {
                    vec2 px=vec2(max(1.0,floor(max(1.0,floor(min(uSize.x,uSize.y)/540.0))*uScale)))/uSize;
                    float gx=luma(srgb(pick(p+vec2(px.x,0.0))))-luma(srgb(pick(p-vec2(px.x,0.0))));
                    float gy=luma(srgb(pick(p+vec2(0.0,px.y))))-luma(srgb(pick(p-vec2(0.0,px.y))));
                    float paper=1.0-clamp(sqrt(gx*gx+gy*gy)*3.0,0.0,1.0);
                    return lin(mix(c,vec3(paper),s));
                }
                if(uMode==29) return pick(p+vec2(sin(p.y*22.0/uScale+uTime*4.0)*0.02*s,0.0));
                if(uMode==30) {
                    float col=floor(p.x*60.0/uScale);
                    float fall=fract(p.y*1.5/uScale-uTime*(1.5+rnd(col,1.0))+rnd(col,2.0));
                    float drop=step(0.85,fall)*step(fract(p.x*60.0/uScale),0.25);
                    return lin(mix(c*(1.0-0.15*s),vec3(0.8,0.85,1.0),0.6*s*drop));
                }
                if(uMode==31) {
                    float n=14.0/uScale;
                    vec2 q=vec2(p.x*n+sin(uTime+p.y*6.0)*0.3,p.y*n*uSize.y/uSize.x-uTime*1.5);
                    vec2 cell=floor(q);
                    vec2 offset=vec2(rnd(cell.x,cell.y)-0.5,rnd(cell.y,cell.x)-0.5)*0.6;
                    float d=length(fract(q)-0.5-offset);
                    float flake=(1.0-smoothstep(0.08,0.16,d))*step(0.4,rnd(cell.x+7.0,cell.y+3.0));
                    return lin(mix(mix(c,vec3(0.85,0.9,1.0),0.08*s),vec3(1.0),flake*s));
                }
                if(uMode==32) {
                    vec2 at=vec2(0.2+0.6*(0.5+0.5*sin(uTime*0.7)),0.1);
                    float d=length((p-at)*vec2(1.0,uSize.y/uSize.x));
                    float glow=max(0.0,1.0-d/(0.9*uScale));
                    return lin(1.0-(1.0-c)*(1.0-turn(vec3(1.0,0.55,0.2))*glow*glow*s));
                }
                if(uMode==33) return lin(mix(c,mix(turn(vec3(0.16,0.05,0.36)),turn(vec3(0.55,1.0,0.9)),luma(c)),s));
                if(uMode==34) {
                    // Averages only neighbours of a like colour, so that edges stay sharp.
                    vec2 reach=vec2(max(1.0,min(uSize.x,uSize.y)/720.0)*uScale)/uSize;
                    vec3 sum=vec3(0.0);
                    float total=0.0;
                    for(int y=-2;y<=2;y++) for(int x=-2;x<=2;x++) {
                        vec3 other=srgb(pick(p+vec2(float(x),float(y))*reach));
                        vec3 diff=other-c;
                        float w=exp(-float(x*x+y*y)*0.2-dot(diff,diff)*40.0);
                        sum+=other*w;
                        total+=w;
                    }
                    return lin(mix(c,sum/total,s));
                }
                if(uMode==36) {
                    // A very wide lens: the middle magnified, the corners left where they were.
                    vec2 shape=vec2(uSize.x/uSize.y,1.0);
                    vec2 q=(p-0.5)*shape;
                    float r=length(q)/length(shape*0.5);
                    return pick(0.5+q*(1.0-0.6*s+0.6*s*r*r)/shape);
                }
                if(uMode==37) {
                    vec2 q=(p-0.5)*uSize;
                    float a=4.0*s*(1.0-smoothstep(0.0,0.7*uScale,length(q)/uSize.y));
                    return pick(vec2(q.x*cos(a)-q.y*sin(a),q.x*sin(a)+q.y*cos(a))/uSize+0.5);
                }
                if(uMode==38) {
                    // Black dots on white, each as large as its cell is dark.
                    float cell=max(4.0,floor(min(uSize.x,uSize.y)/120.0*uScale));
                    vec2 at=p*uSize;
                    vec2 middle=(floor(at/cell)+0.5)*cell;
                    float level=clamp(luma(srgb(pick(middle/uSize))),0.0,1.0);
                    float radius=sqrt(1.0-level)*cell*0.7071;
                    float ink=1.0-smoothstep(radius-0.75,radius+0.75,distance(at,middle));
                    return lin(mix(c,vec3(1.0-ink),s));
                }
                if(uMode==39) {
                    float reach=-log(1.0-0.4*s);
                    vec3 sum=vec3(0.0);
                    for(int i=0;i<24;i++) sum+=pick(0.5+(p-0.5)*exp(-reach*float(i)/24.0));
                    return sum/24.0;
                }
                if(uMode==40) {
                    // A disc of taps on a golden-angle spiral, heavier towards the middle.
                    float radius=min(uSize.x,uSize.y)*0.03*s*uScale;
                    vec3 sum=vec3(0.0);
                    float total=0.0;
                    for(int i=0;i<48;i++) {
                        float k=(float(i)+0.5)/48.0;
                        float a=float(i)*2.3999632;
                        float w=exp(-2.0*k);
                        sum+=pick(p+sqrt(k)*radius*vec2(cos(a),sin(a))/uSize)*w;
                        total+=w;
                    }
                    return sum/total;
                }
                if(uMode==41) return abs(p.y-0.5)>0.5-0.14*s ? vec3(0.0) : rgb;
                if(uMode==42) {
                    float n=max(2.0,floor(2.0*uScale+0.5));
                    return mix(rgb,pick(fract(p*n)),s);
                }
                if(uMode==43) return lin(c*(1.0-0.45*s*step(0.5,fract(p.y*120.0/uScale))));
                if(uMode==44) {
                    vec2 grain=floor(p*uSize/2.0);
                    float g=clamp(luma(c)*1.4+(rnd(grain.x+floor(uTime*24.0),grain.y)-0.5)*0.12,0.0,1.0);
                    return lin(mix(c,vec3(g*0.2,g,g*0.25),s));
                }
                if(uMode==45) {
                    if(s<=0.0) return rgb;
                    vec3 closer=pick((p-0.5)/(1.0+0.08*s*uScale)+0.5);
                    vec3 farther=pick((p-0.5)/(1.0+0.16*s*uScale)+0.5);
                    return rgb*0.5+closer*0.3+farther*0.2;
                }
                if(uMode==46) {
                    float a=uTime*2.0+p.x*6.2831853;
                    vec3 k=vec3(0.57735);
                    vec3 hued=clamp(c*cos(a)+cross(k,c)*sin(a)+k*dot(k,c)*(1.0-cos(a)),0.0,1.0);
                    return lin(mix(c,hued,s));
                }
                return rgb;
            }
            void main() {
                vec4 center=sampleAt(vUv);
                vec3 rgb=center.rgb;
                if (uMode==6 || uMode==7) {
                    vec2 d=(vUv-0.5)*uSize;
                    float edge=uMode==6 ? min(uSize.x,uSize.y)*0.25-length(d) : -d.x;
                    float kept=smoothstep(-0.75,0.75,edge);
                    rgb*=kept;
                    center.a*=kept;
                } else if (uMode==8 || uMode==9) {
                    vec3 c=srgb(rgb);
                    float delta=uMode==8 ? c.g-max(c.r,c.b) : c.b-max(c.r,c.g);
                    float kept=1.0-smoothstep(0.10,0.15,delta);
                    rgb*=kept;
                    center.a*=kept;
                } else if (uMode==10) {
                    rgb*=uStrength;
                } else if (uMode==5) {
                    float row=floor(vUv.y*uSize.y);
                    rgb*=mix(1.0-0.12*uStrength,1.0,step(1.0,mod(row,3.0)));
                } else if (uMode==24) {
                    // uStrength is the key's radius in 0..255 chroma units.
                    vec3 away=(srgb(rgb)-uKey)*255.0;
                    vec2 d=vec2(dot(away,vec3(-0.169,-0.331,0.5)),dot(away,vec3(0.5,-0.419,-0.081)));
                    float kept=smoothstep(uStrength-4.0,uStrength+4.0,length(d));
                    rgb*=kept;
                    center.a*=kept;
                } else if (uMode==25) {
                    // The same sums as MaskShape.coverage, from the top left corner.
                    vec2 d=vec2(vUv.x,1.0-vUv.y)*uSize-uMask.xy*uSize;
                    float co=cos(uMask.w);
                    float si=sin(uMask.w);
                    vec2 q=vec2(d.x*co+d.y*si,-d.x*si+d.y*co);
                    float side=min(uSize.x,uSize.y);
                    float r=uMask.z*side*0.5;
                    float inside=0.0;
                    if(uShape==1) inside=-q.y;
                    if(uShape==2) inside=r-abs(q.y);
                    if(uShape==3) inside=r-length(q);
                    if(uShape==4) inside=r-max(abs(q.x),abs(q.y));
                    if(uShape==5) {
                        vec2 h=vec2(q.x,-q.y)/(r*0.87)+vec2(0.0,0.1);
                        float b=dot(h,h)-1.0;
                        float f=b*b*b-h.x*h.x*h.y*h.y*h.y;
                        vec2 g=vec2(6.0*h.x*b*b-2.0*h.x*h.y*h.y*h.y,6.0*h.y*b*b-3.0*h.x*h.x*h.y*h.y);
                        inside=-f/max(length(g),0.0001)*r*0.87;
                    }
                    if(uShape==6) {
                        float sector=1.2566370614;
                        float a=abs(mod(atan(q.x,-q.y)+0.5*sector,sector)-0.5*sector);
                        vec2 at=length(q)*vec2(cos(a),sin(a));
                        vec2 e=vec2(0.809017*0.45-1.0,0.587785*0.45)*r;
                        inside=(e.x*at.y-e.y*(at.x-r))/max(length(e),0.0001);
                    }
                    float kept=clamp(inside/max(1.5,uSoft.x*side)+0.5,0.0,1.0);
                    if(uSoft.y>0.5) kept=1.0-kept;
                    rgb*=kept;
                    center.a*=kept;
                } else if (uMode>=11) {
                    rgb=look(rgb,vec2(vUv.x,1.0-vUv.y));
                } else {
                    // A fixed 5x5 footprint gives bounded shader work per pixel.
                    vec2 stepUv=vec2(max(1.0,min(uSize.x,uSize.y)/360.0)*uScale)/uSize;
                    vec3 sum=vec3(0.0);
                    float weightSum=0.0;
                    for(int y=-2;y<=2;y++) for(int x=-2;x<=2;x++) {
                        vec2 offset=vec2(float(x),float(y));
                        vec3 c=sampleAt(vUv+offset*stepUv).rgb;
                        vec3 diff=c-center.rgb;
                        float w=exp(-dot(offset,offset)*0.22);
                        if(uMode==1) w*=exp(-dot(diff,diff)*64.0);
                        sum+=c*w;
                        weightSum+=w;
                    }
                    vec3 blur=sum/max(weightSum,0.00001);
                    float light=dot(center.rgb,vec3(0.2126,0.7152,0.0722));
                    if(uMode==1) {
                        vec3 c=srgb(center.rgb);
                        float skin=smoothstep(0.015,0.065,c.r-c.g)*smoothstep(0.025,0.10,c.r-c.b)*step(c.b,c.g);
                        rgb=mix(rgb,blur,skin*uStrength*0.65);
                        if(uSkin.x>0.0 || uSkin.y!=0.0) {
                            vec3 lit=srgb(rgb);
                            lit+=skin*uSkin.x*0.18*(1.0-lit);
                            lit+=skin*uSkin.y*0.06*vec3(1.0,0.0,-1.0);
                            rgb=lin(lit);
                        }
                    } else if(uMode==2) rgb=mix(rgb,blur,0.5*uStrength);
                    else if(uMode==3) rgb+=blur*(0.25+0.075*(1.0+sin(uTime*3.0)))*smoothstep(0.2,0.75,light)*uStrength;
                    else if(uMode==4) {
                        vec3 tint=turn(vec3(0.85,0.35,1.0));
                        rgb+=(abs(rgb-blur)*tint*0.65+blur*tint*light*0.12)*uStrength;
                    }
                }
                gl_FragColor=vec4(max(rgb,vec3(0.0)),center.a);
            }
        """.trimIndent()
        return if (es3) "#version 300 es\n" + source.replace("varying vec2 vUv;", "in vec2 vUv;\nout vec4 outColor;")
            .replace("texture2D(", "texture(").replace("gl_FragColor", "outColor") else source
    }
}
