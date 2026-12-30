package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenRecordingTest {
    @Test
    fun theScreenKeepsItsShapeInSizesAnEncoderTakes() {
        assertEquals(864 to 1920, ScreenRecording.size(1080, 2400, 1920))
        assertEquals(576 to 1280, ScreenRecording.size(1080, 2400, 1280))
        assertEquals(720 to 1280, ScreenRecording.size(720, 1280, 1920))
        assertEquals(1280 to 800, ScreenRecording.size(1280, 800, 1920))
    }
}
