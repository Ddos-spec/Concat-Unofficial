package uniffi.concat_mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.cos
import kotlin.math.sin

/**
 * Single-pass full-frame fragment shader. Media3 1.5.1 hands effects gamma-encoded SDR RGB by
 * default, which is the space [ColorGrade.pixel] works in.
 */
@UnstableApi
private class FrameShader(
    useHdr: Boolean,
    fragment: String,
    private val uniforms: (GlProgram, Int, Int, Long) -> Unit,
) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(VERTEX, fragment)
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
            uniforms(program, width, height, presentationTimeUs)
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
        try {
            super.release()
        } finally {
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec2 aPosition;
            varying vec2 vUv;
            void main() { gl_Position = vec4(aPosition, 0.0, 1.0); vUv = aPosition * 0.5 + 0.5; }
        """
    }
}

@UnstableApi
private fun shader(build: () -> GlShaderProgram): GlShaderProgram = try {
    build()
} catch (e: GlUtil.GlException) {
    throw VideoFrameProcessingException(e)
}

/** GLSL twin of [ColorGrade.pixel] plus a four-neighbour sharpen. */
@UnstableApi
internal data class GradeEffect(val params: ColorGrade.Params) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = shader {
        FrameShader(useHdr, FRAGMENT) { program, width, height, _ ->
            val m = params.matrix
            program.setFloatsUniform("uRed", floatArrayOf(m[0], m[1], m[2], m[4] / 255f))
            program.setFloatsUniform("uGreen", floatArrayOf(m[5], m[6], m[7], m[9] / 255f))
            program.setFloatsUniform("uBlue", floatArrayOf(m[10], m[11], m[12], m[14] / 255f))
            program.setFloatsUniform("uTone", floatArrayOf(params.exposure, params.highlights, params.shadows, params.fade))
            program.setFloatsUniform("uColor", floatArrayOf(params.temperature, params.tint))
            program.setFloatsUniform("uDetail", floatArrayOf(params.sharpen, params.vignette))
            program.setFloatsUniform("uTexel", floatArrayOf(1f / width, 1f / height))
        }
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = params.isIdentity

    private companion object {
        const val FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uTexture;
            uniform vec4 uRed;
            uniform vec4 uGreen;
            uniform vec4 uBlue;
            uniform vec4 uTone;
            uniform vec2 uColor;
            uniform vec2 uDetail;
            uniform vec2 uTexel;
            void main() {
                vec4 center = texture2D(uTexture, vUv);
                vec3 src = center.rgb;
                if (uDetail.x > 0.0) {
                    vec3 around = (texture2D(uTexture, vUv + vec2(uTexel.x, 0.0)).rgb
                        + texture2D(uTexture, vUv - vec2(uTexel.x, 0.0)).rgb
                        + texture2D(uTexture, vUv + vec2(0.0, uTexel.y)).rgb
                        + texture2D(uTexture, vUv - vec2(0.0, uTexel.y)).rgb) * 0.25;
                    src = clamp(src + (src - around) * 1.5 * uDetail.x, 0.0, 1.0);
                }
                vec3 c = vec3(dot(uRed.rgb, src) + uRed.a, dot(uGreen.rgb, src) + uGreen.a, dot(uBlue.rgb, src) + uBlue.a);
                c *= pow(2.0, uTone.x);
                float lum = clamp(dot(c, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
                c += 0.25 * uTone.y * smoothstep(0.5, 1.0, lum) + 0.25 * uTone.z * (1.0 - smoothstep(0.0, 0.5, lum));
                c.r += 0.10 * uColor.x + 0.05 * uColor.y;
                c.g -= 0.10 * uColor.y;
                c.b += -0.10 * uColor.x + 0.05 * uColor.y;
                c = c * (1.0 - 0.25 * uTone.w) + 0.20 * uTone.w;
                c *= 1.0 - uDetail.y * smoothstep(0.25, 0.75, length(vUv - 0.5));
                gl_FragColor = vec4(clamp(c, 0.0, 1.0), center.a);
            }
        """
    }
}

/**
 * Applies [ClipMotion] to one clip inside the Transformer pipeline: move, scale, rotate, fade and
 * flash. The first frame the program sees is the clip's local time zero, whatever offset the
 * sequence adds to presentation timestamps.
 */
@UnstableApi
internal class MotionEffect(private val clip: ClipView, private val project: EditProject) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = shader {
        var originUs = Long.MIN_VALUE
        FrameShader(useHdr, FRAGMENT) { program, width, height, presentationTimeUs ->
            if (originUs == Long.MIN_VALUE || presentationTimeUs < originUs) originUs = presentationTimeUs
            val time = clip.start + (presentationTimeUs - originUs) / 1_000_000.0
            val pose = ClipMotion.at(clip, time, ClipMotion.activeTransition(project, time))
            val radians = Math.toRadians(pose.angle.toDouble())
            program.setFloatsUniform("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
            program.setFloatsUniform("uOffset", floatArrayOf(pose.tx * width, pose.ty * height))
            program.setFloatsUniform("uTurn", floatArrayOf(cos(radians).toFloat(), sin(radians).toFloat()))
            program.setFloatUniform("uScale", pose.scale.coerceAtLeast(0.001f))
            program.setFloatUniform("uAlpha", pose.alpha.coerceIn(0f, 1f))
            program.setFloatUniform("uWhite", pose.white.coerceIn(0f, 1f))
        }
    }

    private companion object {
        const val FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uTexture;
            uniform vec2 uSize;
            uniform vec2 uOffset;
            uniform vec2 uTurn;
            uniform float uScale;
            uniform float uAlpha;
            uniform float uWhite;
            void main() {
                vec2 pixel = vec2(vUv.x, 1.0 - vUv.y) * uSize;
                vec2 d = pixel - uSize * 0.5 - uOffset;
                vec2 s = vec2(uTurn.x * d.x + uTurn.y * d.y, -uTurn.y * d.x + uTurn.x * d.y) / uScale + uSize * 0.5;
                vec2 uv = vec2(s.x / uSize.x, 1.0 - s.y / uSize.y);
                vec3 rgb = vec3(0.0);
                if (uv.x >= 0.0 && uv.x <= 1.0 && uv.y >= 0.0 && uv.y <= 1.0) {
                    rgb = mix(texture2D(uTexture, uv).rgb, vec3(1.0), uWhite) * uAlpha;
                }
                gl_FragColor = vec4(rgb, 1.0);
            }
        """
    }
}

/** One full-frame texture holding every composited layer at composition time. */
@UnstableApi
internal class LayerBitmapOverlay(private val project: EditProject, private val painter: LayerPainter) : BitmapOverlay() {
    private var bitmap: Bitmap? = null
    private var canvas: Canvas? = null
    private var blank = true

    override fun configure(videoSize: Size) {
        val current = bitmap
        if (current?.width == videoSize.width && current.height == videoSize.height) return
        current?.recycle()
        val raster = Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888)
        bitmap = raster
        canvas = Canvas(raster)
        blank = true
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val raster = checkNotNull(bitmap)
        val time = presentationTimeUs / 1_000_000.0
        val busy = LayerPainter.activeOverlays(project, time).isNotEmpty() ||
            project.texts.any { EditOps.textOpacity(it, time) > 0.0 } ||
            ClipMotion.activeTransition(project, time)?.style?.usesPartner == true
        // Leaving the bitmap untouched keeps its generation id, so Media3 does not re-upload it.
        if (!busy && blank) return raster
        raster.eraseColor(Color.TRANSPARENT)
        blank = !busy
        if (busy) painter.draw(checkNotNull(canvas), raster.width, raster.height, project, time)
        return raster
    }

    override fun release() {
        try {
            super.release()
        } finally {
            canvas = null
            bitmap?.recycle()
            bitmap = null
        }
    }
}
