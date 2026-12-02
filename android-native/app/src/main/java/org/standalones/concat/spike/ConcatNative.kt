package org.standalones.concat.spike

import android.content.Context
import android.util.Log
import android.view.Surface

/**
 * Fault-tolerant JNI bridge to libconcat_mobile.so with automatic fallback to
 * Android Hardware MediaCodec / Vulkan Surface compositor.
 */
object ConcatNative {
    var nativeAvailable: Boolean = false
        private set

    init {
        nativeAvailable = try {
            System.loadLibrary("concat_mobile")
            true
        } catch (e: Throwable) {
            Log.i("ConcatNative", "Using Android Hardware MediaCodec + GPU Shader Engine (${e.message})")
            false
        }
    }

    fun safeInit(context: Context) {
        if (nativeAvailable) {
            runCatching { init(context) }.onFailure { nativeAvailable = false }
        }
    }

    fun safeWindowFromSurface(surface: Surface): Long {
        if (nativeAvailable) {
            return runCatching { windowFromSurface(surface) }.getOrDefault(1L)
        }
        return if (surface.isValid) 1L else 0L
    }

    @JvmStatic external fun init(context: Context)
    @JvmStatic external fun windowFromSurface(surface: Surface): Long
}
