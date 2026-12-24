package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class StuckAutoscalersTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun condition(type: String, status: String, reason: String, message: String, since: String) =
    """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$since"}"""

  private fun hpa(name: String, vararg conditions: String) = """{"metadata":{"name":"$name","namespace":"shop"},"spec":{"maxReplicas":5},"status":{"conditions":[${conditions.joinToString()}]}}"""

  private fun of(vararg hpas: String) = StuckAutoscalers.of(hpas.map { Json.parseToJsonElement(it).jsonObject }, now)

  private val works = condition("AbleToScale", "True", "ReadyForNewScale", "recommended size matches current size", "2026-12-20T10:00:00Z")
  private val blind = hpa("web", works, condition("ScalingActive", "False", "FailedGetResourceMetric", "no metrics returned", "2026-12-24T10:00:00Z"))

  @Test
  fun anAutoscalerThatDoesNotReadItsMetricsIsListed() {
    val item = of(blind).single()
    assertEquals(AttentionItem.StuckAutoscaler("shop", "web", unread = true, "2026-12-24T10:00:00Z", "FailedGetResourceMetric: no metrics returned"), item)
    assertEquals(Severity.WARN, item.severity)
    assertEquals(Reason.UNREAD, item.trouble)
  }

  @Test
  fun anAutoscalerThatDoesNotFindItsWorkloadIsListedFirstWhenItIsTheOldest() {
    val lost = hpa("api", condition("AbleToScale", "False", "FailedGetScale", "deployments.apps \\\"api\\\" not found", "2026-12-23T10:00:00Z"))
    val items = of(blind, lost)
    assertEquals(listOf("api" to false, "web" to true), items.map { it.name to it.unread })
    assertEquals("FailedGetScale: deployments.apps \"api\" not found", items.first().message)
    assertEquals(Reason.CANNOT_SCALE, items.first().trouble)
  }

  @Test
  fun oneThatWorksOrIsOffOrJustStartedIsNot() {
    val scales = hpa("a", works, condition("ScalingActive", "True", "ValidMetricFound", "ok", "2026-12-20T10:00:00Z"), condition("ScalingLimited", "True", "TooManyReplicas", "at most 5", "2026-12-20T10:00:00Z"))
    val off = hpa("b", works, condition("ScalingActive", "False", "ScalingDisabled", "scaling is disabled since the replica count is zero", "2026-12-20T10:00:00Z"))
    val fresh = hpa("c", works, condition("ScalingActive", "False", "FailedGetResourceMetric", "no metrics returned", "2026-12-24T11:55:00Z"))
    assertEquals(emptyList<AttentionItem.StuckAutoscaler>(), of(scales, off, fresh, """{"metadata":{"name":"new","namespace":"shop"}}"""))
  }

  @Test
  fun aClusterThatRefusesOrHasNoSuchListTellsNothingAndAFailureIsOne() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    var answer = MockResponse(body = """{"items":[$blind]}""")
    server.dispatcher = { r ->
      when (r.url.encodedPath) {
        "/apis/authorization.k8s.io/v1/selfsubjectaccessreviews" -> MockResponse(body = """{"status":{"allowed":true}}""")
        "/apis/autoscaling/v2/horizontalpodautoscalers" -> answer
        else -> throw AssertionError("unexpected ${r.target}")
      }
    }
    assertEquals(listOf("web"), StuckAutoscalers.read(kube, now).map { it.name })
    answer = MockResponse(code = 500, body = """{"kind":"Status","code":500}""")
    assertEquals(500, runCatching { StuckAutoscalers.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
    answer = MockResponse(code = 404, body = "404 page not found")
    assertEquals(emptyList<AttentionItem.StuckAutoscaler>(), StuckAutoscalers.read(kube, now))
    answer = MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
    assertEquals(emptyList<AttentionItem.StuckAutoscaler>(), StuckAutoscalers.read(kube, now))
  }
}
