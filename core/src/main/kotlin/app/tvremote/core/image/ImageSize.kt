package app.tvremote.core.image

/** Reads a JPEG's or PNG's width and height from its header, without decoding it. */
object ImageSize {
    fun of(b: ByteArray): Pair<Int, Int>? {
        fun u8(i: Int) = b[i].toInt() and 0xff
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)
        // PNG: signature, then the IHDR chunk with width and height.
        if (b.size >= 24 && u8(0) == 0x89 && u8(1) == 'P'.code && u8(2) == 'N'.code && u8(3) == 'G'.code) return u32(16) to u32(20)
        // JPEG: walk the markers to the first start-of-frame.
        if (b.size < 4 || u8(0) != 0xff || u8(1) != 0xd8) return null
        var i = 2
        while (i + 9 < b.size) {
            if (u8(i) != 0xff) { i++; continue }
            val m = u8(i + 1)
            if (m == 0xff) { i++; continue }
            if (m == 0xd8 || m == 0x01 || m in 0xd0..0xd7) { i += 2; continue }
            val len = u16(i + 2)
            if (m in 0xc0..0xcf && m != 0xc4 && m != 0xc8 && m != 0xcc) return u16(i + 7) to u16(i + 5)
            i += 2 + len
        }
        return null
    }
}
