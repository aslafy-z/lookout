package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import java.io.StringWriter
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.util.Base64
import java.util.Date
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The client keys a talosconfig may hold, against a server that asks for the certificate as apid does. */
class TalosKeyTest {
  private val server = MockWebServer()
  private val bc = BouncyCastleProvider()

  @After fun stop() = server.close()

  /** A key of [algorithm] and its certificate, signed by [issuer] with [signature], or by itself. */
  private fun issued(name: String, algorithm: String, bits: Int?, signature: String, issuer: HeldCertificate? = null): HeldCertificate {
    val pair = KeyPairGenerator.getInstance(algorithm, bc).apply { if (bits != null) initialize(bits) }.generateKeyPair()
    val now = System.currentTimeMillis()
    val builder =
      JcaX509v3CertificateBuilder(X500Name(if (issuer == null) "CN=$name" else "CN=talos"), BigInteger.valueOf(name.length.toLong()), Date(now - 60_000), Date(now + 3_600_000), X500Name("CN=$name"), pair.public)
    if (issuer == null) {
      builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
    } else {
      builder.addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.iPAddress, "127.0.0.1")))
    }
    val signed = builder.build(JcaContentSignerBuilder(signature).setProvider(bc).build((issuer?.keyPair ?: pair).private))
    return HeldCertificate(pair, JcaX509CertificateConverter().getCertificate(signed))
  }

  private fun labelled(label: String, der: ByteArray) = "-----BEGIN $label-----\n${Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der)}\n-----END $label-----\n"

  /** SEC1, as Go's `x509.MarshalECPrivateKey` writes it. */
  private fun sec1(key: PrivateKey): String = StringWriter().also { out -> JcaPEMWriter(out).use { it.writeObject(key) } }.toString()

  /** A call to a server whose certificate, and the client's, come from one authority: all three keys of [algorithm]. */
  private suspend fun signsIn(algorithm: String, bits: Int?, signature: String, pem: (KeyPair) -> String) {
    val ca = issued("talos", algorithm, bits, signature)
    val apid = issued("apid", algorithm, bits, signature, ca)
    val admin = issued("admin", algorithm, bits, signature, ca)
    server.useHttps(HandshakeCertificates.Builder().heldCertificate(apid).addTrustedCertificate(ca.certificate).build().sslSocketFactory())
    server.requireClientAuth()
    server.start()
    server.enqueue(MockResponse.Builder().chunkedBody(Buffer().write(Grpc.frame(byteArrayOf(7))), 1024).trailers(Headers.headersOf("grpc-status", "0")).build())
    val context = ResolvedTalosContext("lab", listOf("127.0.0.1:${server.port}"), emptyList(), ca.certificatePem(), admin.certificatePem(), pem(admin.keyPair))
    assertArrayEquals(byteArrayOf(7), TalosClient.grpc(context).unary("machine.MachineService/Version", byteArrayOf()))
    assertEquals(admin.certificate, server.takeRequest().handshake?.peerCertificates?.first())
  }

  @Test
  fun anEd25519KeySignsIn() = runTest {
    signsIn("Ed25519", null, "Ed25519") { labelled("ED25519 PRIVATE KEY", it.private.encoded) }
  }

  @Test
  fun anEcKeySignsIn() = runTest {
    signsIn("EC", 384, "SHA384withECDSA") { pair -> sec1(pair.private).also { assertTrue(it, it.startsWith("-----BEGIN EC PRIVATE KEY-----")) } }
  }

  @Test
  fun aPostQuantumKeyIsNamed() {
    val key = PrivateKeyInfo(AlgorithmIdentifier(NISTObjectIdentifiers.id_ml_dsa_65), DEROctetString(ByteArray(32)))
    val refused = assertThrows(TalosconfigException::class.java) { TalosClient.parseTalosKey(labelled("PRIVATE KEY", key.encoded)) }
    assertEquals(txt(R.string.talosconfig_key_post_quantum), refused.what)
  }

  @Test
  fun whatIsNoPrivateKeyIsRefused() {
    val held = HeldCertificate.Builder().build()
    val refused = assertThrows(TalosconfigException::class.java) { TalosClient.parseTalosKey(held.certificatePem()) }
    assertEquals(txt(R.string.talosconfig_key_format), refused.what)
    assertNotNull(TalosClient.parseTalosKey(held.privateKeyPkcs8Pem()))
  }
}
