package uniffi.concat_mobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReverseAudioTest {
    @Test
    fun reversesStereoFramesWithoutSwappingChannels() {
        // Two 16-bit channels per frame; each byte uniquely identifies its channel and frame.
        val source = byteArrayOf(1, 2, 11, 12, 3, 4, 13, 14, 5, 6, 15, 16)
        assertArrayEquals(byteArrayOf(5, 6, 15, 16, 3, 4, 13, 14, 1, 2, 11, 12), ReverseAudio.reverseFrames(source, 2))
    }

    @Test
    fun rejectsPartialFrames() {
        assertThrows(IllegalArgumentException::class.java) { ReverseAudio.reverseFrames(byteArrayOf(1, 2, 3), 2) }
    }
}
