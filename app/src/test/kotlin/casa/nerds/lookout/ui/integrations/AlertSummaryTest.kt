package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.AlertEnd
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertSummaryTest {
  private val zone = ZoneId.of("Europe/Paris")
  private val link = "lookout://alert/f1?cluster=lab"
  private val crash =
    AmAlert(
      labels = mapOf("alertname" to "PodCrashLooping", "severity" to "critical", "namespace" to "shop", "pod" to "web-0"),
      annotations = mapOf("summary" to "A pod restarts again and again", "description" to "shop/web-0 restarted 12 times\n", "runbook_url" to "https://runbooks.example.com/crash"),
      startsAt = "2026-12-24T20:14:00Z",
      fingerprint = "f1",
    )

  private fun told(alert: AmAlert, link: String? = this.link) = AlertSummary.of(alert, "lab", link, zone).en().lines()

  @Test
  fun anAlertSaysItsStateItsWordsAndWhereToLook() {
    assertEquals(
      listOf(
        "PodCrashLooping · critical · lab",
        "firing · since 2026-12-24 21:14 +01:00",
        "A pod restarts again and again",
        "shop/web-0 restarted 12 times",
        "https://runbooks.example.com/crash",
        "kubectl -n shop describe pod web-0",
        link,
      ),
      told(crash),
    )
  }

  @Test
  fun aSilencedAlertSaysSo() {
    assertEquals("silenced · since 2026-12-24 21:14 +01:00", told(crash.copy(status = AmStatus(silencedBy = listOf("s1"))))[1])
    assertEquals("silenced · inhibited · since 2026-12-24 21:14 +01:00", told(crash.copy(status = AmStatus(silencedBy = listOf("s1"), inhibitedBy = listOf("f2"))))[1])
  }

  @Test
  fun anAlertThatIsOverSaysWhenItFired() {
    val end = AlertEnd(Instant.parse("2026-12-24T20:42:00Z"), Duration.ofMinutes(28), before = false)
    val lines = told(crash.copy(ended = end), link = null)
    assertEquals("ended · from 2026-12-24 21:14 +01:00 to 2026-12-24 21:42 +01:00", lines[1])
    assertEquals("no link to an alert that is over", "kubectl -n shop describe pod web-0", lines.last())
    assertEquals("ended · until 2026-12-24 21:42 +01:00", told(crash.copy(ended = end.copy(before = true)), link = null)[1])
  }

  @Test
  fun anAlertOfAnotherClusterNamesThatClusterAndNoCommand() {
    val lines = told(crash.copy(elsewhere = "edge"))
    assertEquals("PodCrashLooping · critical · edge", lines.first())
    assertEquals(listOf("https://runbooks.example.com/crash", link), lines.takeLast(2))
  }

  @Test
  fun anAlertWithItsNameAloneIsStillALine() {
    assertEquals(listOf("Watchdog · lab", "firing", link), told(AmAlert(labels = mapOf("alertname" to "Watchdog"))))
  }
}
