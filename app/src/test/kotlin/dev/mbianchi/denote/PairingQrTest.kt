package dev.mbianchi.denote

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.mbianchi.denote.ui.sync.QrDecoder
import dev.mbianchi.denote.ui.sync.isPairingCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingQrTest {
    private val code = "denote-pair:1?h=192.168.1.20,10.0.0.5&p=47653&f=${"A".repeat(43)}&s=${"b".repeat(22)}"

    /** A camera frame with padded rows, as Android delivers them. */
    private fun frame(text: String, width: Int, height: Int, rowStride: Int): ByteArray {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, width, height)
        // The last row of a camera buffer may end right after its pixels.
        return ByteArray(rowStride * (height - 1) + width) { index ->
            val x = index % rowStride
            if (x < width && matrix[x, index / rowStride]) 0 else -1
        }
    }

    @Test
    fun readsAPairingCodeFromAPaddedFrame() {
        val frame = frame(code, width = 640, height = 480, rowStride = 704)
        assertEquals(code, QrDecoder().decode(frame, rowStride = 704, width = 640, height = 480))
    }

    @Test
    fun aFrameWithoutACodeIsIgnoredAndTheNextOneStillReads() {
        val decoder = QrDecoder()
        assertNull(decoder.decode(ByteArray(640 * 480) { -1 }, rowStride = 640, width = 640, height = 480))
        val frame = frame(code, width = 640, height = 480, rowStride = 640)
        assertEquals(code, decoder.decode(frame, rowStride = 640, width = 640, height = 480))
    }

    @Test
    fun onlyDenoteCodesArePairingCodes() {
        assertTrue(isPairingCode(" $code"))
        assertFalse(isPairingCode("https://example.test/menu"))
    }
}
