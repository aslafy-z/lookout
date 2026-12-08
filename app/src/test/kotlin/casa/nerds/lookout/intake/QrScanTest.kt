package casa.nerds.lookout.intake

import casa.nerds.lookout.text.en
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Writes the codes [QrScan] reads, the way `scripts/lookout-qr.sh` does. */
object QrPack {
  fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

  fun id(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(4).joinToString("") { "%02X".format(it) }

  /** The codes of [text], each carrying at most [size] characters of data. */
  fun pack(text: String, size: Int = QrScan.PART_CHARS): List<String> {
    val data = Base45.encode(gzip(text))
    val count = (data.length + size - 1) / size
    val each = (data.length + count - 1) / count
    return data.chunked(each).mapIndexed { i, chunk -> "LOOKOUTQR1:${id(text)}:${i + 1}/$count:$chunk" }
  }

  /** A kubeconfig the size of the one kind or kubeadm writes: a CA, a client certificate and an RSA key, as random bytes. */
  fun certificateKubeconfig(seed: Long = 1): String {
    val random = Random(seed)
    fun pem(label: String, der: Int) =
      Base64.getEncoder().encodeToString(("-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(ByteArray(der).also(random::nextBytes)) + "\n-----END $label-----\n").toByteArray())
    return listOf(
        "apiVersion: v1",
        "clusters:",
        "- cluster:",
        "    certificate-authority-data: ${pem("CERTIFICATE", 780)}",
        "    server: https://127.0.0.1:36931",
        "  name: kind-lookout",
        "contexts:",
        "- context:",
        "    cluster: kind-lookout",
        "    user: kind-lookout",
        "  name: kind-lookout",
        "current-context: kind-lookout",
        "kind: Config",
        "users:",
        "- name: kind-lookout",
        "  user:",
        "    client-certificate-data: ${pem("CERTIFICATE", 800)}",
        "    client-key-data: ${pem("RSA PRIVATE KEY", 1192)}",
      )
      .joinToString("\n", postfix = "\n")
  }

  val tokenKubeconfig =
    listOf(
        "apiVersion: v1",
        "kind: Config",
        "clusters:",
        "- name: lab",
        "  cluster:",
        "    server: https://10.0.0.1:6443",
        "users:",
        "- name: robot",
        "  user:",
        "    token: abc123",
        "contexts:",
        "- name: robot@lab",
        "  context: {cluster: lab, user: robot}",
      )
      .joinToString("\n", postfix = "\n")
}

class QrScanTest {
  private val big = QrPack.certificateKubeconfig()

  private fun QrRead.config() = (this as QrRead.Config).text

  private fun QrRead.refusal() = (this as QrRead.Refused).why.en()

  @Test
  fun aCodeThatHoldsAWholeConfigIsRead() {
    assertEquals(QrPack.tokenKubeconfig, QrScan().read(QrPack.tokenKubeconfig).config())
    val talosconfig = "context: lab\ncontexts:\n  lab:\n    endpoints: [10.0.0.2]\n"
    assertEquals(talosconfig, QrScan().read(talosconfig).config())
  }

  @Test
  fun aCodeThatHoldsSomethingElseIsRefused() {
    assertEquals("This code holds no kubeconfig, talosconfig or AWS config.", QrScan().read("https://example.com").refusal())
    assertEquals("This code holds no kubeconfig, talosconfig or AWS config.", QrScan().read("").refusal())
  }

  @Test
  fun aKubeconfigWithCertificatesDoesNotFitOneCodeAndTakesThree() {
    // The fixture has the size of the kind kubeconfig: 5601 bytes, 3822 once compressed.
    assertTrue("${big.length}", big.length in 5400..5800)
    assertTrue(big.length > QrScan.CODE_BYTES)
    assertTrue(QrPack.gzip(big).size > QrScan.CODE_BYTES)
    val codes = QrPack.pack(big)
    assertEquals(3, codes.size)
    assertTrue(codes.all { it.length <= QrScan.CODE_CHARS })
    // Squeezed into the largest codes there are, it still takes two.
    assertEquals(2, QrPack.pack(big, QrScan.CODE_CHARS - 32).size)
    // One with a token fits a single code as it is.
    assertTrue(QrPack.tokenKubeconfig.length < QrScan.CODE_BYTES)
  }

  @Test
  fun theCodesOfAFileAreReadInAnyOrder() {
    val codes = QrPack.pack(big)
    val scan = QrScan()
    assertEquals(QrRead.Partial(listOf(3), 3), scan.read(codes[2]))
    assertEquals(QrRead.Partial(listOf(1, 3), 3), scan.read(codes[0]))
    // The same code seen again changes nothing.
    assertEquals(QrRead.Partial(listOf(1, 3), 3), scan.read(codes[0]))
    assertEquals(big, scan.read(codes[1]).config())
  }

  @Test
  fun aFileInOnePackedCodeIsRead() {
    val codes = QrPack.pack(QrPack.tokenKubeconfig)
    assertEquals(1, codes.size)
    assertEquals(QrPack.tokenKubeconfig, QrScan().read(codes[0]).config())
  }

  @Test
  fun aCodeOfAnotherFileIsRefusedAndWhatWasReadStays() {
    val codes = QrPack.pack(big)
    val other = QrPack.pack(QrPack.certificateKubeconfig(seed = 2))
    val scan = QrScan()
    scan.read(codes[0])
    assertEquals("This code belongs to another file.", scan.read(other[1]).refusal())
    scan.read(codes[1])
    assertEquals(big, scan.read(codes[2]).config())
  }

  @Test
  fun aCodeWithABrokenHeaderIsRefused() {
    val scan = QrScan()
    for (code in listOf("LOOKOUTQR1:", "LOOKOUTQR1:ABCD1234:1/2", "LOOKOUTQR1:ABCD1234:0/2:AA", "LOOKOUTQR1:ABCD1234:3/2:AA", "LOOKOUTQR1:ABCD1234:x/2:AA", "LOOKOUTQR1:ABCD1234:1/999:AA", "LOOKOUTQR1:ABCD1234:1/2:")) {
      assertEquals(code, "Lookout cannot read this code.", scan.read(code).refusal())
    }
    // A later version of the format is told apart from a code of something else.
    assertEquals("Lookout cannot read this code.", scan.read("LOOKOUTQR2:whatever").refusal())
  }

  @Test
  fun codesThatDoNotMakeTheirFileAreRefusedAndScannedAgain() {
    val codes = QrPack.pack(big)
    val damaged = codes[1].dropLast(6) + "AAAAAA"
    val scan = QrScan()
    scan.read(codes[0])
    scan.read(damaged)
    assertEquals("These codes do not make a file. Scan them again.", scan.read(codes[2]).refusal())
    // It starts over: the good codes then give the file.
    scan.read(codes[0])
    scan.read(codes[1])
    assertEquals(big, scan.read(codes[2]).config())
  }

  @Test
  fun aFileThatDoesNotMatchItsIdIsRefused() {
    val codes = QrPack.pack(QrPack.tokenKubeconfig).map { it.replaceFirst(QrPack.id(QrPack.tokenKubeconfig), "00000000") }
    assertEquals("These codes do not make a file. Scan them again.", QrScan().read(codes[0]).refusal())
  }

  @Test
  fun aPackedFileThatIsNoConfigIsRefused() {
    assertEquals("This code holds no kubeconfig, talosconfig or AWS config.", QrScan().read(QrPack.pack("hello world\n")[0]).refusal())
  }

  @Test
  fun anAwsConfigIsReadFromItsCodes() {
    val aws = "[profile dev]\nsso_session = example\nsso_account_id = 123456789012\nsso_role_name = ReadOnly\n\n[sso-session example]\nsso_start_url = https://example.awsapps.com/start\nsso_region = eu-west-1\n"
    assertEquals(aws, QrScan().read(QrPack.pack(aws)[0]).config())
  }

  @Test
  fun aFileThatUnpacksTooLargeIsRefused() {
    val bomb = "kind: Config\n" + "a".repeat(QrScan.MAX_BYTES)
    val scan = QrScan()
    val reads = QrPack.pack(bomb).map(scan::read)
    assertEquals("These codes do not make a file. Scan them again.", reads.last().refusal())
  }

  @Test
  fun whatWasReadIsNeverPrinted() {
    val scan = QrScan()
    val printed = scan.read(QrPack.tokenKubeconfig).toString() + scan.toString() + scan.read(QrPack.pack(big)[0]).toString()
    assertFalse(printed, "abc123" in printed || "LOOKOUTQR1" in printed)
  }
}
