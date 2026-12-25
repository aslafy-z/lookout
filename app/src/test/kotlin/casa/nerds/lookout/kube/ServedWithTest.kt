package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.PageObject
import casa.nerds.lookout.integrations.TraefikPages
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What serves with the certificate of a Secret, on its page. */
class ServedWithTest {
  private val asked = CopyOnWriteArrayList<String>()
  private val served = mutableMapOf<String, String>()
  private val refused = mutableSetOf<String>()

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun read(secret: String, vararg found: Integration): EntryList? {
    val server = FakeServer()
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      if ("authorization.k8s.io" in path) MockResponse(body = """{"status":{"allowed":true}}""")
      else {
        asked += path
        served[path]?.let { MockResponse(body = """{"items":[$it]}""") } ?: (if (path in refused) 403 else 404).let { MockResponse(code = it, body = """{"kind":"Status","code":$it}""") }
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject("", "Secret", "shop", "web-tls", found.toList()) { json(secret) }
    return runBlocking { withTimeout(10_000) { ServedWith.read(kube, of) { group, kind -> KnownVersions.of(group, kind)?.versions?.first() } } }
  }

  private fun ingress(name: String, secret: String) =
    """{"metadata":{"namespace":"shop","name":"$name"},"spec":{"tls":[{"hosts":["shop.example.com","www.example.com"],"secretName":"$secret"}]}}"""

  private fun gateway(name: String, ref: String) =
    """{"metadata":{"namespace":"edge","name":"$name"},"spec":{"listeners":[{"name":"https","hostname":"*.example.com","tls":{"certificateRefs":[$ref]}},{"name":"any","tls":{"certificateRefs":[$ref]}},{"name":"http"}]}}"""

  private val certificate = """{"type":"kubernetes.io/tls","data":{"tls.crt":"","tls.key":""}}"""

  @Test
  fun aCertificateListsWhatServesWithItAndForWhichHosts() {
    served[INGRESSES] = ingress("front", "web-tls") + "," + ingress("back", "other-tls")
    served["/apis/gateway.networking.k8s.io/v1/gateways"] = gateway("main", """{"name":"web-tls","namespace":"shop"}""") + "," + gateway("local", """{"name":"web-tls"}""")
    val list = read(certificate, Integration(IntegrationKind.GATEWAY_API, raw(GatewayPages.GROUP)))!!
    assertEquals("Used by", list.title.en())
    assertEquals(listOf("front" to "Ingress · shop.example.com, www.example.com", "main" to "Gateway · edge · *.example.com, any"), list.entries.map { it.title to it.detail?.en() })
    assertEquals(listOf(Ref("Ingress", "shop", "front"), Ref("Gateway", "edge", "main", GatewayPages.GROUP)), list.entries.map { it.target })
    assertEquals("a certificate in a Secret of no type of its own", 2, read("""{"type":"Opaque","data":{"tls.crt":""}}""", Integration(IntegrationKind.GATEWAY_API, raw(GatewayPages.GROUP)))?.entries?.size)
  }

  @Test
  fun aSecretWithoutACertificateAsksForNoneOfThem() {
    served[INGRESSES] = ingress("front", "web-tls")
    for (secret in listOf("""{"type":"Opaque","data":{"password":""}}""", """{"type":"helm.sh/release.v1","data":{"release":""}}""")) assertNull(read(secret, Integration(IntegrationKind.GATEWAY_API, raw(GatewayPages.GROUP))))
    assertEquals(emptyList<String>(), asked)
    served[INGRESSES] = ""
    assertNull("nothing names it", read(certificate))
  }

  @Test
  fun aKindThatCouldNotBeReadIsToldAndNotTakenForNone() {
    refused += INGRESSES
    refused += "/apis/traefik.io/v1alpha1/namespaces/shop/tlsstores"
    val list = read(certificate, Integration(IntegrationKind.GATEWAY_API, raw(GatewayPages.GROUP)), Integration(IntegrationKind.TRAEFIK, raw(TraefikPages.GROUP)))!!
    assertEquals("the others are not served", listOf("Ingress", "TLSStore"), list.unread)
    assertEquals(emptyList<Entry>(), list.entries)
    served[INGRESSES] = ingress("front", "web-tls")
    assertEquals(listOf("front") to listOf("TLSStore"), read(certificate, Integration(IntegrationKind.TRAEFIK, raw(TraefikPages.GROUP)))!!.let { l -> l.entries.map { it.title } to l.unread })
  }

  private companion object {
    const val INGRESSES = "/apis/networking.k8s.io/v1/namespaces/shop/ingresses"
  }
}
