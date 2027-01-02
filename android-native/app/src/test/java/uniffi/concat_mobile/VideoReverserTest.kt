package uniffi.concat_mobile

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoReverserTest {
    @Test
    fun theLastStretchIsDecodedFirstAndEveryFrameComesNewestFirst() {
        val plan = VideoReverser.plan(listOf(0L, 66L, 33L, 133L, 100L), chunk = 2)
        assertEquals(listOf(listOf(133L, 100L), listOf(66L, 33L), listOf(0L)), plan)
    }

    @Test
    fun aBiggerPictureHoldsFewerFramesAtOnce() {
        assertEquals(30, VideoReverser.chunkSize(640, 360))
        assertEquals(15, VideoReverser.chunkSize(1920, 1080))
        assertEquals(4, VideoReverser.chunkSize(3840, 2160))
    }

    @Test
    fun aPaddedInterleavedPlaneIsPackedAndUnpacked() {
        // Two rows of two samples, every other byte, in rows of six.
        val plane = ByteBuffer.wrap(byteArrayOf(1, 9, 2, 9, 9, 9, 3, 9, 4, 9, 9, 9))
        val packed = ByteArray(4)
        VideoReverser.pack(plane, 0, 6, 2, 2, 2, packed, 0)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), packed)
        val back = ByteBuffer.allocate(12)
        VideoReverser.unpack(packed, 0, back, 0, 6, 2, 2, 2)
        assertArrayEquals(byteArrayOf(1, 0, 2, 0, 0, 0, 3, 0, 4, 0, 0, 0), back.array())
    }

    @Test
    fun aTightPlaneIsCopiedRowByRowFromItsCrop() {
        val plane = ByteBuffer.wrap(byteArrayOf(0, 0, 0, 0, 0, 5, 6, 0, 0, 7, 8, 0))
        val packed = ByteArray(5)
        VideoReverser.pack(plane, 5, 4, 1, 2, 2, packed, 1)
        assertArrayEquals(byteArrayOf(0, 5, 6, 7, 8), packed)
    }
}
