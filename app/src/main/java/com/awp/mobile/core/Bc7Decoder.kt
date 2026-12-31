package com.awp.mobile.core

/**
 * Pure-Kotlin BC7 (BPTC) texture decoder covering all 8 modes (0..7),
 * returning RGBA8888 pixels.
 */
object Bc7Decoder {
    private class ModeInfo(
        val ns: Int,   // subsets
        val pb: Int,   // partition bits
        val rb: Int,   // rotation bits
        val isb: Int,  // index selection bits
        val cb: Int,   // color bits
        val ab: Int,   // alpha bits
        val epb: Int,  // per-endpoint p-bits
        val spb: Int,  // shared subset p-bits
        val ib: Int,   // primary index bits
        val ib2: Int,  // secondary index bits
    )

    private val MODES = arrayOf(
        ModeInfo(3, 4, 0, 0, 4, 0, 1, 0, 3, 0), // mode 0
        ModeInfo(2, 6, 0, 0, 6, 0, 0, 1, 3, 0), // mode 1
        ModeInfo(3, 6, 0, 0, 5, 0, 0, 0, 2, 0), // mode 2
        ModeInfo(2, 6, 0, 0, 7, 0, 1, 0, 2, 0), // mode 3
        ModeInfo(1, 0, 2, 1, 5, 6, 0, 0, 2, 3), // mode 4
        ModeInfo(1, 0, 2, 0, 7, 8, 0, 0, 2, 2), // mode 5
        ModeInfo(1, 0, 0, 0, 7, 7, 1, 0, 4, 0), // mode 6
        ModeInfo(2, 6, 0, 0, 5, 5, 1, 0, 2, 0), // mode 7
    )

    // Table.P2 (1 bit per texel, 64 partitions)
    private val PARTITION_2 = intArrayOf(
        0xcccc, 0x8888, 0xeeee, 0xecc8, 0xc880, 0xfeec, 0xfec8, 0xec80,
        0xc800, 0xffec, 0xfe80, 0xe800, 0xffe8, 0xff00, 0xfff0, 0xf000,
        0xf710, 0x008e, 0x7100, 0x08ce, 0x008c, 0x7310, 0x3100, 0x8cce,
        0x088c, 0x3110, 0x6666, 0x366c, 0x17e8, 0x0ff0, 0x718e, 0x399c,
        0xaaaa, 0xf0f0, 0x5a5a, 0x33cc, 0x3c3c, 0x55aa, 0x9696, 0xa55a,
        0x73ce, 0x13c8, 0x324c, 0x3bdc, 0x6996, 0xc33c, 0x9966, 0x0660,
        0x0272, 0x04e4, 0x4e40, 0x2720, 0xc936, 0x936c, 0x39c6, 0x639c,
        0x9336, 0x9cc6, 0x817e, 0xe718, 0xccf0, 0x0fcc, 0x7744, 0xee22,
    )

    // Table.P3 (2 bits per texel, 64 partitions)
    private val PARTITION_3 = intArrayOf(
        0xaa685050.toInt(), 0x6a5a5040, 0x5a5a4200, 0x5450a0a8, 0xa5a50000.toInt(), 0xa0a05050.toInt(), 0x5555a0a0, 0x5a5a5050,
        0xaa550000.toInt(), 0xaa555500.toInt(), 0xaaaa5500.toInt(), 0x90909090.toInt(), 0x94949494.toInt(), 0xa4a4a4a4.toInt(), 0xa9a59450.toInt(), 0x2a0a4250,
        0xa5945040.toInt(), 0x0a425054, 0xa5a5a500.toInt(), 0x55a0a0a0, 0xa8a85454.toInt(), 0x6a6a4040, 0xa4a45000.toInt(), 0x1a1a0500,
        0x0050a4a4, 0xaaa59090.toInt(), 0x14696914, 0x69691400, 0xa08585a0.toInt(), 0xaa821414.toInt(), 0x50a4a450, 0x6a5a0200,
        0xa9a58000.toInt(), 0x5090a0a8, 0xa8a09050.toInt(), 0x24242424, 0x00aa5500, 0x24924924, 0x24499224, 0x50a50a50,
        0x500aa550, 0xaaaa4444.toInt(), 0x66660000, 0xa5a0a5a0.toInt(), 0x50a050a0, 0x69286928, 0x44aaaa44, 0x66666600,
        0xaa444444.toInt(), 0x54a854a8, 0x95809580.toInt(), 0x96969600.toInt(), 0xa85454a8.toInt(), 0x80959580.toInt(), 0xaa141414.toInt(), 0x96960000.toInt(),
        0xaaaa1414.toInt(), 0xa05050a0.toInt(), 0xa0a5a5a0.toInt(), 0x96000000.toInt(), 0x40804080, 0xa9a8a9a8.toInt(), 0xaaaaaa44.toInt(), 0x2a4a5254,
    )

    // Table.A2
    private val ANCHOR_2 = intArrayOf(
        15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15,
        15, 2, 8, 2, 2, 8, 8, 15, 2, 8, 2, 2, 8, 8, 2, 2,
        15, 15, 6, 8, 2, 8, 15, 15, 2, 8, 2, 2, 2, 15, 15, 6,
        6, 2, 6, 8, 15, 15, 2, 2, 15, 15, 15, 15, 15, 2, 2, 15,
    )

    // Table.A3a
    private val ANCHOR_3A = intArrayOf(
        3, 3, 15, 15, 8, 3, 15, 15, 8, 8, 6, 6, 6, 5, 3, 3,
        3, 3, 8, 15, 3, 3, 6, 10, 5, 8, 8, 6, 8, 5, 15, 15,
        8, 15, 3, 5, 6, 10, 8, 15, 15, 3, 15, 5, 15, 15, 15, 15,
        3, 15, 5, 5, 5, 8, 5, 10, 5, 10, 8, 13, 15, 12, 3, 3,
    )

    // Table.A3b
    private val ANCHOR_3B = intArrayOf(
        15, 8, 8, 3, 15, 15, 3, 8, 15, 15, 15, 15, 15, 15, 15, 8,
        15, 8, 15, 3, 15, 8, 15, 8, 3, 15, 6, 10, 15, 15, 10, 8,
        15, 3, 15, 10, 10, 8, 9, 10, 6, 15, 8, 15, 3, 6, 6, 8,
        15, 3, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 3, 15, 15, 8,
    )

    private val WEIGHTS_2 = intArrayOf(0, 21, 43, 64)
    private val WEIGHTS_3 = intArrayOf(0, 9, 18, 27, 37, 46, 55, 64)
    private val WEIGHTS_4 = intArrayOf(0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64)

    private fun weightsFor(bits: Int): IntArray = when (bits) {
        2 -> WEIGHTS_2
        3 -> WEIGHTS_3
        else -> WEIGHTS_4
    }

    private fun readU64LE(data: ByteArray, offset: Int): Long {
        return (data[offset].toLong() and 0xFFL) or
            ((data[offset + 1].toLong() and 0xFFL) shl 8) or
            ((data[offset + 2].toLong() and 0xFFL) shl 16) or
            ((data[offset + 3].toLong() and 0xFFL) shl 24) or
            ((data[offset + 4].toLong() and 0xFFL) shl 32) or
            ((data[offset + 5].toLong() and 0xFFL) shl 40) or
            ((data[offset + 6].toLong() and 0xFFL) shl 48) or
            ((data[offset + 7].toLong() and 0xFFL) shl 56)
    }

    private fun extractBits(lo: Long, hi: Long, bitPos: Int, count: Int): Int {
        if (count <= 0) return 0
        val mask = (1L shl count) - 1L
        return if (bitPos >= 64) {
            ((hi ushr (bitPos - 64)) and mask).toInt()
        } else if (bitPos + count <= 64) {
            ((lo ushr bitPos) and mask).toInt()
        } else {
            val loBits = 64 - bitPos
            val partLo = (lo ushr bitPos) and ((1L shl loBits) - 1L)
            val partHi = (hi and ((1L shl (count - loBits)) - 1L)) shl loBits
            (partLo or partHi).toInt()
        }
    }

    private fun unquantize(value: Int, bits: Int): Int {
        val shifted = value shl (8 - bits)
        return (shifted or (shifted ushr bits)) and 0xFF
    }

    private fun getSubset(ns: Int, partition: Int, texel: Int): Int = when (ns) {
        2 -> (PARTITION_2[partition] ushr texel) and 1
        3 -> (PARTITION_3[partition] ushr (texel * 2)) and 3
        else -> 0
    }

    private fun isAnchor(ns: Int, partition: Int, texel: Int): Boolean {
        if (texel == 0) return true
        return when (ns) {
            2 -> texel == ANCHOR_2[partition]
            3 -> texel == ANCHOR_3A[partition] || texel == ANCHOR_3B[partition]
            else -> false
        }
    }

    private fun interpolate(e0: Int, e1: Int, weight: Int): Int {
        return ((e0 * (64 - weight) + e1 * weight + 32) ushr 6) and 0xFF
    }

    private fun decodeBlock(
        data: ByteArray,
        offset: Int,
        outR: IntArray,
        outG: IntArray,
        outB: IntArray,
        outA: IntArray,
    ) {
        val firstByte = data[offset].toInt() and 0xFF
        if (firstByte == 0) {
            for (i in 0 until 16) {
                outR[i] = 0; outG[i] = 0; outB[i] = 0; outA[i] = 0
            }
            return
        }

        val lo = readU64LE(data, offset)
        val hi = readU64LE(data, offset + 8)

        var mode = 0
        while (mode < 8 && (firstByte and (1 shl mode)) == 0) {
            mode++
        }
        val info = MODES[mode]
        var bit = mode + 1

        val partition = extractBits(lo, hi, bit, info.pb); bit += info.pb
        val rotation = extractBits(lo, hi, bit, info.rb); bit += info.rb
        val idxSel = extractBits(lo, hi, bit, info.isb); bit += info.isb

        val numEp = info.ns shl 1
        val epR = IntArray(numEp)
        val epG = IntArray(numEp)
        val epB = IntArray(numEp)
        val epA = IntArray(numEp) { 255 }

        for (i in 0 until numEp) {
            epR[i] = extractBits(lo, hi, bit, info.cb); bit += info.cb
        }
        for (i in 0 until numEp) {
            epG[i] = extractBits(lo, hi, bit, info.cb); bit += info.cb
        }
        for (i in 0 until numEp) {
            epB[i] = extractBits(lo, hi, bit, info.cb); bit += info.cb
        }
        if (info.ab > 0) {
            for (i in 0 until numEp) {
                epA[i] = extractBits(lo, hi, bit, info.ab); bit += info.ab
            }
        }

        var cBits = info.cb
        var aBits = info.ab

        if (info.epb == 1) {
            for (i in 0 until numEp) {
                val p = extractBits(lo, hi, bit, 1); bit += 1
                epR[i] = (epR[i] shl 1) or p
                epG[i] = (epG[i] shl 1) or p
                epB[i] = (epB[i] shl 1) or p
                if (info.ab > 0) {
                    epA[i] = (epA[i] shl 1) or p
                }
            }
            cBits += 1
            if (info.ab > 0) aBits += 1
        } else if (info.spb == 1) {
            for (s in 0 until info.ns) {
                val p = extractBits(lo, hi, bit, 1); bit += 1
                val i0 = s shl 1
                val i1 = i0 + 1
                epR[i0] = (epR[i0] shl 1) or p
                epG[i0] = (epG[i0] shl 1) or p
                epB[i0] = (epB[i0] shl 1) or p
                epR[i1] = (epR[i1] shl 1) or p
                epG[i1] = (epG[i1] shl 1) or p
                epB[i1] = (epB[i1] shl 1) or p
            }
            cBits += 1
        }

        for (i in 0 until numEp) {
            epR[i] = unquantize(epR[i], cBits)
            epG[i] = unquantize(epG[i], cBits)
            epB[i] = unquantize(epB[i], cBits)
            if (info.ab > 0) {
                epA[i] = unquantize(epA[i], aBits)
            }
        }

        val primaryIdx = IntArray(16)
        for (i in 0 until 16) {
            val nBits = if (isAnchor(info.ns, partition, i)) info.ib - 1 else info.ib
            primaryIdx[i] = extractBits(lo, hi, bit, nBits); bit += nBits
        }

        val secondaryIdx = if (info.ib2 > 0) {
            val arr = IntArray(16)
            for (i in 0 until 16) {
                val nBits = if (i == 0) info.ib2 - 1 else info.ib2
                arr[i] = extractBits(lo, hi, bit, nBits); bit += nBits
            }
            arr
        } else {
            null
        }

        val primaryWeights = weightsFor(info.ib)
        val secondaryWeights = if (info.ib2 > 0) weightsFor(info.ib2) else primaryWeights

        for (i in 0 until 16) {
            val subset = getSubset(info.ns, partition, i)
            val i0 = subset shl 1
            val i1 = i0 + 1

            val cw: Int
            val aw: Int
            if (secondaryIdx != null) {
                if (idxSel == 0) {
                    cw = primaryWeights[primaryIdx[i]]
                    aw = secondaryWeights[secondaryIdx[i]]
                } else {
                    cw = secondaryWeights[secondaryIdx[i]]
                    aw = primaryWeights[primaryIdx[i]]
                }
            } else {
                val w = primaryWeights[primaryIdx[i]]
                cw = w
                aw = w
            }

            var r = interpolate(epR[i0], epR[i1], cw)
            var g = interpolate(epG[i0], epG[i1], cw)
            var b = interpolate(epB[i0], epB[i1], cw)
            var a = if (info.ab > 0) interpolate(epA[i0], epA[i1], aw) else 255

            when (rotation) {
                1 -> { val tmp = r; r = a; a = tmp }
                2 -> { val tmp = g; g = a; a = tmp }
                3 -> { val tmp = b; b = a; a = tmp }
            }

            outR[i] = r
            outG[i] = g
            outB[i] = b
            outA[i] = a
        }
    }

    fun decodeBc7(data: ByteArray, width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        val bw = (width + 3) / 4
        val bh = (height + 3) / 4
        val r = IntArray(16)
        val g = IntArray(16)
        val b = IntArray(16)
        val a = IntArray(16)
        var off = 0
        for (by in 0 until bh) {
            for (bx in 0 until bw) {
                if (off + 16 > data.size) {
                    throw IllegalArgumentException("Truncated BC7 block at offset $off (len=${data.size})")
                }
                decodeBlock(data, off, r, g, b, a)
                off += 16
                for (py in 0 until 4) {
                    val y = by * 4 + py
                    if (y >= height) continue
                    for (px in 0 until 4) {
                        val x = bx * 4 + px
                        if (x >= width) continue
                        val idx = py * 4 + px
                        val dst = (y * width + x) * 4
                        out[dst] = r[idx].toByte()
                        out[dst + 1] = g[idx].toByte()
                        out[dst + 2] = b[idx].toByte()
                        out[dst + 3] = a[idx].toByte()
                    }
                }
            }
        }
        return out
    }
}
