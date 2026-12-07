package casa.nerds.lookout.intake

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader

/** Finds the QR codes in one picture. */
object QrFrame {
  private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")

  /**
   * The text of each code in a picture of [width] by [height] gray levels, [gray], row after
   * row; none when it shows no code that reads. The reader of several codes is the one used
   * for a single code too: a large code holds shapes that look like its corner marks, and this
   * reader tries the other candidates where the reader of one code gives up.
   */
  fun decode(gray: ByteArray, width: Int, height: Int): List<String> =
    try {
      QRCodeMultiReader().decodeMultiple(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(gray, width, height, 0, 0, width, height, false))), hints).map { it.text }
    } catch (_: ReaderException) {
      emptyList()
    }
}
