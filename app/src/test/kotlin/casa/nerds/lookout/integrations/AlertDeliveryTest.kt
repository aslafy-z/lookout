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

  private val am = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "alertmanager", 9093))

  private fun slices(vararg pods: Pair<String, String>) =
    """{"items":[{"ports":[{"name":"mesh","port":9094},{"name":"http","port":9093}],"endpoints":[${pods.joinToString { (name, ip) -> """{"addresses":["$ip"],"conditions":{"ready":true},"targetRef":{"kind":"Pod","name":"$name"}}""" }}]}]}"""

  private fun sends(vararg to: String) = """{"data":{"notifiers":[{"kind":"static","targets":[${to.joinToString { """{"address":"$it","lastError":""}""" }}]}]}}"""

  private val watchdog = """[{"labels":{"alertname":"Watchdog"},"fingerprint":"a"}]"""

  /** A cluster where Watchdog fires in vmalert, sent to the one pod of Alertmanager, which lists nothing: each of [answers] is that of the first path that holds its key, a number for an error. */
  private fun found(vararg answers: Pair<String, String>, engine: IntegrationKind = IntegrationKind.VMALERT, onRequest: (String) -> Unit = {}): AlertDelivery.Unsent? = runBlocking {
    val server = FakeServer()
    val all =
      answers.toList() +
        listOf(
          "/services/alertmanager:9093/proxy/api/v2/alerts" to "[]",
          "/proxy/api/v2/status" to """{"uptime":"2026-12-20T09:00:00.123Z"}""",
          "service-name%3Dalertmanager" to slices("alertmanager-0" to "10.0.0.7"),
          "/services/vmalert:8080/proxy/api/v1/notifiers" to sends("http://alertmanager-0.alertmanager.monitoring.svc.cluster.local.:9093/api/v2/alerts"),
        )
    server.dispatcher = { asked ->
      onRequest(asked.target)
      val answer = all.firstOrNull { (path, _) -> path in asked.target }?.second ?: "404"
      answer.toIntOrNull()?.let { MockResponse(code = it, body = """{"kind":"Status","message":"no endpoints available for service"}""") } ?: MockResponse(body = answer)
    }
    val rules = Integration(engine, raw(""), ServiceRef("monitoring", "vmalert", 8080))
    AlertDelivery.check(KubeClient(server.url("").toString().trimEnd('/'), server.client), am, mapOf(rules to fires("Watchdog")), now)
  }

  @Test
  fun anAlertThatArrivedTakesOneRead() {
    val asked = mutableListOf<String>()
    assertNull(found("/api/v2/alerts" to watchdog, onRequest = { asked += it }))
    assertEquals(1, asked.size)
  }

  @Test
  fun anAlertmanagerThatListsNothingIsToldAtOnce() {
    val unsent = AlertDelivery.Unsent(AttentionItem.AlertRules("vmalert", 0, 0, null, lost = 1), sure = true)
    assertEquals(unsent, found())
    assertNull("it started a minute ago", found("/api/v2/status" to """{"uptime":"2026-12-24T11:59:00Z"}"""))
    assertNull("a refusal tells nothing", found("/api/v2/alerts" to "403"))
    assertNull("nor does a sign-in page", found("/api/v2/alerts" to "<html>Sign in</html>"))
  }

  @Test
  fun anEngineThatSendsElsewhereTellsNothing() {
    val notifiers = "/api/v1/notifiers"
    assertNull("a central Alertmanager", found(notifiers to sends("https://alerts.example.com/api/v2/alerts")))
    assertNull("one of another namespace", found(notifiers to sends("http://alertmanager.central.svc:9093/api/v2/alerts"), "/namespaces/central/" to slices("alertmanager-0" to "10.0.1.9")))
    assertNull("told to send nowhere", found(notifiers to """{"data":{"notifiers":[]}}"""))
    assertNull("too old to tell", found(notifiers to "404"))
    assertEquals("another Service of the same pods", 1, found(notifiers to sends("http://am-operated:9093/api/v2/alerts"), "service-name%3Dam-operated" to slices("alertmanager-0" to "10.0.0.7"))?.item?.lost)
  }

  @Test
  fun aPrometheusTellsTheAddressesItFound() {
    fun lost(urls: String, config: String = ""): Int? =
      found("/services/vmalert:8080/proxy/api/v1/alertmanagers" to """{"data":{"activeAlertmanagers":[$urls]}}""", "/api/v1/status/config" to """{"data":{"yaml":"global: {}\n$config"}}""", engine = IntegrationKind.PROMETHEUS)?.item?.lost
    assertEquals(1, lost("""{"url":"http://10.0.0.7:9093/api/v2/alerts"}"""))
    assertNull(lost("""{"url":"http://10.9.9.9:9093/api/v2/alerts"}"""))
    assertEquals("it looks for one and finds none", 1, lost("", config = "alerting:\\n  alertmanagers:\\n  - scheme: http\\n"))
    assertNull("its rules feed charts only", lost(""))
  }

  @Test
  fun eachReplicaIsAsked() {
    val two = "service-name%3Dalertmanager" to slices("alertmanager-0" to "10.0.0.7", "alertmanager-1" to "10.0.0.8")
    val first = "/pods/alertmanager-0:9093/proxy/api/v2/alerts" to "[]"
    assertNull("the other one has it", found(two, first, "/pods/alertmanager-1:9093/proxy/api/v2/alerts" to watchdog))
    assertEquals(1, found(two, first, "/pods/alertmanager-1:9093/proxy/api/v2/alerts" to "[]")?.item?.lost)
  }

  @Test
  fun oneThatDoesNotAnswerIsToldWhenItLasts() {
    val down = found("/api/v2/alerts" to "503", "service-name%3Dalertmanager" to """{"items":[]}""")
    val item = AttentionItem.AlertRules("Alertmanager", 0, 0, "no endpoints available for service", lost = 1, down = true)
    assertEquals(AlertDelivery.Unsent(item, sure = false), down)
    val doubts = AlertDelivery.Doubts()
    assertNull("its pod may move", doubts.told(down, now))
    assertNull(doubts.told(down, now.plusSeconds(60)))
    assertEquals(item, doubts.told(down, now.plusSeconds(300)))
    assertNull(doubts.told(null, now.plusSeconds(600)))
    assertNull("it answered in between", doubts.told(down, now.plusSeconds(900)))
    assertEquals("a list is sure of itself", item, doubts.told(AlertDelivery.Unsent(item, sure = true), now))
  }
}
