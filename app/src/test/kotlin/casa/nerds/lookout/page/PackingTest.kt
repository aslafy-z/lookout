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

  private fun packed(text: String) = Base64.getEncoder().encodeToString(gzip(text))

  @Test
  fun aGzipValueGivesTheTextItHolds() {
    assertEquals(Unpacked("global:\n  scrape_interval: 30s\n", whole = true), Packing.gunzip(packed("global:\n  scrape_interval: 30s\n")))
    // As a manifest wraps it: lines in the base64 are not part of it.
    assertEquals("a".repeat(200), Packing.gunzip(packed("a".repeat(200)).chunked(10).joinToString("\n"))?.text)
  }

  @Test
  fun aValueThatUnpacksToTooMuchIsCut() {
    assertEquals(Unpacked("0".repeat(100), whole = false), Packing.gunzip(packed("0".repeat(5_000_000)), most = 100))
    assertEquals(Unpacked("0".repeat(100), whole = true), Packing.gunzip(packed("0".repeat(100)), most = 100))
    // A character of two bytes cut in its middle goes.
    assertEquals(Unpacked("é".repeat(49), whole = false), Packing.gunzip(packed("é".repeat(80)), most = 99))
  }

  @Test
  fun brokenBytesAndBytesThatAreNoTextGiveNothing() {
    val whole = packed("scrape_configs: []".repeat(50))
    assertNull(Packing.gunzip(whole.dropLast(whole.length / 2 / 4 * 4)))
    assertNull(Packing.gunzip(packed("a\u0000b")))
    assertNull(Packing.gunzip("not gzip"))
  }
}
