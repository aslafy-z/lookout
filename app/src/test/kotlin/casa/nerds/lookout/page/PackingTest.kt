package casa.nerds.lookout.page

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackingTest {
  private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

  @Test
  fun aHelmReleaseIsGzipWrittenAsBase64() {
    // Helm keeps a release as base64 of gzip, then the Secret base64-encodes that text again.
    val release = Base64.getEncoder().encodeToString(gzip("""{"name":"cilium"}"""))
    assertEquals(Packing("gzip", base64 = true), Packing.of(release.toByteArray(), release))
  }

  @Test
  fun compressedBytesAreToldByTheirMagicNumber() {
    assertEquals(Packing("gzip", base64 = false), Packing.of(gzip("a"), null))
    assertEquals("zstd", Packing.of(byteArrayOf(0x28, 0xb5.toByte(), 0x2f, 0xfd.toByte(), 0)))
    assertEquals("xz", Packing.ofBase64(Base64.getEncoder().encodeToString(byteArrayOf(0xfd.toByte(), 0x37, 0x7a, 0x58, 0x5a, 0x00, 1))))
    assertEquals("zip", Packing.ofBase64(Base64.getEncoder().encodeToString("PK\u0003\u0004rest".toByteArray())))
  }

  @Test
  fun textAndShortValuesAreNotPacked() {
    assertNull(Packing.of("hello world".toByteArray(), "hello world"))
    assertNull(Packing.ofBase64("H4s"))
    assertNull(Packing.ofBase64("not base64 at all!"))
    assertNull(Packing.of(ByteArray(0), ""))
  }
}
