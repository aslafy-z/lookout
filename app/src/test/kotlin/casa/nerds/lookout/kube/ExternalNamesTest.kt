package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the name of an ExternalName Service leads. */
class ExternalNamesTest {
  private val server = FakeServer()

  /** What is said of [name] in a cluster that has the Service web of the namespace media alone, and refuses to show those of vault. */
  private suspend fun told(name: String): Triple<Ref?, String?, PageHealth?> {
    server.dispatcher = { r ->
      when {
        r.target == "/api/v1/namespaces/media/services/web" -> MockResponse(body = "{}")
        "/namespaces/vault/" in r.target -> MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""")
      }
    }
    val service = Json.parseToJsonElement("""{"spec":{"type":"ExternalName","externalName":"$name"}}""").jsonObject
    return ExternalNames.read(KubeClient(server.url("").toString().trimEnd('/'), server.client), service).let { Triple(it.service, it.problem?.en(), it.health) }
  }

  @Test
  fun aNameOfAnotherServiceOfTheClusterLeadsToIt() = runTest {
    val web = Ref("Service", "media", "web")
    for (name in listOf("web.media.svc", "web.media.svc.cluster.local", "web.media.svc.cluster.local.", "web.media.svc.lab.test"))
      assertEquals(name, Triple(web, null, null), told(name))
    assertEquals("one that may not be read is not told as missing", Triple(Ref("Service", "vault", "keys"), null, null), told("keys.vault.svc"))
  }

  @Test
  fun aServiceTheClusterDoesNotHaveIsTold() = runTest {
    assertEquals(Triple(null, "There is no Service api in media: nothing answers by this name.", PageHealth.FAIL), told("api.media.svc.cluster.local"))
    assertEquals("the domain may be that of another cluster", Triple(null, null, null), told("api.media.svc.other.test"))
  }

  @Test
  fun aNameOutsideTheClusterIsNotAskedFor() = runTest {
    assertEquals(Triple(null, null, null), told("db.example.com"))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun anAddressInPlaceOfANameIsTold() = runTest {
    assertEquals(Triple(null, "An address in place of a name: the cluster's DNS answers nothing for this Service.", PageHealth.WARN), told("192.0.2.7"))
  }
}
