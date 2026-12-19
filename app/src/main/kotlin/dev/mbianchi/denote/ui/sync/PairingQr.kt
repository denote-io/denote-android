package dev.mbianchi.denote.ui.sync

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

private const val PAIRING_PREFIX = "denote-pair:"

fun isPairingCode(text: String) = text.trim().startsWith(PAIRING_PREFIX)

/** Reads a QR code from the brightness plane of a camera frame. Not thread-safe. */
class QrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)

    /** [luminance] holds [height] rows that start [rowStride] bytes apart. */
    fun decode(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            // Most frames hold no readable code.
            null
        }
    }
}
