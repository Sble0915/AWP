package com.awp.mobile.core

import net.jpountz.lz4.LZ4Factory
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

class RgbaImage(
    val width: Int,
    val height: Int,
    val pixels: ByteArray, // width * height * 4 RGBA8888
) {
    fun crop(newW: Int, newH: Int): RgbaImage {
        if (newW >= width && newH >= height) return this
        val w = minOf(width, newW)
        val h = minOf(height, newH)
        val out = ByteArray(w * h * 4)
        for (y in 0 until h) {
            System.arraycopy(pixels, y * width * 4, out, y * w * 4, w * 4)
        }
        return RgbaImage(w, h, out)
    }

    fun padClamp4px(): RgbaImage {
        val padW = (width + 3) and 3.inv()
        val padH = (height + 3) and 3.inv()
        if (padW == width && padH == height) return this
        val out = ByteArray(padW * padH * 4)
        for (y in 0 until padH) {
            val srcY = if (y < height) y else height - 1
            System.arraycopy(pixels, srcY * width * 4, out, y * padW * 4, width * 4)
            val lastPxOff = (srcY * width + (width - 1)) * 4
            for (x in width until padW) {
                val dstOff = (y * padW + x) * 4
                out[dstOff] = pixels[lastPxOff]
                out[dstOff + 1] = pixels[lastPxOff + 1]
                out[dstOff + 2] = pixels[lastPxOff + 2]
                out[dstOff + 3] = pixels[lastPxOff + 3]
            }
        }
        return RgbaImage(padW, padH, out)
    }
}

interface ImageCodec {
    fun decode(encoded: ByteArray): RgbaImage
    fun resize(image: RgbaImage, newWidth: Int, newHeight: Int): RgbaImage
}

class UnsupportedTexError(message: String) : IllegalArgumentException(message)

class TexMip0(
    val width: Int,
    val height: Int,
    val isLz4: Int,
    val uncompSize: Int,
    val payload: ByteArray,
)

class TexInfo(
    val texv: String,
    val texi: String,
    val texFormat: Int,
    val flags: Int,
    val textureWidth: Int,
    val textureHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
    val unkInt0: Int,
    val texb: String,
    val texbVersion: Int,
    val imageCount: Int,
    val freeimageFormat: Int,
    val isVideoMp4: Int,
    val mipmapCount: Int,
    val mip0Width: Int,
    val mip0Height: Int,
    val mip0IsLz4: Int,
    val mip0UncompSize: Int,
    val mip0Payload: ByteArray,
    val images: List<TexMip0> = listOf(TexMip0(mip0Width, mip0Height, mip0IsLz4, mip0UncompSize, mip0Payload)),
    val tailBytes: ByteArray = ByteArray(0),
)

object TexConverter {
    val SUPPORTED_TEX_FORMATS = setOf(0, 1, 2, 4, 5, 6, 7, 8, 9, 12)
    private val lz4Factory = LZ4Factory.safeInstance()

    private class Cursor(val data: ByteArray, var pos: Int = 0) {
        fun readByte(): Int {
            if (pos >= data.size) throw IllegalArgumentException("Unexpected EOF in .tex")
            return data[pos++].toInt() and 0xFF
        }

        fun readCStr(): String {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = readByte()
                if (b == 0) return String(out.toByteArray(), Charsets.US_ASCII)
                out.write(b)
                if (out.size() > 64) throw IllegalArgumentException("CStr exceeded 64 bytes")
            }
        }

        fun readInt32LE(): Int {
            if (pos + 4 > data.size) throw IllegalArgumentException("Unexpected EOF reading int32")
            val v = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
            pos += 4
            return v
        }

        fun readBytes(len: Int): ByteArray {
            if (len < 0 || pos + len > data.size) {
                throw IllegalArgumentException("Truncated payload in .tex (need $len bytes)")
            }
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }

        fun skip(len: Int) {
            if (len < 0 || pos + len > data.size) {
                throw IllegalArgumentException("Truncated payload in .tex (skip $len bytes)")
            }
            pos += len
        }

        fun readRemaining(): ByteArray {
            if (pos >= data.size) return ByteArray(0)
            val out = data.copyOfRange(pos, data.size)
            pos = data.size
            return out
        }
    }

    private fun writeInt32LE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    fun parseTex(data: ByteArray): TexInfo {
        val c = Cursor(data)
        val texv = c.readCStr()
        val texi = c.readCStr()
        if (!texv.startsWith("TEXV") || !texi.startsWith("TEXI")) {
            throw IllegalArgumentException("Invalid .tex magic: $texv/$texi")
        }
        val fmt = c.readInt32LE()
        val flags = c.readInt32LE()
        val tw = c.readInt32LE()
        val th = c.readInt32LE()
        val iw = c.readInt32LE()
        val ih = c.readInt32LE()
        val unk0 = c.readInt32LE()

        val texb = c.readCStr()
        if (!texb.startsWith("TEXB")) {
            throw IllegalArgumentException("Invalid TEXB magic: $texb")
        }
        val texbVer = texb.substring(4).toIntOrNull()
            ?: throw IllegalArgumentException("Invalid TEXB version: $texb")

        val imageCount = c.readInt32LE()
        val freeimageFormat = if (texbVer >= 3) c.readInt32LE() else -1
        val isVideoMp4 = if (texbVer >= 4) c.readInt32LE() else 0

        if (imageCount < 1) throw UnsupportedTexError("Texture contains 0 images")
        if (isVideoMp4 != 0) {
            throw UnsupportedTexError("Video-backed MP4 .tex containers are not supported on-device")
        }

        val images = ArrayList<TexMip0>(imageCount)
        var firstMipCount = 0

        for (imgIdx in 0 until imageCount) {
            val mc = c.readInt32LE()
            if (mc < 1) throw UnsupportedTexError("Texture image $imgIdx contains 0 mipmaps")
            if (imgIdx == 0) firstMipCount = mc

            var mip0: TexMip0? = null
            for (mipIdx in 0 until mc) {
                val mw = c.readInt32LE()
                val mh = c.readInt32LE()
                val isLz4 = if (texbVer >= 2) c.readInt32LE() else 0
                val uncomp = if (texbVer >= 2) c.readInt32LE() else 0
                val compSize = c.readInt32LE()
                if (mipIdx == 0) {
                    val payload = c.readBytes(compSize)
                    mip0 = TexMip0(mw, mh, isLz4, uncomp, payload)
                } else {
                    c.skip(compSize)
                }
            }
            images.add(mip0!!)
        }

        val tailBytes = c.readRemaining()
        val first = images[0]

        return TexInfo(
            texv = texv,
            texi = texi,
            texFormat = fmt,
            flags = flags,
            textureWidth = tw,
            textureHeight = th,
            imageWidth = iw,
            imageHeight = ih,
            unkInt0 = unk0,
            texb = texb,
            texbVersion = texbVer,
            imageCount = imageCount,
            freeimageFormat = freeimageFormat,
            isVideoMp4 = isVideoMp4,
            mipmapCount = firstMipCount,
            mip0Width = first.width,
            mip0Height = first.height,
            mip0IsLz4 = first.isLz4,
            mip0UncompSize = first.uncompSize,
            mip0Payload = first.payload,
            images = images,
            tailBytes = tailBytes,
        )
    }

    fun decompressLz4Block(compressed: ByteArray, uncompressedSize: Int): ByteArray {
        val out = ByteArray(uncompressedSize)
        val dec = lz4Factory.safeDecompressor()
        dec.decompress(compressed, 0, compressed.size, out, 0, uncompressedSize)
        return out
    }

    /**
     * Scales frame coordinates in a TEXS0001/0002/0003 spritesheet trailer when downscaling
     * a spritesheet texture. Preserves gifWidth/gifHeight in TEXS0003 to match PC exports.
     */
    fun scaleTexsTrailer(tail: ByteArray, scaleX: Double, scaleY: Double): ByteArray {
        if (tail.isEmpty() || (scaleX == 1.0 && scaleY == 1.0)) {
            return tail
        }
        val nulIdx = tail.indexOf(0)
        if (nulIdx <= 0) return tail
        val magic = String(tail, 0, nulIdx, Charsets.US_ASCII)
        if (!magic.startsWith("TEXS")) return tail
        val ver = magic.substring(4).toIntOrNull() ?: return tail

        val headerSize = nulIdx + 1 + 4 + if (ver >= 3) 8 else 0
        if (tail.size < headerSize) return tail

        val inBuf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        inBuf.position(nulIdx + 1)
        val frameCount = inBuf.int
        if (frameCount < 0) return tail
        if (ver >= 3) {
            inBuf.int // gifWidth
            inBuf.int // gifHeight
        }
        val expectedRemaining = frameCount * 32
        if (tail.size - inBuf.position() != expectedRemaining) {
            return tail
        }

        val outBytes = tail.copyOf()
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
        val framesStart = inBuf.position()
        outBuf.position(framesStart)

        for (i in 0 until frameCount) {
            val base = framesStart + i * 32
            // imageId (base + 0) and frametime (base + 4) stay unchanged
            if (ver == 1) {
                val x = inBuf.getInt(base + 8)
                val y = inBuf.getInt(base + 12)
                val w = inBuf.getInt(base + 16)
                val u1 = inBuf.getInt(base + 20)
                val u2 = inBuf.getInt(base + 24)
                val h = inBuf.getInt(base + 28)
                outBuf.putInt(base + 8, (x * scaleX).roundToInt())
                outBuf.putInt(base + 12, (y * scaleY).roundToInt())
                outBuf.putInt(base + 16, (w * scaleX).roundToInt())
                outBuf.putInt(base + 20, (u1 * scaleY).roundToInt())
                outBuf.putInt(base + 24, (u2 * scaleX).roundToInt())
                outBuf.putInt(base + 28, (h * scaleY).roundToInt())
            } else {
                val x = inBuf.getFloat(base + 8)
                val y = inBuf.getFloat(base + 12)
                val w = inBuf.getFloat(base + 16)
                val u1 = inBuf.getFloat(base + 20)
                val u2 = inBuf.getFloat(base + 24)
                val h = inBuf.getFloat(base + 28)
                outBuf.putFloat(base + 8, (x * scaleX).toFloat())
                outBuf.putFloat(base + 12, (y * scaleY).toFloat())
                outBuf.putFloat(base + 16, (w * scaleX).toFloat())
                outBuf.putFloat(base + 20, (u1 * scaleY).toFloat())
                outBuf.putFloat(base + 24, (u2 * scaleX).toFloat())
                outBuf.putFloat(base + 28, (h * scaleY).toFloat())
            }
        }
        return outBytes
    }

    private fun encodeTexPayload(
        texFormat: Int,
        encodedImages: List<Triple<Int, Int, ByteArray>>,
        texWidth: Int,
        texHeight: Int,
        imgWidth: Int,
        imgHeight: Int,
        flags: Int,
        unkInt0: Int,
        useLz4: Boolean,
        tailBytes: ByteArray = ByteArray(0),
    ): ByteArray {
        val isLz4 = if (useLz4) 1 else 0
        val out = ByteArrayOutputStream()
        out.write("TEXV0005".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write("TEXI0001".toByteArray(Charsets.US_ASCII))
        out.write(0)
        writeInt32LE(out, texFormat)
        writeInt32LE(out, flags)
        writeInt32LE(out, texWidth)
        writeInt32LE(out, texHeight)
        writeInt32LE(out, imgWidth)
        writeInt32LE(out, imgHeight)
        writeInt32LE(out, unkInt0)
        out.write("TEXB0004".toByteArray(Charsets.US_ASCII))
        out.write(0)
        writeInt32LE(out, encodedImages.size) // image_count
        writeInt32LE(out, -1) // freeimage_format
        writeInt32LE(out, 0) // is_video_mp4

        for ((mipW, mipH, rawBytes) in encodedImages) {
            val payload = if (useLz4) {
                lz4Factory.fastCompressor().compress(rawBytes)
            } else {
                rawBytes
            }
            writeInt32LE(out, 1) // mipmap_count
            writeInt32LE(out, mipW)
            writeInt32LE(out, mipH)
            writeInt32LE(out, isLz4)
            writeInt32LE(out, rawBytes.size)
            writeInt32LE(out, payload.size)
            out.write(payload)
        }

        if (tailBytes.isNotEmpty()) {
            out.write(tailBytes)
        }
        return out.toByteArray()
    }

    private fun decodeMip0ToRgba(info: TexInfo, mip: TexMip0, imageCodec: ImageCodec): RgbaImage {
        val rawMip0 = if (mip.isLz4 == 1) {
            decompressLz4Block(mip.payload, mip.uncompSize)
        } else {
            mip.payload
        }
        return when {
            info.freeimageFormat >= 0 -> imageCodec.decode(rawMip0)
            info.texFormat == 0 -> RgbaImage(mip.width, mip.height, rawMip0)
            info.texFormat == 1 -> {
                val count = mip.width * mip.height
                val out = ByteArray(count * 4)
                for (i in 0 until count) {
                    val s = i * 3
                    val d = i * 4
                    out[d] = rawMip0[s]
                    out[d + 1] = rawMip0[s + 1]
                    out[d + 2] = rawMip0[s + 2]
                    out[d + 3] = 0xFF.toByte()
                }
                RgbaImage(mip.width, mip.height, out)
            }
            info.texFormat == 2 -> {
                val count = mip.width * mip.height
                val out = ByteArray(count * 4)
                for (i in 0 until count) {
                    val s = i * 2
                    val c = (rawMip0[s].toInt() and 0xFF) or ((rawMip0[s + 1].toInt() and 0xFF) shl 8)
                    val d = i * 4
                    out[d] = (((c ushr 11) and 0x1F) * 255 / 31).toByte()
                    out[d + 1] = (((c ushr 5) and 0x3F) * 255 / 63).toByte()
                    out[d + 2] = ((c and 0x1F) * 255 / 31).toByte()
                    out[d + 3] = 0xFF.toByte()
                }
                RgbaImage(mip.width, mip.height, out)
            }
            info.texFormat == 4 -> RgbaImage(
                mip.width,
                mip.height,
                DxtDecoder.decodeBc3(rawMip0, mip.width, mip.height),
            )
            info.texFormat == 6 -> RgbaImage(
                mip.width,
                mip.height,
                DxtDecoder.decodeBc2(rawMip0, mip.width, mip.height),
            )
            info.texFormat == 7 -> RgbaImage(
                mip.width,
                mip.height,
                DxtDecoder.decodeBc1(rawMip0, mip.width, mip.height),
            )
            info.texFormat == 12 -> RgbaImage(
                mip.width,
                mip.height,
                Bc7Decoder.decodeBc7(rawMip0, mip.width, mip.height),
            )
            else -> throw UnsupportedTexError("Cannot decode .tex format: ${info.texFormat}")
        }
    }

    fun convertTexForMobile(
        data: ByteArray,
        imageCodec: ImageCodec,
        maxSize: Int = 4096,
        texCodec: String = "etc2",
    ): ByteArray {
        val codec = texCodec.trim().lowercase()
        require(codec == "rgba" || codec == "etc2") {
            "Unsupported texCodec '$texCodec'"
        }

        val info = parseTex(data)
        if (info.freeimageFormat < 0 && info.texFormat !in SUPPORTED_TEX_FORMATS) {
            throw UnsupportedTexError("Unsupported .tex format: ${info.texFormat}")
        }

        val withinLimit = maxSize <= 0 || maxOf(info.imageWidth, info.imageHeight) <= maxSize
        val isSpriteSheet = info.tailBytes.isNotEmpty() || (info.flags and 0x4) != 0 || info.imageCount > 1

        // Preserve single-channel/two-channel masks and existing ETC2 unchanged.
        if (info.texFormat in setOf(5, 8, 9) &&
            info.mipmapCount == 1 &&
            info.imageCount == 1 &&
            info.freeimageFormat == -1 &&
            withinLimit
        ) {
            return data
        }

        // Preserve small raw RGBA8888 effect textures uncompressed (flags |= 8).
        if (info.texFormat == 0 &&
            info.freeimageFormat == -1 &&
            info.mipmapCount == 1 &&
            info.imageCount == 1 &&
            !isSpriteSheet &&
            info.imageWidth * info.imageHeight <= 256 * 256 &&
            withinLimit
        ) {
            val raw = if (info.mip0IsLz4 == 1) {
                decompressLz4Block(info.mip0Payload, info.mip0UncompSize)
            } else {
                info.mip0Payload
            }
            val newFlags = if (info.flags == 0) info.flags or 8 else info.flags
            return encodeTexPayload(
                texFormat = 0,
                encodedImages = listOf(Triple(info.imageWidth, info.imageHeight, raw)),
                texWidth = info.imageWidth,
                texHeight = info.imageHeight,
                imgWidth = info.imageWidth,
                imgHeight = info.imageHeight,
                flags = newFlags,
                unkInt0 = info.unkInt0,
                useLz4 = false,
            )
        }

        if (info.texFormat == 8 || info.texFormat == 9) {
            if (info.freeimageFormat != -1) {
                throw UnsupportedTexError("Unsupported FreeImage mask format: ${info.texFormat}")
            }
            val channels = if (info.texFormat == 8) 2 else 1
            val outImages = ArrayList<Triple<Int, Int, ByteArray>>(info.images.size)
            var scaleX = 1.0
            var scaleY = 1.0

            for ((idx, mip) in info.images.withIndex()) {
                val rawBytes = if (mip.isLz4 == 1) {
                    decompressLz4Block(mip.payload, mip.uncompSize)
                } else {
                    mip.payload
                }
                val expectedLen = mip.width * mip.height * channels
                var outW = mip.width
                var outH = mip.height
                var packed = rawBytes

                if (maxSize > 0 && maxOf(mip.width, mip.height) > maxSize && rawBytes.size >= expectedLen) {
                    val rgba = ByteArray(mip.width * mip.height * 4)
                    for (p in 0 until mip.width * mip.height) {
                        val srcOff = p * channels
                        val dstOff = p * 4
                        val r = rawBytes[srcOff]
                        if (channels == 2) {
                            rgba[dstOff] = r
                            rgba[dstOff + 1] = rawBytes[srcOff + 1]
                            rgba[dstOff + 2] = 0
                        } else {
                            rgba[dstOff] = r
                            rgba[dstOff + 1] = r
                            rgba[dstOff + 2] = r
                        }
                        rgba[dstOff + 3] = 0xFF.toByte()
                    }
                    var img = RgbaImage(mip.width, mip.height, rgba)
                    if (img.width > info.imageWidth || img.height > info.imageHeight) {
                        img = img.crop(info.imageWidth, info.imageHeight)
                    }
                    val origW = img.width
                    val origH = img.height
                    val scale = maxSize.toDouble() / maxOf(origW, origH).toDouble()
                    val nw = maxOf(1, (origW * scale).roundToInt())
                    val nh = maxOf(1, (origH * scale).roundToInt())
                    img = imageCodec.resize(img, nw, nh)
                    outW = img.width
                    outH = img.height
                    if (idx == 0) {
                        scaleX = nw.toDouble() / origW.toDouble()
                        scaleY = nh.toDouble() / origH.toDouble()
                    }
                    packed = ByteArray(outW * outH * channels)
                    for (p in 0 until outW * outH) {
                        val srcOff = p * 4
                        val dstOff = p * channels
                        packed[dstOff] = img.pixels[srcOff]
                        if (channels == 2) {
                            packed[dstOff + 1] = img.pixels[srcOff + 1]
                        }
                    }
                }
                outImages.add(Triple(outW, outH, packed))
            }

            val scaledTail = scaleTexsTrailer(info.tailBytes, scaleX, scaleY)
            return encodeTexPayload(
                texFormat = info.texFormat,
                encodedImages = outImages,
                texWidth = info.imageWidth,
                texHeight = info.imageHeight,
                imgWidth = info.imageWidth,
                imgHeight = info.imageHeight,
                flags = if (info.flags == 0) info.flags or 8 else info.flags,
                unkInt0 = info.unkInt0,
                useLz4 = true,
                tailBytes = scaledTail,
            )
        }

        val useEtc2 = (codec == "etc2" && !isSpriteSheet)
        val newFlags = if (info.flags == 0) info.flags or 8 else info.flags
        val outImages = ArrayList<Triple<Int, Int, ByteArray>>(info.images.size)

        var scaleX = 1.0
        var scaleY = 1.0
        var hdrTexW = info.imageWidth
        var hdrTexH = info.imageHeight

        for ((idx, mip) in info.images.withIndex()) {
            var img = decodeMip0ToRgba(info, mip, imageCodec)
            if (img.width > info.imageWidth || img.height > info.imageHeight) {
                img = img.crop(info.imageWidth, info.imageHeight)
            }
            val origImgW = img.width
            val origImgH = img.height
            var curScaleX = 1.0
            var curScaleY = 1.0
            if (maxSize > 0 && maxOf(origImgW, origImgH) > maxSize) {
                val scale = maxSize.toDouble() / maxOf(origImgW, origImgH).toDouble()
                val nw = maxOf(1, (origImgW * scale).roundToInt())
                val nh = maxOf(1, (origImgH * scale).roundToInt())
                img = imageCodec.resize(img, nw, nh)
                curScaleX = nw.toDouble() / origImgW.toDouble()
                curScaleY = nh.toDouble() / origImgH.toDouble()
            }
            if (idx == 0) {
                scaleX = curScaleX
                scaleY = curScaleY
            }

            if (useEtc2) {
                val resizedW = img.width
                val resizedH = img.height
                val padded = img.padClamp4px()
                val etc2Bytes = Etc2Encoder.encodeEtc2Rgba(padded.pixels, padded.width, padded.height)
                outImages.add(Triple(padded.width, padded.height, etc2Bytes))
                if (idx == 0) {
                    hdrTexW = if (curScaleX == 1.0) padded.width else (padded.width.toDouble() * info.imageWidth.toDouble() / resizedW.toDouble()).roundToInt()
                    hdrTexH = if (curScaleY == 1.0) padded.height else (padded.height.toDouble() * info.imageHeight.toDouble() / resizedH.toDouble()).roundToInt()
                }
            } else {
                outImages.add(Triple(img.width, img.height, img.pixels))
                if (idx == 0) {
                    hdrTexW = info.imageWidth
                    hdrTexH = info.imageHeight
                }
            }
        }

        val scaledTail = scaleTexsTrailer(info.tailBytes, scaleX, scaleY)

        return encodeTexPayload(
            texFormat = if (useEtc2) 5 else 0,
            encodedImages = outImages,
            texWidth = hdrTexW,
            texHeight = hdrTexH,
            imgWidth = info.imageWidth,
            imgHeight = info.imageHeight,
            flags = newFlags,
            unkInt0 = info.unkInt0,
            useLz4 = true,
            tailBytes = scaledTail,
        )
    }
}
