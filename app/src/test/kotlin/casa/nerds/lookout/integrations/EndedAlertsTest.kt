package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EndedAlertsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** What the store answers of one alert that fired [from] to [to], for [minutes] in all. */
  private fun told(from: String, to: String, minutes: Int, vararg labels: Pair<String, String>): List<Series> {
    val all = mapOf("alertname" to "KubePodNotReady", "alertstate" to "firing", "severity" to "warning", *labels)
    fun edge(name: String, value: Double) = Series(all + (EndedAlerts.EDGE to name), listOf(Point(now.minusSeconds(300), 1.0), Point(now, value)))
    return listOf(edge(EndedAlerts.FROM, Instant.parse(from).epochSecond.toDouble()), edge(EndedAlerts.TO, Instant.parse(to).epochSecond.toDouble()), edge(EndedAlerts.MINUTES, minutes.toDouble()))
  }

  private val night = told("2026-12-24T03:12:00Z", "2026-12-24T03:40:00Z", 29, "namespace" to "shop", "pod" to "web-1")

  private fun span(alert: AmAlert) = EndedAlerts.span(alert, now, ZoneOffset.UTC)?.en()

  @Test
  fun anAlertThatIsOverHasItsStartItsEndAndItsLabels() {
    val alert = EndedAlerts.of(night, now).single()
    assertEquals("2026-12-24T03:12:00Z", alert.startsAt)
    assertEquals(AlertEnd(Instant.parse("2026-12-24T03:40:00Z"), Duration.ofMinutes(28), before = false), alert.ended)
    assertEquals(setOf("alertname", "severity", "namespace", "pod"), alert.labels.keys)
    assertTrue(EndedAlerts.isOne(alert.fingerprint))
    assertEquals(AlertState.ENDED, AlertGroups.stateOf(alert))
    assertFalse("it counts nowhere", alert.counted || alert.critical || alert.firing)
    assertEquals("03:12–03:40 · 28 min", span(alert))
  }

  @Test
  fun oneThatStillFiresIsNoneOfThem() {
    assertEquals(emptyList<AmAlert>(), EndedAlerts.of(told("2026-12-24T03:12:00Z", "2026-12-24T11:58:00Z", 500), now))
    val ended = EndedAlerts.of(night, now)
    fun active(vararg labels: Pair<String, String>) = AmAlert(mapOf("alertname" to "KubePodNotReady", *labels), fingerprint = "a")
    assertEquals("it came back, and Alertmanager adds a label", emptyList<AmAlert>(), EndedAlerts.over(ended, listOf(active("pod" to "web-1", "namespace" to "shop", "cluster" to "lab"))))
    assertEquals(ended, EndedAlerts.over(ended, listOf(active("pod" to "web-2", "namespace" to "shop"))))
    val abroad = active("pod" to "web-1", "namespace" to "shop", "cluster" to "b").copy(elsewhere = "b")
    assertEquals("the same one fires on another cluster", ended, EndedAlerts.over(ended, listOf(abroad)))
    fun watchdog(to: String) = EndedAlerts.of(told("2026-12-23T12:00:30Z", to, 900, "alertname" to "Watchdog", "severity" to "none"), now)
    assertEquals("the rules stopped with it", emptyList<AmAlert>(), EndedAlerts.over(ended + watchdog("2026-12-24T03:41:00Z"), emptyList()))
    assertEquals("they stopped later", ended, EndedAlerts.over(ended + watchdog("2026-12-24T10:00:00Z"), emptyList()))
    assertEquals("fires by design", emptyList<AmAlert>(), EndedAlerts.over(EndedAlerts.of(told("2026-12-24T03:12:00Z", "2026-12-24T03:40:00Z", 29, "severity" to "none"), now), emptyList()))
  }

  @Test
  fun oneThatCameBackSaysHowLongInAll() {
    assertEquals("23 Dec 22:00 – 24 Dec 03:00 · 40 min in all", span(EndedAlerts.of(told("2026-12-23T22:00:00Z", "2026-12-24T03:00:00Z", 40), now).single()))
    assertEquals("until 03:00 · > 14 h", span(EndedAlerts.of(told("2026-12-23T12:00:30Z", "2026-12-24T03:00:00Z", 900), now).single()))
    assertNull(span(AmAlert(startsAt = "2026-12-24T03:00:00Z")))
  }

  @Test
  fun whatTwoPrometheusWroteOfOneAlertIsOne() {
    val a = told("2026-12-24T03:12:00Z", "2026-12-24T03:40:00Z", 29, "prometheus_replica" to "k8s-0")
    val b = told("2026-12-24T03:11:00Z", "2026-12-24T03:39:00Z", 29, "prometheus_replica" to "k8s-1")
    assertEquals("03:11–03:40 · 29 min", span(EndedAlerts.of(a + b, now).single()))
  }

  @Test
  fun theLastToEndComesFirstAndLabelsTellThemApart() {
    fun disk(device: String, to: String) = told("2026-12-24T01:00:00Z", to, 60, "alertname" to "DiskBusy", "instance" to "worker-1:9100", "device" to device)
    val alerts = EndedAlerts.of(disk("sda", "2026-12-24T02:00:00Z") + disk("sdb", "2026-12-24T05:00:00Z") + night, now)
    val groups = AlertGroups.group(alerts)
    assertEquals(listOf("DiskBusy", "KubePodNotReady"), groups.map { it.name })
    assertEquals(listOf("device=sdb", "device=sda"), groups[0].alerts.map { EndedAlerts.apart(it, groups[0]) })
    assertNull(EndedAlerts.apart(groups[1].alerts.single(), groups[1]))
  }

  @Test
  fun theQueryIsAskedOfOneClusterInEachOfItsSeries() {
    val asked = SharedStore.within(EndedAlerts.QUERY, "cluster=\"lab\"")
    assertEquals(3, Regex.fromLiteral("ALERTS{cluster=\"lab\",alertstate=\"firing\"}").findAll(asked).count())
    assertEquals(EndedAlerts.QUERY, asked.replace("cluster=\"lab\",", ""))
  }

  @Test
  fun itsTextIsThatOfItsRuleWithoutWhatWasMeasured() {
    val alert = EndedAlerts.of(night, now).single()
    fun rule(vararg annotations: Pair<String, String>) = RuleState(name = "KubePodNotReady", query = "a > 1", labels = mapOf("severity" to "warning"), annotations = annotations.toMap())
    val rule =
      rule(
        "description" to "Pod {{ \$labels.namespace }}/{{\$labels.pod}} not ready for {{ \$value | humanizeDuration }} on {{ .Labels.node }}.",
        "summary" to "Pod is not ready",
        "runbook_url" to "https://example.org/notready",
        "extra" to "{{ if gt \$value 3.0 }}bad{{ else }}fine{{ end }}",
      )
    assertEquals(
      mapOf("description" to "Pod shop/web-1 not ready for … on .", "summary" to "Pod is not ready", "runbook_url" to "https://example.org/notready"),
      AlertRules.annotations(listOf(RuleGroup("pods", listOf(rule))), alert),
    )
    assertEquals("two that fit", emptyMap<String, String>(), AlertRules.annotations(listOf(RuleGroup("pods", listOf(rule, rule("summary" to "Other")))), alert))
  }

  @Test
  fun itsChartStopsAnHourAfterIt() {
    val started = Instant.parse("2026-12-24T03:12:00Z")
    val window = AlertLines.window(started, now, ended = Instant.parse("2026-12-24T03:40:00Z"))
    assertEquals(Instant.parse("2026-12-24T01:12:00Z"), window.startAt(now))
    assertEquals(Instant.parse("2026-12-24T04:40:00Z"), window.end)
    assertEquals("not past now", now, AlertLines.window(started, now, ended = Instant.parse("2026-12-24T11:30:00Z")).end)
  }
}
