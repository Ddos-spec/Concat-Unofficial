package uniffi.concat_mobile

import java.io.Closeable
import java.io.OutputStream

/**
 * A looping GIF89a written frame by frame with one fixed palette: a 6x6x6 colour cube, a finer
 * ramp for greys, and ordered dithering to hide the steps.
 */
internal class GifWriter(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    private val delayCentis: Int,
) : Closeable {
    private val indices = ByteArray(width * height)

    init {
        require(width in 1..0xFFFF && height in 1..0xFFFF)
        text("GIF89a")
        short(width)
        short(height)
        out.write(0xF7) // A global table of 256 colours.
        out.write(0)
        out.write(0)
        for (index in 0 until 256) {
            val color = paletteColor(index)
            out.write(color shr 16 and 255)
            out.write(color shr 8 and 255)
            out.write(color and 255)
        }
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        text("NETSCAPE2.0")
        out.write(3)
        out.write(1)
        short(0) // Loop forever.
        out.write(0)
    }

    /** [argb] holds width x height pixels, row by row; alpha is ignored. */
    fun frame(argb: IntArray) {
        require(argb.size == width * height)
        for (i in argb.indices) indices[i] = indexOf(argb[i], i % width, i / width).toByte()
        out.write(0x21)
        out.write(0xF9)
        out.write(4)
        out.write(0x04) // Leave the frame in place.
        short(delayCentis)
        out.write(0)
        out.write(0)
        out.write(0x2C)
        short(0)
        short(0)
        short(width)
        short(height)
        out.write(0)
        compress()
    }

    override fun close() {
        out.write(0x3B)
        out.close()
    }

    private fun text(value: String) = value.forEach { out.write(it.code) }

    private fun short(value: Int) {
        out.write(value and 255)
        out.write(value shr 8 and 255)
    }

    /** Variable-width LZW, split into the sub-blocks GIF asks for. */
    private fun compress() {
        val clear = 256
        val end = 257
        val slots = 9973
        val keys = IntArray(slots)
        val codes = IntArray(slots)
        val block = ByteArray(255)
        var filled = 0
        var bits = 0
        var pending = 0
        var size = 9
        var next = 258

        fun byte(value: Int) {
            block[filled++] = value.toByte()
            if (filled == block.size) {
                out.write(filled)
                out.write(block, 0, filled)
                filled = 0
            }
        }
        fun emit(code: Int) {
            bits = bits or (code shl pending)
            pending += size
            while (pending >= 8) {
                byte(bits and 255)
                bits = bits ushr 8
                pending -= 8
            }
        }
        fun reset() {
            keys.fill(-1)
            size = 9
            next = 258
        }

        out.write(8) // Smallest code size.
        reset()
        emit(clear)
        var prefix = indices[0].toInt() and 255
        for (i in 1 until indices.size) {
            val value = indices[i].toInt() and 255
            val key = (prefix shl 8) or value
            var slot = key % slots
            while (keys[slot] != -1 && keys[slot] != key) slot = (slot + 1) % slots
            if (keys[slot] == key) {
                prefix = codes[slot]
                continue
            }
            emit(prefix)
            if (next < 4096) {
                keys[slot] = key
                codes[slot] = next++
                if (next > (1 shl size) && size < 12) size++
            } else {
                emit(clear)
                reset()
            }
            prefix = value
        }
        emit(prefix)
        // The reader adds one more entry on that code, and may widen before the end code.
        if (next >= (1 shl size) && size < 12) size++
        emit(end)
        if (pending > 0) byte(bits and 255)
        if (filled > 0) {
            out.write(filled)
            out.write(block, 0, filled)
        }
        out.write(0)
    }

    companion object {
        private const val GREYS = 40
        private val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

        /** 216 cube colours, then [GREYS] greys. */
        fun paletteColor(index: Int): Int = if (index < 216) {
            (index / 36 * 51 shl 16) or (index / 6 % 6 * 51 shl 8) or (index % 6 * 51)
        } else {
            val grey = (index - 216) * 255 / (GREYS - 1)
            (grey shl 16) or (grey shl 8) or grey
        }

        fun indexOf(argb: Int, x: Int, y: Int): Int {
            val r = argb shr 16 and 255
            val g = argb shr 8 and 255
            val b = argb and 255
            if (maxOf(r, g, b) - minOf(r, g, b) < 10) {
                val grey = (r * 30 + g * 59 + b * 11) / 100
                return 216 + (grey * (GREYS - 1) + 127) / 255
            }
            val nudge = (bayer[(y and 3) * 4 + (x and 3)] - 7) * 3
            fun level(channel: Int) = ((channel + nudge).coerceIn(0, 255) * 5 + 127) / 255
            return level(r) * 36 + level(g) * 6 + level(b)
        }
    }
}
