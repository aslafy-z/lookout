package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EndlessRunsTest {
  private val now = Instant.parse("2026-12-24T10:00:00Z")

  /** The CronJob `shop/sync`, whose runs due [active] are still there. */
  private fun cronJob(schedule: String, policy: String?, active: List<String>, completed: String? = null, last: String = active.last(), spec: String = "", meta: String = "") =
    Json.parseToJsonElement(
        """{"metadata":{"namespace":"shop","name":"sync","creationTimestamp":"2026-11-01T00:00:00Z"$meta},"spec":{"schedule":"$schedule"${policy?.let { ""","concurrencyPolicy":"$it"""" }.orEmpty()}$spec},
        "status":{"lastScheduleTime":"$last"${completed?.let { ""","lastSuccessfulTime":"$it"""" }.orEmpty()},"active":[${active.joinToString(",") { """{"kind":"Job","name":"sync-${Instant.parse(it).epochSecond / 60}"}""" }}]}}"""
      )
      .jsonObject

  private val days = listOf("2026-12-22T02:00:00Z", "2026-12-23T02:00:00Z", "2026-12-24T02:00:00Z")

  @Test
  fun runsThatPileUpAreToldWithTheFirst() {
    val piled = EndlessRuns.of(cronJob("0 2 * * *", null, days, completed = "2026-12-21T02:04:00Z"), now)
    assertEquals(AttentionItem.EndlessRuns("shop", "sync", 3, "2026-12-22T02:00:00Z", replaced = false), piled)
    assertEquals("3 runs at once, the first has run for 2 d", EndlessRuns.words(piled!!, now).en())
    assertEquals("none ever completed", 3, EndlessRuns.of(cronJob("0 2 * * *", "Allow", days), now)?.running)
    assertNull("two may meet", EndlessRuns.of(cronJob("0 2 * * *", "Allow", days.drop(1)), now))
    assertNull("suspended", EndlessRuns.of(cronJob("0 2 * * *", "Allow", days, spec = ""","suspend":true"""), now))
    assertNull("what lets no other start is a missed run", EndlessRuns.of(cronJob("0 2 * * *", "Forbid", days), now))
  }

  @Test
  fun runsThatOverlapByDesignAreNotTold() {
    val hours = listOf("2026-12-24T03:00:00Z", "2026-12-24T04:00:00Z", "2026-12-24T05:00:00Z", "2026-12-24T06:00:00Z", "2026-12-24T07:00:00Z", "2026-12-24T08:00:00Z", "2026-12-24T09:00:00Z")
    // Each takes seven hours: the one of 02:00 completed at 09:00.
    assertNull(EndlessRuns.of(cronJob("0 * * * *", null, hours, completed = "2026-12-24T09:00:00Z"), now))
    assertNull("the one of 05:00 was shorter than the first", EndlessRuns.of(cronJob("0 * * * *", null, hours - "2026-12-24T05:00:00Z", completed = "2026-12-24T09:00:00Z"), now))
    assertNull("a new CronJob, whose first run has not ended yet", EndlessRuns.of(cronJob("0 * * * *", null, hours), now))
    assertEquals("half a day without one that ends", 7, EndlessRuns.of(cronJob("0 * * * *", null, hours), now.plusSeconds(5 * 3600))?.running)
    assertNull("some hours are not long", EndlessRuns.of(cronJob("*/5 * * * *", null, listOf("2026-12-24T09:45:00Z", "2026-12-24T09:50:00Z", "2026-12-24T09:55:00Z")), now))
  }

  // Most runs end and a few hang: the ones that started after them have long passed them.
  @Test
  fun theFewThatHangAmongOthersAreTold() {
    fun hung(vararg active: String) = EndlessRuns.of(cronJob("0 * * * *", null, active.toList(), completed = "2026-12-24T09:04:00Z", last = "2026-12-24T09:00:00Z"), now)?.running
    assertEquals(3, hung("2026-12-20T05:00:00Z", "2026-12-22T09:00:00Z", "2026-12-24T09:00:00Z"))
    assertEquals("due one after the other", 3, hung("2026-12-23T05:00:00Z", "2026-12-23T06:00:00Z", "2026-12-23T07:00:00Z"))
  }

  @Test
  fun runsThatStoppedEndingAreToldThoughTheOneBeforeOutlastedItsDay() {
    assertEquals(4, EndlessRuns.of(cronJob("0 2 * * *", null, listOf("2026-12-21T02:00:00Z") + days, completed = "2026-12-21T02:05:00Z"), now)?.running)
  }

  @Test
  fun runsReplacedBeforeTheyEndAreTold() {
    val lastOne = listOf("2026-12-24T09:55:00Z")
    val cut = EndlessRuns.of(cronJob("*/5 * * * *", "Replace", lastOne, completed = "2026-12-21T09:00:00Z"), now)
    assertEquals("No run completed for 3 d, the next one replaced each", EndlessRuns.words(cut!!, now).en())
    assertEquals("No run ever completed, the next one replaced each", EndlessRuns.words(EndlessRuns.of(cronJob("*/5 * * * *", "Replace", lastOne), now)!!, now).en())
    assertNull("two were replaced, the third has only begun", EndlessRuns.of(cronJob("*/5 * * * *", "Replace", lastOne, completed = "2026-12-24T09:42:00Z"), now))
    assertNull("the one before last completed", EndlessRuns.of(cronJob("*/5 * * * *", "Replace", lastOne, completed = "2026-12-24T09:49:00Z"), now))
    assertNull("no run is under way", EndlessRuns.of(cronJob("*/5 * * * *", "Replace", emptyList(), last = "2026-12-24T09:55:00Z"), now))
    assertNull("edited since", EndlessRuns.of(cronJob("*/5 * * * *", "Replace", lastOne, meta = ""","managedFields":[{"manager":"kubectl","time":"2026-12-24T09:50:30Z"}]"""), now))
    assertNull("a run at none of its times: another zone", EndlessRuns.of(cronJob("0 2 * * *", "Replace", listOf("2026-12-24T01:00:00Z")), now))
  }

  // Back from an outage, the controller starts the last run that was due, late, and writes the status then.
  @Test
  fun runsMissedWhileTheControllerWasAwayWereNotReplaced() {
    fun started(at: String) =
      EndlessRuns.of(
        cronJob("0 * * * *", "Replace", listOf("2026-12-24T09:00:00Z"), completed = "2026-12-24T03:04:00Z", meta = ""","managedFields":[{"manager":"kubectl","time":"2026-11-01T00:00:00Z"},{"manager":"kube-controller-manager","subresource":"status","time":"$at"}]"""),
        now,
      )
    assertNull(started("2026-12-24T09:57:00Z"))
    assertEquals("started on time, in place of the one before", "2026-12-24T03:04:00Z", started("2026-12-24T09:00:01Z")?.since)
  }

  @Test
  fun thePageOfTheCronJobSaysTheSame() {
    val state = ObjectStates.cronJob(cronJob("0 2 * * *", null, days), emptyList(), now)
    assertEquals(Triple("Running", "3 runs at once, the first has run for 2 d", PageHealth.WARN), Triple(state.headline?.en(), state.problem?.en(), state.health))
  }
}
