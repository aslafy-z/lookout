package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an Ingress says of the certificates it serves and of its class. */
class IngressPagesTest {
  private val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
  private val server = FakeServer()
  private val answers = mutableMapOf<String, MockResponse>()

  init {
    server.dispatcher = { request -> answers[request.url.encodedPath] ?: MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""") }
  }

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun secretPath(name: String) = "/api/v1/namespaces/media/secrets/$name"

  /** The TLS Secret [name], whose certificate of 90 days has [left] and is made for [names]. */
  private fun secret(name: String, left: Duration, vararg names: String) {
    val end = now.plus(left)
    val certificate = HeldCertificate.Builder().commonName("x").validityInterval(end.minus(Duration.ofDays(90)).toEpochMilli(), end.toEpochMilli())
    names.forEach(certificate::addSubjectAlternativeName)
    val pem = Base64.getEncoder().encodeToString(certificate.build().certificatePem().toByteArray())
    answers[secretPath(name)] = MockResponse(body = """{"type":"kubernetes.io/tls","data":{"tls.crt":"$pem","tls.key":"c2VjcmV0"}}""")
  }

  private fun ingress(tls: String, more: String = "", status: String = """{"loadBalancer":{"ingress":[{"ip":"192.0.2.7"}]}}""") =
    json("""{"metadata":{"namespace":"media","name":"web"},"spec":{$more"tls":[$tls]},"status":$status}""")

  private fun page(obj: JsonObject) = runBlocking {
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    IngressPages.page(obj, IngressPages.related(kube, obj) { _, _ -> "v1" }, now)
  }

  private fun KindPage.certificates() = lists.single().entries.map { Triple(it.title, it.detail?.en(), it.ok) }

  private val days = Duration.ofHours(12)

  @Test
  fun eachHostSaysWhenItsCertificateEndsAndOpensItsSecret() {
    secret("lab", days.plusDays(40), "tv.lab", "*.apps.lab")
    val page = page(ingress("""{"hosts":["tv.lab","a.apps.lab","*.apps.lab"],"secretName":"lab"},{"hosts":["plain.lab"]}"""))
    assertEquals(
      listOf(Triple("tv.lab", "ends in 40 d", true), Triple("a.apps.lab", "ends in 40 d", true), Triple("*.apps.lab", "ends in 40 d", true), Triple("plain.lab", "the certificate of the controller", null)),
      page.certificates(),
    )
    assertEquals(listOf(Ref("Secret", "media", "lab"), null), page.lists.single().entries.map { it.target }.distinct())
    assertNull(page.headline)
    assertTrue("its certificates are listed", page.stats.isEmpty() && page.en().rows.none { it.first == "TLS" })
  }

  @Test
  fun aCertificateAClientRefusesLeadsThePage() {
    secret("over", days.plusDays(2).negated(), "tv.lab")
    secret("other", days.plusDays(40), "old.lab", "*.lab")
    secret("fine", days.plusDays(40), "ok.lab")
    answers[secretPath("bare")] = MockResponse(body = """{"data":{"token":"eA=="}}""")
    val page =
      page(ingress("""{"hosts":["ok.lab"],"secretName":"fine"},{"hosts":["tv.lab"],"secretName":"over"},{"hosts":["a.b.lab"],"secretName":"other"},{"hosts":["c.lab"],"secretName":"gone"},{"secretName":"bare"}"""))
    assertEquals(
      listOf("ends in 40 d" to true, "ended 2 d ago" to false, "made for old.lab, *.lab" to false, "no Secret gone" to false, "no certificate in the Secret bare" to false),
      page.certificates().map { it.second to it.third },
    )
    assertEquals("Certificate of tv.lab: ended 2 d ago", page.headline?.en())
    assertEquals("another host is well served", PageHealth.WARN, page.health)
    assertEquals(Stat("1/5", "TLS", warn = true), page.en().stats.last())
    val only = page(ingress("""{"hosts":["tv.lab"],"secretName":"over"}"""))
    assertEquals(PageHealth.FAIL, only.health)
    assertTrue("the headline says it of the only one", only.stats.isEmpty())
  }

  @Test
  fun aCertificateInItsLastDaysAsksForALook() {
    secret("soon", days.plusDays(5), "tv.lab")
    val page = page(ingress("""{"hosts":["tv.lab"],"secretName":"soon"}"""))
    assertEquals(PageHealth.WARN to "Certificate of tv.lab: ends in 5 d", page.health to page.headline?.en())
    assertTrue(page.lists.single().entries.single().look)
  }

  @Test
  fun aSecretThatCannotBeReadIsNoTrouble() {
    answers[secretPath("lab")] = MockResponse(code = 403, body = """{"kind":"Status","code":403}""")
    answers[secretPath("slow")] = MockResponse(code = 500, body = "{}")
    val page = page(ingress("""{"hosts":["tv.lab"],"secretName":"lab"},{"hosts":["b.lab"],"secretName":"slow"}"""))
    assertEquals(listOf(Triple("tv.lab", "Secret not readable with these credentials", null), Triple("b.lab", null, null)), page.certificates())
    assertNull(page.health)
  }

  @Test
  fun anIngressLeadsToItsClassOrSaysThatThereIsNone() {
    val named = """"ingressClassName":"nginx","""
    answers["/apis/networking.k8s.io/v1/ingressclasses/nginx"] = MockResponse(body = """{"metadata":{"name":"nginx"}}""")
    val there = page(ingress("", named, status = "{}"))
    assertEquals(listOf("class" to Ref("IngressClass", null, "nginx", "networking.k8s.io")), there.en().links)
    assertNull("no address alone stays calm", there.health)
    answers.clear()
    val none = page(ingress("", named, status = "{}"))
    assertEquals("No class nginx in this cluster" to PageHealth.FAIL, none.headline?.en() to none.health)
    assertTrue(none.links.isEmpty())
    val served = page(ingress("", named))
    assertNull("a controller took it by the name alone", served.health)
    assertEquals("nginx · not in this cluster", served.en().rows.first { it.first == "Class" }.second)
  }

  @Test
  fun aWildcardStandsForOneLabel() {
    fun covers(name: String, host: String) = ServedCertificate(listOf(name), CertificateEnd(0, Duration.ZERO)).covers(host)
    assertTrue(covers("*.apps.lab", "TV.apps.lab"))
    assertFalse(covers("*.apps.lab", "a.b.apps.lab"))
    assertFalse(covers("*.apps.lab", "apps.lab"))
    assertFalse("one label, not two", covers("*.lab", "*.apps.lab"))
    assertTrue("the one name served under a wildcard host", covers("tv.apps.lab", "*.apps.lab"))
    assertTrue(covers("*.apps.lab", "*.apps.lab"))
  }
}
