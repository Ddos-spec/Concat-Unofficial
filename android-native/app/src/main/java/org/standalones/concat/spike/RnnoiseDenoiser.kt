package org.standalones.concat.spike

/** Offline speech noise suppression. The pretrained Xiph model is embedded in the native library. */
internal object RnnoiseDenoiser {
    const val sampleRate = 48_000
    const val frameSamples = 480
    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("concat_rnnoise")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    /**
     * Mono PCM16 at 48 kHz. The returned clip has the same sample count as the input.
     * Skip the first pipeline frame and flush the tail so edits do not shift by 10 ms.
     * [checkCancelled] may throw between 10 ms frames, before collecting additional output.
     */
    fun process(samples: ShortArray, checkCancelled: () -> Unit = {}): ShortArray {
        if (samples.isEmpty()) return samples.copyOf()
        check(isAvailable) { "Pengurang noise lokal tidak tersedia untuk perangkat ini." }
        val handle = createNative()
        check(handle != 0L) { "Pengurang noise lokal gagal dimulai." }
        return try {
            processWithFrames(samples, checkCancelled) { processNative(handle, it) }
        } finally {
            destroyNative(handle)
        }
    }

    internal fun processWithFrames(
        samples: ShortArray,
        checkCancelled: () -> Unit,
        processFrame: (ShortArray) -> Unit,
    ): ShortArray {
        if (samples.isEmpty()) return samples.copyOf()
        val frame = ShortArray(frameSamples)
        val output = ShortArray(samples.size)
        var inputOffset = 0
        var outputOffset = -frameSamples
        while (outputOffset < output.size) {
            checkCancelled()
            frame.fill(0)
            val inputCount = minOf(frameSamples, samples.size - inputOffset)
            samples.copyInto(frame, 0, inputOffset, inputOffset + inputCount)
            inputOffset += inputCount
            processFrame(frame)
            if (outputOffset >= 0) {
                val outputCount = minOf(frameSamples, output.size - outputOffset)
                frame.copyInto(output, outputOffset, 0, outputCount)
            }
            outputOffset += frameSamples
        }
        return output
    }

    private external fun createNative(): Long
    private external fun destroyNative(handle: Long)
    private external fun processNative(handle: Long, pcm: ShortArray)
}
