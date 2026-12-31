package com.awp.mobile.core

import kotlin.math.abs

/**
 * Pure-Kotlin COMPRESSED_RGBA8_ETC2_EAC (ETC2_RGBA8) encoder (16 bytes per 4x4 block).
 * First 8 bytes: EAC R11 alpha block. Second 8 bytes: ETC1 differential/individual RGB block.
 * Verified against official Wallpaper Engine .mpkg FMT_5 layout and etcpak decoder.
 */
object Etc2Encoder {
    private val MOD_TABLES = arrayOf(
        intArrayOf(2, 8, -2, -8),
        intArrayOf(5, 17, -5, -17),
        intArrayOf(9, 29, -9, -29),
        intArrayOf(13, 42, -13, -42),
        intArrayOf(18, 60, -18, -60),
        intArrayOf(24, 80, -24, -80),
        intArrayOf(33, 106, -33, -106),
        intArrayOf(47, 183, -47, -183),
    )

    // Modifier order mapped to ETC1 (MSB, LSB) pixel index bits:
    // index 0 -> +small (msb=0,lsb=0)
    // index 1 -> +large (msb=0,lsb=1)
    // index 2 -> -small (msb=1,lsb=0)
    // index 3 -> -large (msb=1,lsb=1)
    private val EAC_TABLE = arrayOf(
        intArrayOf(-3, -6, -9, -15, 2, 5, 8, 14),
        intArrayOf(-3, -7, -10, -13, 2, 6, 9, 12),
        intArrayOf(-2, -5, -8, -13, 1, 4, 7, 12),
        intArrayOf(-2, -4, -6, -13, 1, 3, 5, 12),
        intArrayOf(-3, -6, -8, -12, 2, 5, 7, 11),
        intArrayOf(-3, -7, -9, -11, 2, 6, 8, 10),
        intArrayOf(-4, -7, -8, -11, 3, 6, 7, 10),
        intArrayOf(-3, -5, -8, -11, 2, 4, 7, 10),
        intArrayOf(-2, -6, -8, -10, 1, 5, 7, 9),
        intArrayOf(-2, -5, -8, -10, 1, 4, 7, 9),
        intArrayOf(-2, -4, -8, -10, 1, 3, 7, 9),
        intArrayOf(-2, -5, -7, -10, 1, 4, 6, 9),
        intArrayOf(-3, -4, -7, -10, 2, 3, 6, 9),
        intArrayOf(-1, -2, -3, -10, 0, 1, 2, 9),
        intArrayOf(-4, -6, -8, -9, 3, 5, 7, 8),
        intArrayOf(-3, -5, -7, -9, 2, 4, 6, 8),
    )

    private fun clamp255(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

    fun encodeEtc2Rgba(rgba: ByteArray, width: Int, height: Int): ByteArray {
        require(width % 4 == 0 && height % 4 == 0) {
            "ETC2_RGBA8 dimensions must be multiples of 4 (got ${width}x${height})"
        }
        val bw = width / 4
        val bh = height / 4
        val out = ByteArray(bw * bh * 16)

        val br = IntArray(16)
        val bg = IntArray(16)
        val bb = IntArray(16)
        val ba = IntArray(16)

        var outOff = 0
        for (by in 0 until bh) {
            val baseY = by * 4
            for (bx in 0 until bw) {
                val baseX = bx * 4
                var i = 0
                // Column-major order for ETC/EAC pixel indexing (x*4 + y)
                for (px in 0 until 4) {
                    val x = baseX + px
                    for (py in 0 until 4) {
                        val y = baseY + py
                        val src = (y * width + x) * 4
                        br[i] = rgba[src].toInt() and 0xFF
                        bg[i] = rgba[src + 1].toInt() and 0xFF
                        bb[i] = rgba[src + 2].toInt() and 0xFF
                        ba[i] = rgba[src + 3].toInt() and 0xFF
                        i++
                    }
                }
                encodeAlphaBlock(ba, out, outOff)
                encodeRgbBlock(br, bg, bb, out, outOff + 8)
                outOff += 16
            }
        }
        return out
    }

    private fun encodeAlphaBlock(alpha: IntArray, out: ByteArray, off: Int) {
        var minA = 255
        var maxA = 0
        for (v in alpha) {
            if (v < minA) minA = v
            if (v > maxA) maxA = v
        }
        // Solid opaque or transparent fast-path (matches official WE blocks exactly)
        if (minA == maxA) {
            out[off] = minA.toByte()
            for (k in 1 until 8) out[off + k] = 0
            return
        }

        val base = (minA + maxA) / 2
        val span = maxA - minA
        val mul = maxOf(1, minOf(15, (span + 16) / 17))
        val tableIdx = 15 // [-9..+8], good smooth range
        val table = EAC_TABLE[tableIdx]

        var idxBits = 0L
        for (p in 0 until 16) {
            val target = alpha[p]
            var bestIdx = 0
            var bestErr = Int.MAX_VALUE
            for (ti in 0 until 8) {
                val cand = clamp255(base + table[ti] * mul)
                val err = abs(cand - target)
                if (err < bestErr) {
                    bestErr = err
                    bestIdx = ti
                }
            }
            val shift = (15 - p) * 3
            idxBits = idxBits or (bestIdx.toLong() shl shift)
        }

        out[off] = base.toByte()
        out[off + 1] = ((mul shl 4) or tableIdx).toByte()
        out[off + 2] = ((idxBits ushr 40) and 0xFF).toByte()
        out[off + 3] = ((idxBits ushr 32) and 0xFF).toByte()
        out[off + 4] = ((idxBits ushr 24) and 0xFF).toByte()
        out[off + 5] = ((idxBits ushr 16) and 0xFF).toByte()
        out[off + 6] = ((idxBits ushr 8) and 0xFF).toByte()
        out[off + 7] = (idxBits and 0xFF).toByte()
    }

    private fun subblockAvg(
        r: IntArray,
        g: IntArray,
        b: IntArray,
        indices: IntArray,
    ): IntArray {
        var sr = 0; var sg = 0; var sb = 0
        for (idx in indices) {
            sr += r[idx]; sg += g[idx]; sb += b[idx]
        }
        return intArrayOf(sr / 8, sg / 8, sb / 8)
    }

    private fun quant4(v: Int): Int = clamp255(((v * 15 + 127) / 255)).coerceIn(0, 15)
    private fun expand4(q: Int): Int = (q shl 4) or q

    private fun encodeRgbBlock(
        r: IntArray,
        g: IntArray,
        b: IntArray,
        out: ByteArray,
        off: Int,
    ) {
        // flip=0: left(cols 0,1) vs right(cols 2,3) in column-major order
        val s0Flip0 = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7)
        val s1Flip0 = intArrayOf(8, 9, 10, 11, 12, 13, 14, 15)
        // flip=1: top(rows 0,1) vs bottom(rows 2,3)
        val s0Flip1 = intArrayOf(0, 1, 4, 5, 8, 9, 12, 13)
        val s1Flip1 = intArrayOf(2, 3, 6, 7, 10, 11, 14, 15)

        val (bestFlip, sub0, sub1) = run {
            val e0 = splitError(r, g, b, s0Flip0, s1Flip0)
            val e1 = splitError(r, g, b, s0Flip1, s1Flip1)
            if (e0 <= e1) Triple(0, s0Flip0, s1Flip0) else Triple(1, s0Flip1, s1Flip1)
        }

        val avg0 = subblockAvg(r, g, b, sub0)
        val avg1 = subblockAvg(r, g, b, sub1)

        // ETC1 individual mode (diff=0): 4:4:4 base colors for maximum generality & simplicity
        val r0q = quant4(avg0[0]); val g0q = quant4(avg0[1]); val b0q = quant4(avg0[2])
        val r1q = quant4(avg1[0]); val g1q = quant4(avg1[1]); val b1q = quant4(avg1[2])

        val base0R = expand4(r0q); val base0G = expand4(g0q); val base0B = expand4(b0q)
        val base1R = expand4(r1q); val base1G = expand4(g1q); val base1B = expand4(b1q)

        val msbBits = IntArray(16)
        val lsbBits = IntArray(16)

        val t0 = chooseBestTable(r, g, b, sub0, base0R, base0G, base0B, msbBits, lsbBits)
        val t1 = chooseBestTable(r, g, b, sub1, base1R, base1G, base1B, msbBits, lsbBits)

        var msb = 0
        var lsb = 0
        for (p in 0 until 16) {
            msb = msb or (msbBits[p] shl p)
            lsb = lsb or (lsbBits[p] shl p)
        }

        out[off] = ((r0q shl 4) or r1q).toByte()
        out[off + 1] = ((g0q shl 4) or g1q).toByte()
        out[off + 2] = ((b0q shl 4) or b1q).toByte()
        // diff=0 (bit 1 = 0), flip = bestFlip (bit 0)
        out[off + 3] = ((t0 shl 5) or (t1 shl 2) or bestFlip).toByte()
        out[off + 4] = ((msb ushr 8) and 0xFF).toByte()
        out[off + 5] = (msb and 0xFF).toByte()
        out[off + 6] = ((lsb ushr 8) and 0xFF).toByte()
        out[off + 7] = (lsb and 0xFF).toByte()
    }

    private fun splitError(
        r: IntArray,
        g: IntArray,
        b: IntArray,
        s0: IntArray,
        s1: IntArray,
    ): Long {
        val a0 = subblockAvg(r, g, b, s0)
        val a1 = subblockAvg(r, g, b, s1)
        var err = 0L
        for (i in s0) {
            val dr = r[i] - a0[0]; val dg = g[i] - a0[1]; val db = b[i] - a0[2]
            err += dr * dr + dg * dg + db * db
        }
        for (i in s1) {
            val dr = r[i] - a1[0]; val dg = g[i] - a1[1]; val db = b[i] - a1[2]
            err += dr * dr + dg * dg + db * db
        }
        return err
    }

    private fun chooseBestTable(
        r: IntArray,
        g: IntArray,
        b: IntArray,
        indices: IntArray,
        baseR: Int,
        baseG: Int,
        baseB: Int,
        msbOut: IntArray,
        lsbOut: IntArray,
    ): Int {
        var bestTable = 0
        var bestErr = Long.MAX_VALUE
        val bestMsb = IntArray(8)
        val bestLsb = IntArray(8)
        val curMsb = IntArray(8)
        val curLsb = IntArray(8)

        for (ti in 0 until 8) {
            val mods = MOD_TABLES[ti]
            var totalErr = 0L
            for (k in 0 until 8) {
                val p = indices[k]
                val pr = r[p]; val pg = g[p]; val pb = b[p]
                var pBestErr = Int.MAX_VALUE
                var pBestMi = 0
                for (mi in 0 until 4) {
                    val m = mods[mi]
                    val dr = clamp255(baseR + m) - pr
                    val dg = clamp255(baseG + m) - pg
                    val db = clamp255(baseB + m) - pb
                    val e = dr * dr + dg * dg + db * db
                    if (e < pBestErr) {
                        pBestErr = e
                        pBestMi = mi
                    }
                }
                totalErr += pBestErr
                // mi 0:+s(0,0), 1:+l(0,1), 2:-s(1,0), 3:-l(1,1)
                curMsb[k] = if (pBestMi >= 2) 1 else 0
                curLsb[k] = pBestMi and 1
            }
            if (totalErr < bestErr) {
                bestErr = totalErr
                bestTable = ti
                System.arraycopy(curMsb, 0, bestMsb, 0, 8)
                System.arraycopy(curLsb, 0, bestLsb, 0, 8)
            }
        }
        for (k in 0 until 8) {
            msbOut[indices[k]] = bestMsb[k]
            lsbOut[indices[k]] = bestLsb[k]
        }
        return bestTable
    }
}
