package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.testing.FakeServer
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerCertificatesTest {
  private val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
  private val ca = HeldCertificate.Builder().certificateAuthority(0).build()

  /** A certificate of the server that lasts [life] and has [left] to go. */
  private fun certificate(life: Duration, left: Duration): HeldCertificate =
    HeldCertificate.Builder().signedBy(ca).commonName("kube-apiserver").addSubjectAlternativeName("127.0.0.1").validityInterval((now + left - life).toEpochMilli(), (now + left).toEpochMilli()).build()

  private fun told(life: Duration, left: Duration, at: Instant = now) = ServerCertificates.told(ServedCertificate.of(certificate(life, left).certificatePem()), at)

  @Test
  fun aCertificateIsToldInItsLastTwoWeeksAmberThenRed() {
    val year = Duration.ofDays(365)
    val soon = told(year, Duration.ofDays(9)).single()
    assertEquals(AttentionItem.ServerCertificate((now + Duration.ofDays(9)).epochSecond, ended = false), soon)
    assertEquals(Severity.WARN, soon.severity)
    assertEquals(ClusterKey("lab"), soon.target("lab"))
    val over = told(year, Duration.ofDays(9), now + Duration.ofDays(10)).single()
    assertEquals(Severity.FAIL, over.severity)
    assertEquals(emptyList<AttentionItem>(), told(year, Duration.ofDays(15)))
  }

  @Test
  fun aShortLivedOneIsToldOnceLateForItsRenewal() {
    val day = Duration.ofHours(24)
    assertEquals(emptyList<AttentionItem>(), told(day, Duration.ofHours(8)))
    assertEquals(1, told(day, Duration.ofHours(5)).size)
  }

  @Test
  fun itIsReadFromTheConnectionWhateverTheAnswer() {
    val certificate = certificate(Duration.ofDays(365), Duration.ofDays(5))
    MockWebServer().use { server ->
      server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
      server.start()
      val context = ResolvedContext("lab", "https://127.0.0.1:${server.port}", caPem = ca.certificatePem(), insecureSkipTlsVerify = false, namespace = null, auth = Auth.Token("t"))
      val kube = KubeClient(context.server, KubeTls.client(context))
      server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}"""))
      assertEquals(listOf(AttentionItem.ServerCertificate((now + Duration.ofDays(5)).epochSecond, ended = false)), runBlocking { ServerCertificates.read(kube, now) })
    }
  }

  @Test
  fun aServerWithoutTlsTellsNothing() {
    val server = FakeServer()
    server.dispatcher = { MockResponse(body = "{}") }
    assertEquals(emptyList<AttentionItem>(), runBlocking { ServerCertificates.read(KubeClient(server.url("").toString().trimEnd('/'), server.client), now) })
  }
}
