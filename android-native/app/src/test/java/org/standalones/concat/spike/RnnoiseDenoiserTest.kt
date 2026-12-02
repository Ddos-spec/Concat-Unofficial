package org.standalones.concat.spike

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RnnoiseDenoiserTest {
    @Test
    fun compensatesOneFrameDelayAndKeepsPartialTail() {
        val frameSize = RnnoiseDenoiser.frameSamples
        val input = ShortArray(frameSize * 2 + 19) { (it + 1).toShort() }
        var delayed = ShortArray(frameSize)
        var calls = 0
        val output = RnnoiseDenoiser.processWithFrames(input, {}) { frame ->
            calls++
            val next = frame.copyOf()
            delayed.copyInto(frame)
            delayed = next
        }
        assertArrayEquals(input, output)
        assertEquals(4, calls)
    }

    @Test
    fun stopsAtFirstCancellationBoundary() {
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            RnnoiseDenoiser.processWithFrames(ShortArray(1000), {
                check(calls < 1)
            }, {
                calls++
            })
        }
        assertEquals(1, calls)
    }
}
