package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class CertManagerModuleTest {
  private val now = Instant.parse("2026-12-08T12:00:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun issuer(name: String, ready: String?, namespace: String? = null, created: String = "2026-01-01T00:00:00Z") =
    json("""{"metadata":{${namespace?.let { """"namespace":"$it",""" }.orEmpty()}"name":"$name","creationTimestamp":"$created"},"status":{"conditions":[${ready?.let { """{"type":"Ready","status":"$it","message":"account not registered"}""" }.orEmpty()}]}}""")

  /** A certificate of the namespace web that was never issued, unless it has an [end]. */
  private fun certificate(name: String, issuer: String, kind: String = "ClusterIssuer", end: String? = null, issuing: String = "DoesNotExist", group: String = "cert-manager.io") =
    json(
      """{"metadata":{"namespace":"web","name":"$name","creationTimestamp":"2026-01-01T00:00:00Z"},"spec":{"issuerRef":{"name":"$issuer","kind":"$kind","group":"$group"}},
      "status":{${end?.let { """"notAfter":"$it",""" }.orEmpty()}"conditions":[{"type":"Ready","status":"False","message":"no secret"},{"type":"Issuing","status":"${if (issuing == "Failed") "False" else "True"}","reason":"$issuing","message":"why"}]}}"""
    )

  private fun problems(certificates: List<JsonObject>, cluster: List<JsonObject> = emptyList(), own: List<JsonObject> = emptyList()): List<AttentionItem.OfModule> =
    CertManagerModule.problems(CertManagerLists(certificates, listOf("Issuer" to own, "ClusterIssuer" to cluster)), now)

  @Test
  fun anIssuerNotReadyIsToldWithWhyItSays() {
    val items = problems(emptyList(), cluster = listOf(issuer("fine", "True"), issuer("acme", "False"), issuer("silent", null), issuer("new", null, created = "2026-12-08T11:59:50Z")))
    assertEquals(listOf("ClusterIssuer" to "acme", "ClusterIssuer" to "silent"), items.map { it.kind to it.name })
    assertEquals("account not registered", items.first().message.en())
    assertEquals(listOf(true, true), items.map { it.failing })
  }

  @Test
  fun itStandsForTheCertificatesThatWaitForIt() {
    val items = problems(listOf(certificate("a", "acme"), certificate("b", "acme"), certificate("other", "fine")), cluster = listOf(issuer("acme", "False"), issuer("fine", "True")))
    assertEquals(listOf("acme" to 2, "other" to 0), items.map { it.name to it.holds })
    assertEquals(listOf(Subject("Certificate", "web", "a"), Subject("Certificate", "web", "b")), items.first().standsFor)
  }

  @Test
  fun aCertificateWithATroubleOfItsOwnKeepsItsItem() {
    val certificates = listOf(certificate("expired", "acme", end = "2026-12-07T12:00:00Z"), certificate("failed", "acme", issuing = "Failed"), certificate("external", "acme", group = "awspca.cert-manager.io"))
    val items = problems(certificates, cluster = listOf(issuer("acme", "False")))
    assertEquals(listOf("acme" to 0, "expired" to 0, "external" to 0, "failed" to 0), items.map { it.name to it.holds })
  }

  @Test
  fun anIssuerIsTheOneOfTheNamespaceOfTheCertificate() {
    val items = problems(listOf(certificate("a", "ca", kind = "Issuer")), own = listOf(issuer("ca", "False", "web"), issuer("ca", "False", "shop")))
    assertEquals(listOf(Triple("Issuer", "shop", 0), Triple("Issuer", "web", 1)), items.map { Triple(it.kind, it.namespace, it.holds) })
  }

  @Test
  fun aChallengeSaysWhyACertificateIsNotIssued() {
    val challenge =
      json("""{"metadata":{"namespace":"web","name":"a-1","creationTimestamp":"2026-12-08T11:00:00Z"},"spec":{"dnsName":"a.example.com","type":"HTTP-01","issuerRef":{"name":"acme"}},"status":{"state":"pending","reason":"connection refused"}}""")
    val waiting = certificate("a", "acme").let { c -> JsonObject(c + ("spec" to json("""{"dnsNames":["a.example.com"],"issuerRef":{"name":"acme","kind":"ClusterIssuer"}}"""))) }
    assertEquals(listOf("a.example.com, HTTP-01: connection refused"), CertManagerModule.problems(CertManagerLists(listOf(waiting), challenges = listOf(challenge)), now).map { it.message.en() })
  }

  /** What is asked of a cluster whose only certificate is [certificate]. */
  private fun asked(certificate: JsonObject): List<String> {
    val server = FakeServer()
    val paths = CopyOnWriteArrayList<String>()
    server.dispatcher = { request ->
      paths += request.url.encodedPath
      MockResponse(body = if (request.url.encodedPath.endsWith("/certificates")) """{"items":[$certificate]}""" else """{"items":[]}""")
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    runBlocking { CertManagerModule.read(kube) { _, _ -> "v1" } }
    return paths
  }

  @Test
  fun challengesAreReadOnlyForACertificateInTrouble() {
    val challenges = "/apis/acme.cert-manager.io/v1/challenges"
    val fine = json("""{"metadata":{"namespace":"web","name":"a"},"status":{"notAfter":"2099-01-01T00:00:00Z","renewalTime":"2098-12-01T00:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""")
    assertEquals(false, challenges in asked(fine))
    assertEquals(true, challenges in asked(certificate("a", "acme")))
  }
}
