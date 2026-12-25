package casa.nerds.lookout.kube

import javax.net.ssl.SSLPeerUnverifiedException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** An API server whose certificate names `kubernetes` only, reached at an address it does not name. */
class KubeTlsServerNameTest {
  private val ca = HeldCertificate.Builder().certificateAuthority(0).build()
  private val certificate = HeldCertificate.Builder().signedBy(ca).commonName("kube-apiserver").addSubjectAlternativeName("kubernetes").addSubjectAlternativeName("10.96.0.1").build()
  private val server = MockWebServer()

  @Before
  fun start() {
    server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
    server.start()
  }

  @After fun stop() = server.close()

  private fun context(tlsServerName: String? = null, insecure: Boolean = false) =
    ResolvedContext("lab", "https://127.0.0.1:${server.port}", caPem = ca.certificatePem(), insecureSkipTlsVerify = insecure, namespace = null, auth = Auth.Token("t"), tlsServerName = tlsServerName)

  private fun get(context: ResolvedContext) = KubeTls.client(context).newCall(Request.Builder().url(context.server + "/version").build()).execute().use { it.code }

  @Test
  fun theHostOfTheServerIsCheckedWithoutTheField() {
    assertNull(KubeTls.serverVerifier(context()))
    assertThrows(SSLPeerUnverifiedException::class.java) { get(context()) }
  }

  @Test
  fun theCertificateIsCheckedAgainstTheNameAndTheNameIsAskedFor() {
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("kubernetes")))
    val request = server.takeRequest()
    assertEquals(listOf("kubernetes"), request.handshakeServerNames)
    // The request itself still names the address of `server:`.
    assertEquals("127.0.0.1", request.url.host)
  }

  @Test
  fun atAnAddressGivenTheCertificateMayNameTheKubeconfigs() {
    val here = "https://127.0.0.1:${server.port}"
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context().copy(server = "https://kubernetes:6443").movedTo(here)))
    // An address has no name to ask for: the one of the kubeconfig is.
    assertEquals(listOf("kubernetes"), server.takeRequest().handshakeServerNames)
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context().copy(server = "https://10.96.0.1:6443").movedTo(here)))
    assertEquals(emptyList<String>(), server.takeRequest().handshakeServerNames)
    assertThrows(SSLPeerUnverifiedException::class.java) { get(context().copy(server = "https://elsewhere:6443").movedTo(here)) }
    // `tls-server-name` is the one name checked, wherever the server is.
    assertThrows(SSLPeerUnverifiedException::class.java) { get(context("elsewhere").copy(server = "https://kubernetes:6443").movedTo(here)) }
  }

  @Test
  fun aNameTheCertificateLacksFails() {
    assertThrows(SSLPeerUnverifiedException::class.java) { get(context("kubernetes.default")) }
  }

  @Test
  fun anIpAddressIsCheckedAndNotAskedFor() {
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("10.96.0.1")))
    assertEquals(emptyList<String>(), server.takeRequest().handshakeServerNames)
    assertThrows(SSLPeerUnverifiedException::class.java) { get(context("10.96.0.2")) }
  }

  @Test
  fun withoutVerificationTheNameIsStillAskedFor() {
    assertNotNull(KubeTls.serverVerifier(context("elsewhere", insecure = true)))
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context("elsewhere", insecure = true)))
    assertEquals(listOf("elsewhere"), server.takeRequest().handshakeServerNames)
  }
}
