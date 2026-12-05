package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertGroupsTest {

  private fun alert(name: String, severity: String?, id: String, silenced: Boolean = false, startsAt: String = "2026-12-05T10:00:00Z") =
    AmAlert(
      labels = listOfNotNull("alertname" to name, severity?.let { "severity" to it }).toMap(),
      startsAt = startsAt,
      fingerprint = id,
      status = AmStatus(silencedBy = if (silenced) listOf("s") else emptyList()),
    )

  private val alerts =
    listOf(
      alert("Watchdog", null, "w"),
      alert("Crash", "warning", "c1", startsAt = "2026-12-05T11:00:00Z"),
      alert("Crash", "critical", "c2"),
      alert("Crash", "warning", "c3"),
      alert("Disk", "critical", "d", silenced = true),
      alert("Backup", "info", "b"),
    )

  @Test
  fun groupsByNameTheMostSevereFirst() {
    val groups = AlertGroups.group(AlertGroups.filter(alerts, silenced = false, severities = emptySet()))
    assertEquals(listOf("Crash", "Backup", "Watchdog"), groups.map { it.name })
    val crash = groups.first()
    assertEquals("critical", crash.worst)
    assertEquals(listOf("critical" to 1, "warning" to 2), crash.severities)
    // In a group: by severity, then the oldest first.
    assertEquals(listOf("c2", "c3", "c1"), crash.alerts.map { it.fingerprint })
  }

  @Test
  fun filtersBySilencedAndSeverity() {
    assertEquals(listOf("d"), AlertGroups.filter(alerts, silenced = true, severities = emptySet()).map { it.fingerprint })
    assertEquals(listOf("c1", "c3"), AlertGroups.filter(alerts, silenced = false, severities = setOf("warning")).map { it.fingerprint })
    assertEquals(listOf("w", "b"), AlertGroups.filter(alerts, silenced = false, severities = setOf("info", AlertGroups.NO_SEVERITY)).map { it.fingerprint })
    assertEquals(emptyList<String>(), AlertGroups.filter(alerts, silenced = true, severities = setOf("warning")).map { it.fingerprint })
  }

  @Test
  fun listsTheSeveritiesInTheOrderTheyMatter() {
    assertEquals(listOf("critical", "warning", "info", "none"), AlertGroups.severities(alerts))
    assertEquals(listOf("page", "error", "ticket", "none"), AlertGroups.severities(listOf(alert("A", "ticket", "1"), alert("B", "", "2"), alert("C", "error", "3"), alert("D", "page", "4"))))
  }

  @Test
  fun writesMatchersAsAlertmanagerDoes() {
    assertEquals("pod=\"a\"", AmMatcher("pod", "a").text)
    assertEquals("pod=~\"a.*\"", AmMatcher("pod", "a.*", isRegex = true).text)
    assertEquals("pod!=\"a\"", AmMatcher("pod", "a", isEqual = false).text)
    assertEquals("pod!~\"a.*\"", AmMatcher("pod", "a.*", isRegex = true, isEqual = false).text)
  }

  @Test
  fun readsTheSilencesOfApiV2() {
    val json =
      """[{"id":"abc","status":{"state":"active"},"updatedAt":"2026-12-05T10:00:00Z","comment":"swap","createdBy":"lookout","endsAt":"2026-12-05T14:00:00Z",
        "matchers":[{"isEqual":true,"isRegex":false,"name":"alertname","value":"Crash"},{"isRegex":true,"name":"pod","value":"a.*"}],"startsAt":"2026-12-05T10:00:00Z"}]"""
    val silence = KubeClient.json.decodeFromString(ListSerializer(AmSilence.serializer()), json).single()
    assertEquals("abc", silence.id)
    assertEquals("active", silence.status.state)
    assertEquals("lookout", silence.createdBy)
    // Older Alertmanagers leave isEqual out: it is true then.
    assertEquals(listOf(AmMatcher("alertname", "Crash"), AmMatcher("pod", "a.*", isRegex = true)), silence.matchers)
  }
}
