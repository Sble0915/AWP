package com.awp.mobile.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.awp.mobile.core.ImageCodec
import com.awp.mobile.core.RgbaImage
import java.nio.ByteBuffer
import kotlin.math.roundToInt

class AndroidImageCodec : ImageCodec {
    private fun bitmapToRgba(bitmap: Bitmap): RgbaImage {
        val argbBmp = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        val w = argbBmp.width
        val h = argbBmp.height
        val rgba = ByteArray(w * h * 4)
        argbBmp.copyPixelsToBuffer(ByteBuffer.wrap(rgba))
        if (argbBmp !== bitmap) argbBmp.recycle()
        return RgbaImage(w, h, rgba)
    }

    override fun decode(encoded: ByteArray): RgbaImage {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
        }
        val bmp = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, opts)
            ?: throw IllegalArgumentException("BitmapFactory failed to decode image bytes (${encoded.size} B)")
        return try {
            bitmapToRgba(bmp)
        } finally {
            bmp.recycle()
        }
    }

    override fun resize(image: RgbaImage, newWidth: Int, newHeight: Int): RgbaImage {
        val dstW = maxOf(1, newWidth)
        val dstH = maxOf(1, newHeight)
        val srcW = image.width
        val srcH = image.height
        if (dstW == srcW && dstH == srcH) return image

        val src = image.pixels
        val out = ByteArray(dstW * dstH * 4)
        val maxX = srcW - 1
        val maxY = srcH - 1
        val scaleX = srcW.toDouble() / dstW.toDouble()
        val scaleY = srcH.toDouble() / dstH.toDouble()

        val x0Arr = IntArray(dstW)
        val x1Arr = IntArray(dstW)
        val fxArr = FloatArray(dstW)
        for (x in 0 until dstW) {
            val sx = ((x + 0.5) * scaleX - 0.5).coerceIn(0.0, maxX.toDouble())
            val x0 = sx.toInt()
            x0Arr[x] = x0
            x1Arr[x] = minOf(maxX, x0 + 1)
            fxArr[x] = (sx - x0).toFloat()
        }

        val srcStride = srcW * 4
        for (y in 0 until dstH) {
            val sy = ((y + 0.5) * scaleY - 0.5).coerceIn(0.0, maxY.toDouble())
            val y0 = sy.toInt()
            val y1 = minOf(maxY, y0 + 1)
            val fy = (sy - y0).toFloat()
            val ify = 1f - fy
            val row0 = y0 * srcStride
            val row1 = y1 * srcStride
            var dstOff = y * dstW * 4

            for (x in 0 until dstW) {
                val fx = fxArr[x]
                val ifx = 1f - fx
                val w00 = ifx * ify
                val w10 = fx * ify
                val w01 = ifx * fy
                val w11 = fx * fy

                val c0 = x0Arr[x] * 4
                val c1 = x1Arr[x] * 4
                val p00 = row0 + c0
                val p10 = row0 + c1
                val p01 = row1 + c0
                val p11 = row1 + c1

                for (ch in 0 until 4) {
                    val v = (src[p00 + ch].toInt() and 0xFF) * w00 +
                        (src[p10 + ch].toInt() and 0xFF) * w10 +
                        (src[p01 + ch].toInt() and 0xFF) * w01 +
                        (src[p11 + ch].toInt() and 0xFF) * w11
                    out[dstOff++] = v.roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }
        return RgbaImage(dstW, dstH, out)
    }
}
