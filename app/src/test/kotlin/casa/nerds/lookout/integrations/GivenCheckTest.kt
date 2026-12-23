package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Run on the real clock: the check has a time limit, which a virtual clock would reach while the read is on its thread. */
class GivenCheckTest {
  private val server = FakeServer()

  private suspend fun check(kind: IntegrationKind, code: Int, body: String, headers: Map<String, String> = emptyMap()): String? {
    server.enqueue(MockResponse(code = code, body = body))
    val asked = Integration(kind, raw("given"), ServiceRef("monitoring", "store", 9090), "/x", headers)
    return GivenCheck.of(KubeClient(server.url("").toString().trimEnd('/'), server.client), asked, Instant.parse("2026-12-23T12:00:00Z"))?.en()
  }

  private fun status(code: Int, message: String) = """{"kind":"Status","code":$code,"message":"$message"}"""

  @Test
  fun eachKindIsAskedWhatOnlyItAnswers() = runBlocking<Unit> {
    val proxy = "/api/v1/namespaces/monitoring/services/store:9090/proxy/x"
    val ok = """{"status":"success","data":{}}"""
    for (kind in listOf(IntegrationKind.PROMETHEUS, IntegrationKind.VICTORIA_METRICS, IntegrationKind.MIMIR)) {
      assertNull(check(kind, 200, ok, mapOf("X-Scope-OrgID" to "team")))
      val request = server.takeRequest()
      assertEquals("$proxy/api/v1/query?query=1", request.target)
      assertEquals("team", request.headers["X-Scope-OrgID"])
    }
    assertNull(check(IntegrationKind.LOKI, 200, ok))
    assertEquals("$proxy/loki/api/v1/labels", server.takeRequest().target)
    assertNull(check(IntegrationKind.VICTORIA_LOGS, 200, """{"values":[]}"""))
    assertEquals("$proxy/select/logsql/field_names?query=*&start=2026-12-23T11%3A55%3A00Z", server.takeRequest().target)
    assertNull(check(IntegrationKind.ALERTMANAGER, 200, """{"cluster":{"status":"ready"},"versionInfo":{"version":"0.28.1"}}"""))
    assertEquals("$proxy/api/v2/status", server.takeRequest().target)
  }

  @Test
  fun whatAnsweredInItsPlaceIsTold() = runBlocking<Unit> {
    val page = "A web page answered, not Prometheus: a login, or another path."
    assertEquals(page, check(IntegrationKind.PROMETHEUS, 200, "\n<!doctype html><html></html>"))
    assertEquals(page, check(IntegrationKind.PROMETHEUS, 302, ""))
    assertEquals("Something answers there, but not as Prometheus does: check the port and the path.", check(IntegrationKind.PROMETHEUS, 200, "ok"))
    assertEquals("No Prometheus at this path (HTTP 404): check the port and the path.", check(IntegrationKind.PROMETHEUS, 404, "404 page not found"))
    assertEquals("Prometheus asks for a login Lookout does not have (HTTP 401).", check(IntegrationKind.PROMETHEUS, 401, "Unauthorized"))
  }

  @Test
  fun aServiceThatIsNotThereIsNotOneThatRefuses() = runBlocking<Unit> {
    val absent = "The cluster has no Service store in monitoring with port 9090."
    assertEquals(absent, check(IntegrationKind.PROMETHEUS, 404, status(404, "services \\\"store\\\" not found")))
    assertEquals(absent, check(IntegrationKind.PROMETHEUS, 503, status(503, "no service port 9090 found for service \\\"store\\\"")))
    assertEquals("Prometheus has no running pod (its Service has no endpoints).", check(IntegrationKind.PROMETHEUS, 503, status(503, "no endpoints available for service \\\"store\\\"")))
  }
}
