package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The warnings the API server sends with the answer to a change. */
class WriteWarningsTest {
  private val server = FakeServer()
  private val security = """299 - "would violate PodSecurity \"restricted:latest\": runAsNonRoot != true (container \"web\" must set it)""""
  private val old = """299 - "apps/v1beta1 Deployment is deprecated""""

  /** What the check of [action] says when the API server answers a change with [warnings]. */
  private suspend fun check(action: WriteAction, vararg warnings: String, dryRun: Boolean = true): String? {
    val headers = Headers.headersOf(*warnings.flatMap { listOf("Warning", it) }.toTypedArray())
    server.dispatcher = { r -> if (r.method == "GET") MockResponse(body = """{"items":[]}""") else MockResponse(headers = headers, body = "{}") }
    return KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(action, dryRun).caution?.en()
  }

  private val create =
    WriteAction.Create(
      "/apis/apps/v1/namespaces/shop/deployments",
      "shop",
      "web",
      "Deployment",
      KubeClient.json.decodeFromString(JsonObject.serializer(), """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop"}}"""),
    )

  private val restart = WriteAction.Restart("StatefulSet", "shop", "web")

  @Test
  fun theWordsOfAHeaderAreReadWithoutTheirEscapes() {
    assertEquals(listOf("would violate PodSecurity \"restricted:latest\": runAsNonRoot != true (container \"web\" must set it)"), WriteWarnings.of(listOf(security)))
    assertEquals("a proxy may join them", listOf("a, b", "c"), WriteWarnings.of(listOf("""299 - "a, b", 299 - "c" "Tue, 15 Dec 2026 08:12:31 GMT"""")))
    assertEquals(emptyList<String>(), WriteWarnings.of(listOf("not one")))
  }

  @Test
  fun theCheckOfACreationSaysWhatTheServerWarnsOf() = runTest {
    assertEquals(
      "The API server warns: would violate PodSecurity \"restricted:latest\": runAsNonRoot != true (container \"web\" must set it)\nThe API server warns: apps/v1beta1 Deployment is deprecated",
      check(create, security, old, old),
    )
    assertNull(check(create))
    assertNull("said by the check already", check(create, old, dryRun = false))
  }

  /** The pods of a restart may do what those that run may: the warning would come back at each one. */
  @Test
  fun aRestartLeavesOutWhatIsSaidOfItsPods() = runTest {
    assertNull(check(restart, security))
    assertEquals("The API server warns: apps/v1beta1 Deployment is deprecated", check(restart, security, old))
  }
}
