package casa.nerds.lookout.integrations

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class SilenceListTest {

  private val now = Instant.parse("2026-12-06T12:00:00Z")

  private fun silence(id: String, state: String = "", starts: String? = "2026-12-06T10:00:00Z", ends: String? = "2026-12-06T14:00:00Z", vararg matchers: AmMatcher) =
    AmSilence(id = id, matchers = matchers.toList(), startsAt = starts, endsAt = ends, createdBy = "ops", comment = "c $id", status = AmSilenceStatus(state))

  private fun alert(id: String, silencedBy: List<String> = emptyList(), vararg labels: Pair<String, String>) =
    AmAlert(labels = mapOf(*labels), fingerprint = id, status = AmStatus(silencedBy = silencedBy))

  @Test
  fun takesTheStateAlertmanagerGives() {
    assertEquals(SilenceState.ACTIVE, Silences.stateOf(silence("a", "active"), now))
    assertEquals(SilenceState.PENDING, Silences.stateOf(silence("p", "pending"), now))
    assertEquals(SilenceState.EXPIRED, Silences.stateOf(silence("e", "expired"), now))
    // Its word comes before the times, which a clock that is off would read wrong.
    assertEquals(SilenceState.EXPIRED, Silences.stateOf(silence("e", "expired", ends = "2026-12-06T14:00:00Z"), now))
  }

  @Test
  fun readsTheStateFromTheTimesWhenNoneIsGiven() {
    assertEquals(SilenceState.ACTIVE, Silences.stateOf(silence("a"), now))
    assertEquals(SilenceState.PENDING, Silences.stateOf(silence("p", starts = "2026-12-06T13:00:00Z", ends = "2026-12-06T15:00:00Z"), now))
    assertEquals(SilenceState.EXPIRED, Silences.stateOf(silence("e", starts = "2026-12-06T08:00:00Z", ends = "2026-12-06T12:00:00Z"), now))
    assertEquals(SilenceState.ACTIVE, Silences.stateOf(silence("x", starts = null, ends = "not a time"), now))
  }

  @Test
  fun anActiveSilenceCoversTheAlertsAlertmanagerSaysItHoldsBack() {
    val alerts = listOf(alert("1", listOf("a"), "alertname" to "Crash"), alert("2", listOf("b", "a"), "alertname" to "Disk"), alert("3", emptyList(), "alertname" to "Crash"))
    // The matcher would match alert 3 too; Alertmanager's word counts.
    val s = silence("a", "active", matchers = arrayOf(AmMatcher("alertname", "Crash|Disk", isRegex = true)))
    assertEquals(listOf("1", "2"), Silences.covered(s, alerts, now).map { it.fingerprint })
  }

  @Test
  fun aPendingSilenceCoversWhatItsMatchersMatch() {
    val alerts = listOf(alert("1", emptyList(), "alertname" to "Crash", "namespace" to "shop"), alert("2", emptyList(), "alertname" to "Crash", "namespace" to "jobs"), alert("3", listOf("z"), "alertname" to "Disk", "namespace" to "shop"))
    val s = silence("p", "pending", matchers = arrayOf(AmMatcher("namespace", "shop")))
    assertEquals(listOf("1", "3"), Silences.covered(s, alerts, now).map { it.fingerprint })
    assertEquals(listOf("2"), Silences.covered(silence("p", "pending", matchers = arrayOf(AmMatcher("alertname", "Crash"), AmMatcher("namespace", "shop", isEqual = false))), alerts, now).map { it.fingerprint })
    assertEquals(emptyList<AmAlert>(), Silences.covered(silence("p", "pending"), alerts, now))
    assertEquals(emptyList<AmAlert>(), Silences.covered(silence("p", "pending", matchers = arrayOf(AmMatcher("namespace", "(", isRegex = true))), alerts, now))
  }

  @Test
  fun anExpiredSilenceCoversNothing() {
    val alerts = listOf(alert("1", listOf("e"), "alertname" to "Crash"))
    assertEquals(emptyList<AmAlert>(), Silences.covered(silence("e", "expired", matchers = arrayOf(AmMatcher("alertname", "Crash"))), alerts, now))
  }

  @Test
  fun listsEachStateInTheOrderThatMattersForIt() {
    val silences =
      listOf(
        silence("a-late", "active", ends = "2026-12-07T12:00:00Z"),
        silence("a-soon", "active", ends = "2026-12-06T12:30:00Z"),
        silence("p-late", "pending", starts = "2026-12-08T00:00:00Z", ends = "2026-12-09T00:00:00Z"),
        silence("p-soon", "pending", starts = "2026-12-06T13:00:00Z", ends = "2026-12-09T00:00:00Z"),
        silence("e-old", "expired", ends = "2026-12-06T09:00:00Z"),
        silence("e-new", "expired", ends = "2026-12-06T11:55:00Z"),
      )
    assertEquals(listOf("a-soon", "a-late"), Silences.listed(silences, SilenceState.ACTIVE, now).map { it.id })
    assertEquals(listOf("p-soon", "p-late"), Silences.listed(silences, SilenceState.PENDING, now).map { it.id })
    assertEquals(listOf("e-new", "e-old"), Silences.listed(silences, SilenceState.EXPIRED, now).map { it.id })
  }

  @Test
  fun keepsTheRecentExpiredSilencesUnlessAskedForAll() {
    val silences = listOf(silence("e-week", "expired", ends = "2026-12-01T09:00:00Z"), silence("e-23h", "expired", ends = "2026-12-05T13:00:00Z"), silence("e-25h", "expired", ends = "2026-12-05T11:00:00Z"))
    assertEquals(listOf("e-23h"), Silences.listed(silences, SilenceState.EXPIRED, now).map { it.id })
    assertEquals(listOf("e-23h", "e-25h"), Silences.listed(silences, SilenceState.EXPIRED, now, recent = Duration.ofHours(48)).map { it.id })
    assertEquals(listOf("e-23h", "e-25h", "e-week"), Silences.listed(silences, SilenceState.EXPIRED, now, recent = null).map { it.id })
  }
}
