package com.awp.mobile.core

/**
 * Pure-Kotlin BC1 (DXT1), BC2 (DXT3), and BC3 (DXT5) texture decoder returning RGBA8888.
 */
object DxtDecoder {
    private fun u8(data: ByteArray, idx: Int): Int = data[idx].toInt() and 0xFF

    private fun u16(data: ByteArray, idx: Int): Int = u8(data, idx) or (u8(data, idx + 1) shl 8)

    private fun u32(data: ByteArray, idx: Int): Int =
        u8(data, idx) or
            (u8(data, idx + 1) shl 8) or
            (u8(data, idx + 2) shl 16) or
            (u8(data, idx + 3) shl 24)

    private fun decodeColorBlock(
        data: ByteArray,
        offset: Int,
        outR: IntArray,
        outG: IntArray,
        outB: IntArray,
        outA: IntArray,
        isDxt1: Boolean,
    ) {
        val c0 = u16(data, offset)
        val c1 = u16(data, offset + 2)
        val r0 = (((c0 ushr 11) and 0x1F) * 255 + 15) / 31
        val g0 = (((c0 ushr 5) and 0x3F) * 255 + 31) / 63
        val b0 = ((c0 and 0x1F) * 255 + 15) / 31

        val r1 = (((c1 ushr 11) and 0x1F) * 255 + 15) / 31
        val g1 = (((c1 ushr 5) and 0x3F) * 255 + 31) / 63
        val b1 = ((c1 and 0x1F) * 255 + 15) / 31

        val cr = IntArray(4)
        val cg = IntArray(4)
        val cb = IntArray(4)
        val ca = IntArray(4) { 255 }
        cr[0] = r0; cg[0] = g0; cb[0] = b0
        cr[1] = r1; cg[1] = g1; cb[1] = b1

        if (c0 > c1 || !isDxt1) {
            cr[2] = (2 * r0 + r1) / 3; cg[2] = (2 * g0 + g1) / 3; cb[2] = (2 * b0 + b1) / 3
            cr[3] = (r0 + 2 * r1) / 3; cg[3] = (g0 + 2 * g1) / 3; cb[3] = (b0 + 2 * b1) / 3
        } else {
            cr[2] = (r0 + r1) / 2; cg[2] = (g0 + g1) / 2; cb[2] = (b0 + b1) / 2
            cr[3] = 0; cg[3] = 0; cb[3] = 0; ca[3] = 0
        }

        val indices = u32(data, offset + 4)
        for (i in 0 until 16) {
            val code = (indices ushr (i * 2)) and 0x3
            outR[i] = cr[code]
            outG[i] = cg[code]
            outB[i] = cb[code]
            if (isDxt1) outA[i] = ca[code]
        }
    }

    fun decodeBc1(data: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        val bw = (width + 3) / 4
        val bh = (height + 3) / 4
        val cr = IntArray(16)
        val cg = IntArray(16)
        val cb = IntArray(16)
        val ca = IntArray(16)
        var off = 0
        for (by in 0 until bh) {
            for (bx in 0 until bw) {
                decodeColorBlock(data, off, cr, cg, cb, ca, isDxt1 = true)
                off += 8
                writeBlock(out, width, height, bx, by, cr, cg, cb, ca)
            }
        }
        return out
    }

    fun decodeBc2(data: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        val bw = (width + 3) / 4
        val bh = (height + 3) / 4
        val cr = IntArray(16)
        val cg = IntArray(16)
        val cb = IntArray(16)
        val ca = IntArray(16)
        var off = 0
        for (by in 0 until bh) {
            for (bx in 0 until bw) {
                for (i in 0 until 8) {
                    val b = u8(data, off + i)
                    ca[i * 2] = (b and 0x0F) * 17
                    ca[i * 2 + 1] = (b ushr 4) * 17
                }
                decodeColorBlock(data, off + 8, cr, cg, cb, ca, isDxt1 = false)
                off += 16
                writeBlock(out, width, height, bx, by, cr, cg, cb, ca)
            }
        }
        return out
    }

    fun decodeBc3(data: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        val bw = (width + 3) / 4
        val bh = (height + 3) / 4
        val cr = IntArray(16)
        val cg = IntArray(16)
        val cb = IntArray(16)
        val ca = IntArray(16)
        val alphaLut = IntArray(8)
        var off = 0
        for (by in 0 until bh) {
            for (bx in 0 until bw) {
                val a0 = u8(data, off)
                val a1 = u8(data, off + 1)
                alphaLut[0] = a0
                alphaLut[1] = a1
                if (a0 > a1) {
                    alphaLut[2] = (6 * a0 + 1 * a1) / 7
                    alphaLut[3] = (5 * a0 + 2 * a1) / 7
                    alphaLut[4] = (4 * a0 + 3 * a1) / 7
                    alphaLut[5] = (3 * a0 + 4 * a1) / 7
                    alphaLut[6] = (2 * a0 + 5 * a1) / 7
                    alphaLut[7] = (1 * a0 + 6 * a1) / 7
                } else {
                    alphaLut[2] = (4 * a0 + 1 * a1) / 5
                    alphaLut[3] = (3 * a0 + 2 * a1) / 5
                    alphaLut[4] = (2 * a0 + 3 * a1) / 5
                    alphaLut[5] = (1 * a0 + 4 * a1) / 5
                    alphaLut[6] = 0
                    alphaLut[7] = 255
                }
                var aBits = 0L
                for (i in 0 until 6) {
                    aBits = aBits or (u8(data, off + 2 + i).toLong() shl (i * 8))
                }
                for (i in 0 until 16) {
                    val idx = ((aBits ushr (i * 3)) and 0x7L).toInt()
                    ca[i] = alphaLut[idx]
                }
                decodeColorBlock(data, off + 8, cr, cg, cb, ca, isDxt1 = false)
                off += 16
                writeBlock(out, width, height, bx, by, cr, cg, cb, ca)
            }
        }
        return out
    }

    private fun writeBlock(
        out: ByteArray,
        width: Int,
        height: Int,
        bx: Int,
        by: Int,
        cr: IntArray,
        cg: IntArray,
        cb: IntArray,
        ca: IntArray,
    ) {
        val baseX = bx * 4
        val baseY = by * 4
        for (py in 0 until 4) {
            val y = baseY + py
            if (y >= height) continue
            for (px in 0 until 4) {
                val x = baseX + px
                if (x >= width) continue
                val src = py * 4 + px
                val dst = (y * width + x) * 4
                out[dst] = cr[src].toByte()
                out[dst + 1] = cg[src].toByte()
                out[dst + 2] = cb[src].toByte()
                out[dst + 3] = ca[src].toByte()
            }
        }
    }
}
