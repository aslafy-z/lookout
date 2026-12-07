package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** A cluster's authorized cluster endpoint whose certificate does not match what Rancher wrote in the context. */
class KubeTlsRancherTest {
  private val clusterCa = HeldCertificate.Builder().certificateAuthority(0).commonName("rke2-server-ca").build()
  private val otherCa = HeldCertificate.Builder().certificateAuthority(0).commonName("load-balancer-ca").build()
  private val server = MockWebServer()

  private fun serve(ca: HeldCertificate, name: String = "127.0.0.1") {
    val certificate = HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName(name).build()
    server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
    server.start()
  }

  @After fun stop() = server.close()

  private fun context(route: RancherRoute?) =
    ResolvedContext("downstream-cp-1", "https://127.0.0.1:${server.port}", caPem = clusterCa.certificatePem(), insecureSkipTlsVerify = false, namespace = null, auth = Auth.Token("t"), rancher = route)

  private fun get(context: ResolvedContext) = KubeTls.client(context).newCall(Request.Builder().url(context.server + "/version").build()).execute().use { it.code }

  private val ace = RancherRoute.Direct("rancher.example.com", "c-m-abcd1234")

  @Test
  fun theEndpointServedWithTheClusterCaAnswers() {
    serve(clusterCa)
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(context(ace)))
  }

  @Test
  fun anotherCaNamesTheEndpoint() {
    serve(otherCa)
    val error = assertThrows(IOException::class.java) { get(context(ace)) }
    assertTrue(error.en(), error.en().startsWith("The certificate of 127.0.0.1 does not match the CA Rancher wrote for the cluster's authorized cluster endpoint (ACE): "))
    assertTrue(error.en(), error.en().endsWith(". Use the context through Rancher, or download the kubeconfig again once the endpoint's CA is set in Rancher."))
  }

  @Test
  fun aNameTheCertificateLacksNamesTheEndpoint() {
    serve(clusterCa, name = "edge.k8s.example.com")
    val error = assertThrows(IOException::class.java) { get(context(ace)) }
    assertTrue(error.en(), "authorized cluster endpoint (ACE)" in error.en())
  }

  @Test
  fun outsideRancherTheFailureIsLeftAsItCame() {
    serve(otherCa)
    assertThrows(SSLHandshakeException::class.java) { get(context(null)) }
    assertThrows(SSLHandshakeException::class.java) { get(context(RancherRoute.ThroughRancher("rancher.example.com", "c-m-abcd1234"))) }
  }
}
