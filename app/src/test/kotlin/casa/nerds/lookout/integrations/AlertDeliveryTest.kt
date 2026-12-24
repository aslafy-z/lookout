package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.trouble
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertDeliveryTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun rules(vararg rules: String) = KubeClient.json.decodeFromString(RulesReply.serializer(), """{"data":{"groups":[{"name":"g","rules":[${rules.joinToString()}]}]}}""").data.groups

  private fun rule(name: String, since: String, state: String = "firing", duration: Int = 0) =
    """{"name":"$name","type":"alerting","health":"ok","state":"$state","duration":$duration,"alerts":[{"state":"$state","activeAt":"$since"}]}"""

  @Test
  fun whatFiresLongEnoughShouldHaveArrived() {
    fun firing(vararg of: String, engine: IntegrationKind = IntegrationKind.VMALERT) = AlertDelivery.firing(engine, rules(*of), now).alerts.map { it.name }
    assertEquals(listOf("Watchdog"), firing(rule("Watchdog", "2026-12-22T18:20:30.123Z"), rule("Slow", "2026-12-24T09:00:00Z", state = "pending")))
    assertEquals("on its way", emptyList<String>(), firing(rule("Down", "2026-12-24T11:55:00Z")))
    assertEquals("held for 15 min first", emptyList<String>(), firing(rule("Down", "2026-12-24T11:40:00Z", duration = 900)))
    assertEquals(listOf("Down"), firing(rule("Down", "2026-12-24T11:30:00Z", duration = 900)))
    assertEquals("a rule without alerts, as vmalert and Prometheus write one", emptyList<String>(), firing("""{"name":"A","type":"alerting","alerts":null}""", """{"name":"B","type":"alerting"}"""))
    assertEquals("it may send to its own", emptyList<String>(), firing(rule("Watchdog", "2026-12-22T18:20:30Z"), engine = IntegrationKind.MIMIR))
  }

  private fun fires(vararg names: String, cluster: String? = null) = EngineFires("vmalert", names.map { n -> EngineFires.Fired(n, cluster?.let { mapOf("cluster" to it) }.orEmpty()) })

  private fun listed(name: String, elsewhere: String? = null) = AmAlert(labels = mapOf("alertname" to name), elsewhere = elsewhere)

  @Test
  fun alertsThatNeverArrivedAreOneItem() {
    val fired = listOf(fires("Watchdog", "Down"), EngineFires("Prometheus", emptyList()))
    val item = AlertDelivery.lost(fired, listOf(listed("Other")))!!
    assertEquals(AttentionItem.AlertRules("vmalert", 0, 0, null, lost = 2), item)
    assertEquals(Severity.FAIL to Reason.NOT_SENT, item.severity to item.trouble)
    assertNull("one arrived, so the way is open", AlertDelivery.lost(fired, listOf(listed("Watchdog"))))
    assertNull("nothing fires", AlertDelivery.lost(listOf(fires()), emptyList()))
  }

  @Test
  fun theSameAlertOfAnotherClusterDoesNotCount() {
    val theirs = listOf(listed("Watchdog", elsewhere = "staging"))
    assertEquals(1, AlertDelivery.lost(listOf(fires("Watchdog")), theirs)?.lost)
    assertNull("an engine that watches the other cluster too", AlertDelivery.lost(listOf(fires("Watchdog", cluster = "staging")), theirs))
  }

  @Test
  fun anAlertmanagerThatDoesNotAnswerSendsNothing() = runBlocking {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val am = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "alertmanager", 9093))
    val fired = listOf(fires("Watchdog"))
    server.dispatcher = { MockResponse(code = 503, body = """{"kind":"Status","message":"no endpoints available for service"}""") }
    assertEquals(AttentionItem.AlertRules("Alertmanager", 0, 0, "no endpoints available for service", lost = 1), AlertDelivery.check(kube, am, fired))
    server.dispatcher = { MockResponse(code = 403, body = """{"kind":"Status","message":"forbidden"}""") }
    assertNull("a refusal tells nothing of it", AlertDelivery.check(kube, am, fired))
    server.dispatcher = { MockResponse(body = """[{"labels":{"alertname":"Watchdog"},"fingerprint":"a"}]""") }
    assertNull(AlertDelivery.check(kube, am, fired))
    server.dispatcher = { MockResponse(body = "[]") }
    assertEquals(AttentionItem.AlertRules("vmalert", 0, 0, null, lost = 1), AlertDelivery.check(kube, am, fired))
  }
}
