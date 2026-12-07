package casa.nerds.lookout.intake

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** A code drawn to a PNG and read back the way a camera frame is: from its gray levels. */
class QrFrameTest {
  private fun png(text: String, file: File) {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 4))
    val scale = 4
    val image = BufferedImage(matrix.width * scale, matrix.height * scale, BufferedImage.TYPE_BYTE_GRAY)
    for (y in 0 until image.height) for (x in 0 until image.width) image.setRGB(x, y, if (matrix[x / scale, y / scale]) 0x000000 else 0xFFFFFF)
    ImageIO.write(image, "png", file)
  }

  private fun read(file: File): List<String> {
    val image = ImageIO.read(file)
    val gray =
      ByteArray(image.width * image.height) { i ->
        val rgb = image.getRGB(i % image.width, i / image.width)
        (((rgb shr 16 and 0xFF) * 299 + (rgb shr 8 and 0xFF) * 587 + (rgb and 0xFF) * 114) / 1000).toByte()
      }
    return QrFrame.decode(gray, image.width, image.height)
  }

  private fun tempDir(): File = Files.createTempDirectory("lookout-qr").toFile().apply { deleteOnExit() }

  @Test
  fun aKubeconfigDrawnAsCodesIsReadBackFromThePictures() {
    val text = QrPack.certificateKubeconfig()
    val dir = tempDir()
    val scan = QrScan()
    val reads =
      QrPack.pack(text).mapIndexed { i, code ->
        val file = File(dir, "$i.png").apply { deleteOnExit() }
        png(code, file)
        scan.read(read(file).single())
      }
    assertEquals(text, (reads.last() as QrRead.Config).text)
  }

  @Test
  fun aPlainCodeIsReadBackFromItsPicture() {
    val file = File(tempDir(), "plain.png").apply { deleteOnExit() }
    png(QrPack.tokenKubeconfig, file)
    assertEquals(QrPack.tokenKubeconfig, (QrScan().read(read(file).single()) as QrRead.Config).text)
  }

  @Test
  fun aFrameWithoutACodeGivesNothing() {
    assertEquals(emptyList<String>(), QrFrame.decode(ByteArray(320 * 240) { 0x7F }, 320, 240))
  }

  /** The codes `scripts/lookout-qr.sh` draws are the ones the app reads; skipped where qrencode is not installed. */
  @Test
  fun theCodesOfTheQrScriptAreRead() {
    val script = listOf("scripts/lookout-qr.sh", "../scripts/lookout-qr.sh").map(::File).first { it.exists() }
    assumeTrue(runCatching { ProcessBuilder("qrencode", "--version").redirectErrorStream(true).start().waitFor() == 0 }.getOrDefault(false))
    val dir = tempDir()
    for ((name, text) in listOf("cert" to QrPack.certificateKubeconfig(), "token" to QrPack.tokenKubeconfig)) {
      val source = File(dir, "$name.yaml").apply { writeText(text); deleteOnExit() }
      val out = File(dir, name)
      val run = ProcessBuilder(script.absolutePath, "-o", out.path, source.path).redirectErrorStream(true).start()
      val said = run.inputStream.bufferedReader().readText()
      assertEquals(said, 0, run.waitFor())
      val scan = QrScan()
      val pictures = out.listFiles { f -> f.name.endsWith(".png") }!!.sortedBy { it.name }.onEach { it.deleteOnExit() }
      val reads = pictures.map { scan.read(read(it).single()) }
      assertEquals(text, (reads.last() as QrRead.Config).text)
    }
  }
}
