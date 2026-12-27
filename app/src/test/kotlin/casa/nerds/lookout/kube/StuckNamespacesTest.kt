package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class StuckNamespacesTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun namespace(name: String, asked: String?, vararg conditions: String): String =
    """{"metadata":{"name":"$name"${asked?.let { ""","deletionTimestamp":"$it"""" }.orEmpty()}},"status":{"phase":"${if (asked == null) "Active" else "Terminating"}","conditions":[${conditions.joinToString()}]}}"""

  private fun condition(type: String, status: String, message: String) = """{"type":"$type","status":"$status","message":"$message"}"""

  private val old = namespace("old-shop", "2026-12-24T10:00:00Z", condition("NamespaceContentRemaining", "True", "1 challenge is left"), condition("NamespaceDeletionContentFailure", "False", "All content deleted"), condition("NamespaceFinalizersRemaining", "True", "1 finalizer is left"))

  @Test
  fun aNamespaceWhoseDeletionDoesNotEndIsListedWithWhatHoldsIt() {
    val stuck = StuckNamespaces.of(listOf(old, namespace("shop", null), namespace("just-asked", "2026-12-24T11:55:00Z")).map { Json.parseToJsonElement(it).jsonObject }, now)
    assertEquals(listOf(AttentionItem.StuckNamespace("old-shop", "2026-12-24T10:00:00Z", NamespaceHold(said = listOf("1 challenge is left", "1 finalizer is left")))), stuck)
  }

  @Test
  fun theLongestStandsFirst() {
    val stuck = StuckNamespaces.of(listOf(namespace("b", "2026-12-24T11:00:00Z"), namespace("a", "2026-12-23T11:00:00Z")).map { Json.parseToJsonElement(it).jsonObject }, now)
    assertEquals(listOf("a" to NamespaceHold(), "b" to NamespaceHold()), stuck.map { it.name to it.hold })
  }

  @Test
  fun onlyTheNamespacesBeingDeletedAreAskedFor() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    var answer = MockResponse(body = """{"items":[$old]}""")
    server.dispatcher = { r -> if (r.url.encodedPath == "/api/v1/namespaces" && r.url.queryParameter("fieldSelector") == "status.phase=Terminating") answer else throw AssertionError("unexpected ${r.target}") }
    assertEquals(listOf("old-shop"), StuckNamespaces.read(kube, now).map { it.name })
    answer = MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
    assertEquals(emptyList<AttentionItem.StuckNamespace>(), StuckNamespaces.read(kube, now))
    answer = MockResponse(code = 500, body = """{"kind":"Status","code":500}""")
    assertEquals(500, runCatching { StuckNamespaces.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }
}
