package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonitoringRefusalsTest {
  private val now = Instant.parse("2026-12-25T04:00:00Z")
  private val error = "invalid expression for rule Down: unexpected end of input"

  private fun obj(kind: String, status: String, generation: Int = 3, created: String = "2026-12-01T00:00:00Z"): JsonObject =
    Json.parseToJsonElement("""{"kind":"$kind","metadata":{"namespace":"mon","name":"web","generation":$generation,"creationTimestamp":"$created"},"spec":{"groups":[]},"status":$status}""").jsonObject

  /** What a server of the VictoriaMetrics operator v0.76 answers on an object it picks. */
  private fun applied(server: String, ok: Boolean, seen: Int = 3, at: String = "2026-12-25T03:10:00Z") =
    """{"type":"$server.victoriametrics.com/Applied","lastUpdateTime":"$at","status":"${if (ok) "True" else "False"}","reason":"ConfigParsedAndApplied","observedGeneration":$seen${if (ok) "" else ""","message":"$error""""}}"""

  /** The same of the Prometheus operator v0.96. */
  private fun bound(resource: String, name: String, ok: Boolean, seen: Int = 3) =
    """{"group":"monitoring.coreos.com","resource":"$resource","name":"$name","namespace":"mon","conditions":[{"type":"Accepted","status":"${if (ok) "True" else "False"}","observedGeneration":$seen${if (ok) "" else ""","reason":"InvalidConfiguration","message":"$error""""}}]}"""

  private fun said(o: JsonObject, kind: String) = MonitoringRefusals.problem(o, kind, now)?.en()

  @Test
  fun theClockIsAhead() {
    println("CLOCK " + Instant.now())
    assertEquals("the day these tests see", "", Instant.now().toString())
  }

  @Test
  fun aRuleNoServerTookSaysThatItDoesNotRunAndWhy() {
    val vm = obj("VMRule", """{"updateStatus":"operational","reason":"$error","conditions":[${applied("main.mon.vmalert", ok = false)}]}""")
    assertEquals("None of its rules runs. vmalert main refused it: $error", said(vm, "VMRule"))
    assertEquals(said(vm, "VMRule"), MetricsPages.rules(vm, now).en().problem)
    val prometheus = obj("PrometheusRule", """{"bindings":[${bound("prometheuses", "k8s", ok = false)}]}""")
    assertEquals("None of its rules runs. Prometheus k8s refused it: $error", said(prometheus, "PrometheusRule"))
    assertEquals("None of its routes is used. Alertmanager main refused it: $error", said(obj("AlertmanagerConfig", """{"bindings":[${bound("alertmanagers", "main", ok = false)}]}"""), "AlertmanagerConfig"))
  }

  @Test
  fun oneThatRunsSomewhereIsOnlySaidToBeRefusedByTheOther() {
    val vm = obj("VMRule", """{"conditions":[${applied("a.b.mon.vmalert", ok = false)},${applied("main.mon.vmalert", ok = true)}]}""")
    assertEquals("vmalert a.b refused it: $error", said(vm, "VMRule"))
    assertEquals(emptyList<Any>(), problems(refused = listOf(ScrapeObjects(Monitoring.VM, "VMRule", listOf(vm)))))
  }

  @Test
  fun anObjectTakenOrNotReadYetSaysNothing() {
    assertNull(said(obj("VMRule", """{"conditions":[${applied("main.mon.vmalert", ok = true)}]}"""), "VMRule"))
    assertNull(said(obj("PrometheusRule", """{"bindings":[${bound("prometheuses", "k8s", ok = true)}]}"""), "PrometheusRule"))
    assertNull("an operator that writes no status", said(obj("ServiceMonitor", "{}"), "ServiceMonitor"))
    assertNull("it answers to the version before", said(obj("VMRule", """{"conditions":[${applied("main.mon.vmalert", ok = false, seen = 2)}]}"""), "VMRule"))
    assertNull(said(obj("PrometheusRule", """{"bindings":[${bound("prometheuses", "k8s", ok = false, seen = 2)}]}"""), "PrometheusRule"))
  }

  @Test
  fun theAnswerOfADeletedServerIsLeftOut() {
    val before = "2026-12-24T22:30:00Z"
    val gone = applied("old.mon.vmalert", ok = false, at = before)
    assertNull(said(obj("VMRule", """{"updateStatus":"failed","reason":"$error","conditions":[$gone]}"""), "VMRule"))
    assertNull(said(obj("VMRule", """{"conditions":[$gone,${applied("main.mon.vmalert", ok = true)}]}"""), "VMRule"))
    val took = applied("old.mon.vmalert", ok = true, at = before)
    assertEquals("None of its rules runs. vmalert main refused it: $error", said(obj("VMRule", """{"conditions":[$took,${applied("main.mon.vmalert", ok = false)}]}"""), "VMRule"))
  }

  @Test
  fun anOperatorBeforeTheConditionsTellsItInItsStatusAlone() {
    assertEquals("None of its rules runs. $error", said(obj("VMRule", """{"status":"failed","lastSyncError":"$error"}"""), "VMRule"))
    assertNull(said(obj("VMRule", """{"status":"operational"}"""), "VMRule"))
  }

  @Test
  fun aFailureOfTheVersionBeforeSaysNothingOfThisOne() {
    val old = applied("main.mon.vmalert", ok = false, seen = 2)
    assertNull(said(obj("VMRule", """{"observedGeneration":2,"updateStatus":"failed","reason":"$error","conditions":[$old]}"""), "VMRule"))
    assertEquals("the operator could not read the change", "None of its rules runs. cannot parse", said(obj("VMRule", """{"observedGeneration":3,"updateStatus":"failed","reason":"cannot parse","conditions":[$old]}"""), "VMRule"))
    val gone = applied("old.mon.vmalert", ok = false, seen = 2)
    assertNull("summed up from the answer to it", said(obj("VMRule", """{"observedGeneration":3,"updateStatus":"failed","reason":"$error","conditions":[$gone,${applied("main.mon.vmalert", ok = true)}]}"""), "VMRule"))
  }

  @Test
  fun aRuleANewOperatorNoLongerReadsIsRefusedThoughItsServersTookItBefore() {
    fun of(at: String) = obj("VMRule", """{"observedGeneration":3,"updateStatus":"failed","reason":"$error","conditions":[${applied("main.mon.vmalert", ok = true, at = at)}]}""")
    listOf("2026-12-25T03:10:00Z", "2026-12-24T10:00:00Z").forEach { assertEquals("None of its rules runs. $error", said(of(it), "VMRule")) }
  }

  @Test
  fun aSpecTheOperatorCannotReadIsRefusedForAll() {
    assertEquals("Nothing of it is scraped. cannot parse", said(obj("VMServiceScrape", """{"updateStatus":"failed","reason":"cannot parse"}"""), "VMServiceScrape"))
    assertEquals("Nothing of it is scraped. The operator failed to apply it.", said(obj("VMServiceScrape", """{"updateStatus":"failed"}"""), "VMServiceScrape"))
  }

  private fun problems(scrapes: List<ScrapeObjects> = emptyList(), refused: List<ScrapeObjects> = emptyList()) =
    ScrapeModule.problems(ScrapeLists(scrapes, ScrapeReport(emptyList(), emptyList()), emptyMap(), refused), now)

  @Test
  fun nowListsWhatNoServerTookOnceForBothOperators() {
    val rule = """{"conditions":[${applied("main.mon.vmalert", ok = false)}]}"""
    val items =
      problems(
        scrapes = listOf(ScrapeObjects(Monitoring.VM, "VMServiceScrape", listOf(obj("VMServiceScrape", """{"conditions":[${applied("main.mon.vmagent", ok = false)}]}""")))),
        refused =
          listOf(
            ScrapeObjects(Monitoring.PROMETHEUS, "PrometheusRule", listOf(obj("PrometheusRule", """{"bindings":[${bound("prometheuses", "k8s", ok = false)}]}"""))),
            ScrapeObjects(Monitoring.VM, "VMRule", listOf(obj("VMRule", rule))),
            ScrapeObjects(Monitoring.VM, "VMAlertmanagerConfig", listOf(obj("VMAlertmanagerConfig", rule, created = "2026-12-25T03:58:00Z"))),
          ),
      )
    assertEquals(setOf("VMServiceScrape", "PrometheusRule"), items.map { it.kind }.toSet())
    assertEquals(setOf(Reason.REFUSED to false), items.map { it.trouble to it.failing }.toSet())
    assertEquals("Nothing of it is scraped. vmagent main refused it: $error", items.first { it.kind == "VMServiceScrape" }.message.en())
  }
}
