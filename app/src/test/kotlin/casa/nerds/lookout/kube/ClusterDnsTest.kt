package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClusterDnsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** A slice of the DNS Service with one endpoint per entry of [conditions], last changed at [changed]. */
  private fun slice(vararg conditions: String, changed: String? = "2026-12-24T11:40:00Z"): String {
    val annotations = changed?.let { """{"endpoints.kubernetes.io/last-change-trigger-time":"$it"}""" } ?: "{}"
    val endpoints = conditions.withIndex().joinToString(",") { (i, c) -> """{"addresses":["10.244.0.$i"],"conditions":$c}""" }
    return """{"metadata":{"name":"kube-dns-x","annotations":$annotations},"endpoints":[$endpoints]}"""
  }

  private fun down(vararg slices: String) = ClusterDns.down(slices.map { Json.parseToJsonElement(it).jsonObject }, now)

  private val out = """{"ready":false,"serving":false,"terminating":false}"""

  @Test
  fun aDnsWithNoReadyEndpointIsTold() {
    assertEquals(AttentionItem.NoDns("2026-12-24T11:40:00Z"), down(slice(out, out)))
    // Two address families: the DNS is down since the last of them went.
    assertEquals(AttentionItem.NoDns("2026-12-24T11:50:00Z"), down(slice(out), slice(out, changed = "2026-12-24T11:50:00Z")))
  }

  @Test
  fun aDnsScaledToNothingIsToldWithoutATime() {
    assertEquals(AttentionItem.NoDns(null), down(slice(changed = null)))
    assertEquals(AttentionItem.NoDns(null), down("""{"metadata":{"name":"kube-dns-x"},"endpoints":null}"""))
  }

  @Test
  fun oneThatAnswersOrMayBeRestartingOrIsNotThereIsNot() {
    assertNull(down(slice(out, """{"ready":true}""")))
    assertNull(down(slice(out, "{}")))
    assertNull(down(slice("""{"ready":false,"serving":true,"terminating":true}""")))
    assertNull(down(slice(out, changed = "2026-12-24T11:59:00Z")))
    assertNull(down())
  }

  @Test
  fun itIsReadFromTheServiceAndSilentWhereItMayNotBe() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    var answer = MockResponse(body = """{"items":[${slice(out)}]}""")
    server.dispatcher = { r ->
      if (r.url.encodedPath == "/apis/discovery.k8s.io/v1/namespaces/kube-system/endpointslices" && r.url.queryParameter("labelSelector") == "kubernetes.io/service-name=kube-dns") answer
      else throw AssertionError("unexpected ${r.target}")
    }
    assertEquals(listOf(AttentionItem.NoDns("2026-12-24T11:40:00Z")), ClusterDns.read(kube, now))
    answer = MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
    assertEquals(emptyList<AttentionItem.NoDns>(), ClusterDns.read(kube, now))
    answer = MockResponse(code = 500, body = """{"kind":"Status","code":500}""")
    assertEquals(500, runCatching { ClusterDns.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }

  @Test
  fun itComesBeforeWhatItTookDown() {
    val dns = AttentionItem.NoDns("2026-12-24T11:40:00Z")
    val job = AttentionItem.FailedJob("shop", "migrate", "2026-12-24T11:45:00Z")
    val cordoned = AttentionItem.NodeCordoned("worker-1", "2026-12-24T09:00:00Z")
    assertEquals(listOf(dns, job, cordoned), Attention.listed(listOf(job, cordoned), listOf(dns)))
    assertEquals(ObjectKey("Service", "kube-system", "kube-dns"), dns.target(null))
  }
}
