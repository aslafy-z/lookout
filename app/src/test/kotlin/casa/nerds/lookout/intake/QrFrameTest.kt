package casa.nerds.lookout.intake

import casa.nerds.lookout.cloud.aws.AwsConfig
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

  /**
   * Turns what `scripts/lookout-qr.sh` prints for one code (half blocks, a light module drawn, two rows
   * of modules a line) back into gray levels and reads it the way a camera frame is.
   */
  private fun readText(lines: List<String>): List<String> {
    val scale = 4
    val width = lines.maxOf { it.length } * scale
    val height = lines.size * 2 * scale
    val gray = ByteArray(width * height)
    for ((row, text) in lines.withIndex()) for ((col, c) in text.withIndex()) {
      val top = c == '█' || c == '▀'
      val bottom = c == '█' || c == '▄'
      for (dy in 0 until 2 * scale) for (dx in 0 until scale) {
        val light = if (dy < scale) top else bottom
        gray[(row * 2 * scale + dy) * width + col * scale + dx] = (if (light) 0xFF else 0x00).toByte()
      }
    }
    return QrFrame.decode(gray, width, height)
  }

  /** The codes `scripts/lookout-qr.sh` draws are the ones the app reads; skipped where bash is not there. */
  @Test
  fun theCodesOfTheQrScriptAreRead() {
    val script = listOf("scripts/lookout-qr.sh", "../scripts/lookout-qr.sh").map(::File).first { it.exists() }
    assumeTrue(File("/bin/bash").exists())
    val dir = tempDir()
    for ((name, text) in listOf("cert" to QrPack.certificateKubeconfig(), "token" to QrPack.tokenKubeconfig)) {
      val source = File(dir, "$name.yaml").apply { writeText(text); deleteOnExit() }
      val run = ProcessBuilder("/bin/bash", script.absolutePath, source.path).start()
      val said = run.inputStream.bufferedReader().readText()
      assertEquals(run.errorStream.bufferedReader().readText(), 0, run.waitFor())
      val codes =
        said.replace(Regex("\u001B\\[[0-9;]*m"), "").lines().fold(mutableListOf<MutableList<String>>()) { codes, line ->
          if (line.startsWith("Code ")) codes.add(mutableListOf()) else if (line.isNotEmpty()) codes.last().add(line)
          codes
        }
      val scan = QrScan()
      val reads = codes.map { scan.read(readText(it).single()) }
      assertEquals(text, (reads.last() as QrRead.Config).text)
    }
  }

  /**
   * The AWS entries of the script, run in a home of made-up files: `-w` leaves out the keys a
   * config file holds, `-W` adds the credentials file after its mark.
   */
  @Test
  fun theScriptSendsTheAwsConfig() {
    val script = listOf("scripts/lookout-qr.sh", "../scripts/lookout-qr.sh").map(::File).first { it.exists() }
    assumeTrue(File("/bin/bash").exists())
    val home = tempDir()
    val aws = File(home, ".aws").apply { mkdirs() }
    val config = javaClass.getResource("/aws/config")!!.readText() + "[profile inline]\nAWS_Secret_Access_Key = inline-secret\naws_access_key_id: AKIDINLINE\nregion = eu-west-1\n"
    val credentials = javaClass.getResource("/aws/credentials")!!.readText()
    File(aws, "config").writeText(config)
    File(aws, "credentials").writeText(credentials)
    fun send(flag: String): String {
      val run = ProcessBuilder("/bin/bash", script.absolutePath, flag).apply {
        environment()["HOME"] = home.path
        environment().remove("AWS_CONFIG_FILE")
        environment().remove("AWS_SHARED_CREDENTIALS_FILE")
      }.start()
      val said = run.inputStream.bufferedReader().readText()
      assertEquals(run.errorStream.bufferedReader().readText(), 0, run.waitFor())
      val code = said.replace(Regex("\u001B\\[[0-9;]*m"), "").lines().filter { it.isNotEmpty() && !it.startsWith("Code ") }
      return (QrScan().read(readText(code).single()) as QrRead.Config).text
    }
    assertEquals(config.replace("AWS_Secret_Access_Key = inline-secret\naws_access_key_id: AKIDINLINE\n", ""), send("-w"))
    assertEquals(config + "\n" + AwsConfig.CREDENTIALS_MARK + "\n" + credentials, send("-W"))
    assertEquals(listOf("default", "keys", "inline"), AwsConfig.parse(send("-W")).config.withKeys)
  }
}
