package com.gongfen.wallet

import com.gongfen.wallet.data.InviteLinks
import com.gongfen.wallet.data.PayLinks
import com.gongfen.wallet.ui.QrCodec
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class QrCodeTest {
    private fun roundTrip(text: String): String? {
        val size = 1024
        val hints = mapOf(
            EncodeHintType.MARGIN to 4,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        val source = RGBLuminanceSource(size, size, pixels)
        return runCatching {
            val reader = MultiFormatReader()
            reader.setHints(
                mapOf(
                    com.google.zxing.DecodeHintType.TRY_HARDER to true,
                    com.google.zxing.DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
                )
            )
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull()
    }

    @Test
    fun simpleQrRoundTrip() {
        assertEquals("HELLO-123", roundTrip("HELLO-123"))
    }

    @Test
    fun joinQrRoundTrip() {
        val text = InviteLinks.qr("ABCD2345")
        val decoded = roundTrip(text)
        assertEquals(text, decoded)
        assertEquals("ABCD2345", InviteLinks.codeOf(decoded!!))
    }

    @Test
    fun payQrRoundTrip() {
        val text = PayLinks.qr("GF-1234567890abcdef")
        assertEquals(text, roundTrip(text))
        assertEquals("GF-1234567890abcdef", PayLinks.userIdOf(roundTrip(text)!!))
    }

    @Test
    fun shortQrStaysUnderCapacity() {
        // 短二维码是修扫描问题的关键：不能再把整份签名档案塞进 QR。
        assertTrue(InviteLinks.qr("ABCD2345").length < 60)
        assertTrue(PayLinks.qr("GF-1234567890abcdef").length < 60)
    }

    @Test
    fun cameraPipelineHandlesRowStrideAndRotation() {
        val text = InviteLinks.qr("ABCD2345")
        val size = 640
        val matrix = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size,
            mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
            )
        )
        val gray = ByteArray(size * size) { i ->
            if (matrix.get(i % size, i / size)) 0 else 255.toByte()
        }
        // 模拟相机 Y 平面 rowStride 填充。
        val rowStride = size + 16
        val padded = ByteBuffer.allocate(rowStride * size)
        for (row in 0 until size) {
            padded.position(row * rowStride)
            padded.put(gray, row * size, size)
        }
        val extracted = QrCodec.grayFromYPlane(padded, size, size, rowStride, 1)

        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
                )
            )
        }
        for (rotation in listOf(0, 90, 180, 270)) {
            val rotated = QrCodec.rotateGray(extracted, size, size, rotation)
            assertEquals("rotation $rotation", text, QrCodec.decodeGray(rotated.first, rotated.second, rotated.third, reader))
        }
        assertEquals(text, QrCodec.decodeAllRotations(extracted, size, size, 90, reader))
    }
}
