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

/** Effect tags carry their intensity as "Name:NN" (percent); a bare name is 100%. */
internal object EffectStrength {
    fun name(tag: String): String = tag.substringBefore(':').trim()
    fun of(tag: String): Float {
        val percent = tag.substringAfter(':', "100").trim().toFloatOrNull() ?: return 1f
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
        SKIN(1), HALO(2), BLOOM(3), NEON(4), RETRO(5), CIRCLE(6), LEFT(7), GREEN(8), BLUE(9), OPACITY(10)
    }

    /** Compile only named effects whose pixels this shader actually changes. */
    fun named(name: String): Effect? {
        val full = name.trim()
        val key = EffectStrength.name(full)
        val mode = when {
            key.equals("SkinSmooth", true) || key.equals("Skin Smooth", true) -> Mode.SKIN
            key.equals("Halo Blur", true) -> Mode.HALO
            key.equals("Bloom Pulse", true) -> Mode.BLOOM
            key.equals("Neon Glow", true) -> Mode.NEON
            key.equals("Retro DV", true) -> Mode.RETRO
            else -> return null
        }
        val strength = if (mode == Mode.SKIN && !full.contains(':')) 0.65f else EffectStrength.of(full)
        return ShaderEffect(mode, strength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.65f)
    }

    /** Only the masks and key colors defined by EditOps are accepted. */
    fun supportsMatte(clip: ClipView): Boolean =
        clip.mask in listOf("", "Lingkaran", "Kiri") && clip.chroma in listOf("", "Hijau", "Biru") &&
            clip.opacity.isFinite() && clip.opacity in 0.0..1.0

    /** Matte a single opaque video over black; this is not a multi-layer blend. */
    fun matte(clip: ClipView): List<Effect> = buildList {
        when (clip.mask) {
            "Lingkaran" -> add(ShaderEffect(Mode.CIRCLE, 1f))
            "Kiri" -> add(ShaderEffect(Mode.LEFT, 1f))
        }
        when (clip.chroma) {
            "Hijau" -> add(ShaderEffect(Mode.GREEN, 1f))
            "Biru" -> add(ShaderEffect(Mode.BLUE, 1f))
        }
        if (clip.opacity < 0.999) add(ShaderEffect(Mode.OPACITY, clip.opacity.toFloat().coerceIn(0f, 1f)))
    }

    private data class ShaderEffect(val mode: Mode, val strength: Float) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = try {
            Program(mode, strength, useHdr)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
            (mode == Mode.SKIN && strength == 0f) || (mode == Mode.OPACITY && strength == 1f)
    }

    private class Program(private val mode: Mode, private val strength: Float, useHdr: Boolean) :
        BaseGlShaderProgram(useHdr, 1) {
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
                program.setFloatUniform("uStrength", strength)
                program.setFloatUniform("uTime", (presentationTimeUs % 60_000_000L).toFloat() / 1_000_000f)
                program.setFloatsUniform("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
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

    private fun fragment(es3: Boolean): String {
        val source = """
            precision highp float;
            precision mediump int;
            varying vec2 vUv;
            uniform sampler2D uTexture;
            uniform int uMode;
            uniform float uStrength;
            uniform float uTime;
            uniform vec2 uSize;
            vec4 sampleAt(vec2 uv) { return texture2D(uTexture,clamp(uv,vec2(0.0),vec2(1.0))); }
            vec3 srgb(vec3 v) {
                v=max(v,vec3(0.0));
                return mix(v*12.92,1.055*pow(v,vec3(1.0/2.4))-0.055,step(vec3(0.0031308),v));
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
                } else {
                    // A fixed 5x5 footprint gives bounded shader work per pixel.
                    vec2 stepUv=vec2(max(1.0,min(uSize.x,uSize.y)/360.0))/uSize;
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
                    } else if(uMode==2) rgb=mix(rgb,blur,0.5*uStrength);
                    else if(uMode==3) rgb+=blur*(0.25+0.075*(1.0+sin(uTime*3.0)))*smoothstep(0.2,0.75,light)*uStrength;
                    else if(uMode==4) rgb+=(abs(rgb-blur)*vec3(0.85,0.35,1.0)*0.65+blur*vec3(0.85,0.35,1.0)*light*0.12)*uStrength;
                }
                gl_FragColor=vec4(max(rgb,vec3(0.0)),center.a);
            }
        """.trimIndent()
        return if (es3) "#version 300 es\n" + source.replace("varying vec2 vUv;", "in vec2 vUv;\nout vec4 outColor;")
            .replace("texture2D(", "texture(").replace("gl_FragColor", "outColor") else source
    }
}
