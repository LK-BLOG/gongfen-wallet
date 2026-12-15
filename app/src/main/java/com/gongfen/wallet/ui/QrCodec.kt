package com.gongfen.wallet.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer

/** 纯 ZXing 像素处理，方便单测；不依赖 Android。 */
object QrCodec {
    fun grayFromYPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray {
        val src = buffer.duplicate()
        val gray = ByteArray(width * height)
        if (pixelStride == 1 && rowStride == width) {
            src.get(gray)
            return gray
        }
        for (row in 0 until height) {
            val base = row * rowStride
            for (col in 0 until width) {
                val index = base + col * pixelStride
                if (index < src.limit()) gray[row * width + col] = src.get(index)
            }
        }
        return gray
    }

    fun rotateGray(src: ByteArray, width: Int, height: Int, degrees: Int): Triple<ByteArray, Int, Int> {
        if (degrees % 360 == 0) return Triple(src, width, height)
        return when (degrees % 360) {
            90 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = src[y * width + x]
                }
                Triple(out, height, width)
            }
            180 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) for (x in 0 until width) {
                    out[(height - 1 - y) * width + (width - 1 - x)] = src[y * width + x]
                }
                Triple(out, width, height)
            }
            270 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = src[y * width + x]
                }
                Triple(out, height, width)
            }
            else -> Triple(src, width, height)
        }
    }

    fun decodeGray(gray: ByteArray, width: Int, height: Int, reader: MultiFormatReader): String? {
        if (width <= 0 || height <= 0) return null
        return runCatching {
            val source = PlanarYUVLuminanceSource(gray, width, height, 0, 0, width, height, false)
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull().also { reader.reset() }
    }

    fun decodeAllRotations(
        gray: ByteArray,
        width: Int,
        height: Int,
        baseRotation: Int,
        reader: MultiFormatReader
    ): String? {
        val rotations = listOf(baseRotation, 0, 90, 180, 270).distinct()
        for (rotation in rotations) {
            val rotated = rotateGray(gray, width, height, rotation)
            decodeGray(rotated.first, rotated.second, rotated.third, reader)?.let { return it }
        }
        return null
    }

    fun decodePixels(pixels: IntArray, width: Int, height: Int, reader: MultiFormatReader): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        return runCatching {
            val source = RGBLuminanceSource(width, height, pixels)
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull().also { reader.reset() }
    }
}
