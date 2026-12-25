package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedRunsTest {
  private val now = Instant.parse("2026-12-24T10:00:00Z")

  /** The CronJob `shop/backup`, which runs at 02:00 unless [schedule] says otherwise. */
  private fun of(status: String, schedule: String = "0 2 * * *", spec: String = "", meta: String = "", created: String = "2026-11-01T00:00:00Z", at: Instant = now) =
    MissedRuns.of(
      Json.parseToJsonElement(
          """{"metadata":{"namespace":"shop","name":"backup","creationTimestamp":"$created"$meta},"spec":{"schedule":"$schedule"$spec},"status":$status}"""
        )
        .jsonObject,
      at,
    )

  private fun item(since: String?, due: String, holding: String? = null) = AttentionItem.MissedRuns("shop", "backup", since, due, holding)

  private val lastOf21 = """{"lastScheduleTime":"2026-12-21T02:00:00Z"}"""

  @Test
  fun aCronJobWhoseRunIsNotMadeIsToldWithTheFirstRunItMissed() {
    assertEquals(item("2026-12-21T02:00:00Z", "2026-12-22T02:00:00Z"), of(lastOf21))
    assertEquals("No run for 3 d, one was due 2 d ago", MissedRuns.words(of(lastOf21)!!, now).en())
  }

  @Test
  fun aRunThatDoesNotEndAndLetsNoOtherStartIsNamed() {
    val hangs = """{"lastScheduleTime":"2026-12-21T02:00:00Z","active":[{"kind":"Job","namespace":"shop","name":"backup-29"}]}"""
    val held = of(hangs, spec = ""","concurrencyPolicy":"Forbid"""")
    assertEquals(item("2026-12-21T02:00:00Z", "2026-12-22T02:00:00Z", "backup-29"), held)
    assertEquals("backup-29 has run for 3 d and lets no other run start", MissedRuns.words(held!!, now).en())
    // Without Forbid the next run would start beside it: something else is in the way.
    assertEquals(item("2026-12-21T02:00:00Z", "2026-12-22T02:00:00Z"), of(hangs))
  }

  @Test
  fun aRunLongerThanItsScheduleHoldsTheNextOnesByDesignForSomeHours() {
    val status = { at: String -> """{"lastScheduleTime":"$at","active":[{"name":"sync-1"}]}""" }
    val forbid = ""","concurrencyPolicy":"Forbid""""
    assertNull(of(status("2026-12-24T07:00:00Z"), "*/5 * * * *", forbid))
    assertEquals("sync-1", of(status("2026-12-24T03:00:00Z"), "*/5 * * * *", forbid)?.holding)
  }

  @Test
  fun aCronJobThatRunsAsItsScheduleSaysIsNotTold() {
    assertNull(of("""{"lastScheduleTime":"2026-12-24T02:00:00Z"}"""))
    assertNull("suspended", of(lastOf21, spec = ""","suspend":true"""))
    assertNull("a schedule that is not read", of(lastOf21, "@every 1h"))
    // The controller may take a moment.
    val yesterday = """{"lastScheduleTime":"2026-12-23T02:00:00Z"}"""
    assertNull(of(yesterday, at = Instant.parse("2026-12-24T02:09:00Z")))
    assertEquals("2026-12-24T02:00:00Z", of(yesterday, at = Instant.parse("2026-12-24T02:11:00Z"))?.due)
  }

  @Test
  fun theRunsBeforeItsLastEditAreNotExpected() {
    val edited = { at: String, more: String -> ""","managedFields":[{"manager":"kubectl","operation":"Update","time":"$at"$more}]""" }
    // Resumed this morning: the next run is tomorrow's.
    assertNull(of(lastOf21, meta = edited("2026-12-24T09:00:00Z", "")))
    assertEquals("2026-12-23T02:00:00Z", of(lastOf21, meta = edited("2026-12-22T09:00:00Z", ""))?.due)
    // The controller writes its status at each run: that is no edit.
    assertEquals("2026-12-22T02:00:00Z", of(lastOf21, meta = edited("2026-12-24T09:00:00Z", ""","subresource":"status""""))?.due)
  }

  @Test
  fun aScheduleReadInAZoneTheClusterDoesNotTellIsNotJudged() {
    // 02:00 for a controller in Paris.
    assertNull(of("""{"lastScheduleTime":"2026-12-21T01:00:00Z"}"""))
    assertEquals("2026-12-22T01:00:00Z", of("""{"lastScheduleTime":"2026-12-21T01:00:00Z"}""", spec = ""","timeZone":"Europe/Paris"""")?.due)
  }

  @Test
  fun aCronJobThatNeverRanIsToldOnceTwoRunsAreMissed() {
    assertNull(of("{}", created = "2026-12-23T10:00:00Z"))
    val never = of("{}", created = "2026-12-22T10:00:00Z")
    assertEquals(item(null, "2026-12-23T02:00:00Z"), never)
    assertEquals("Never ran, the first run was due 1 d ago", MissedRuns.words(never!!, now).en())
  }

  @Test
  fun aRunThatCameDueWhileSuspendedStartsAtTheResume() {
    fun starts(status: String, spec: String = "") =
      MissedRuns.atResume(
        Json.parseToJsonElement("""{"metadata":{"creationTimestamp":"2026-12-20T00:00:00Z"},"spec":{"suspend":true,"schedule":"0 2 * * *"$spec},"status":$status}""").jsonObject,
        now,
      )
    assertTrue(starts(lastOf21))
    assertTrue("suspended since it was made", starts("{}"))
    assertFalse("it ran at 02:00 today", starts("""{"lastScheduleTime":"2026-12-24T02:00:00Z"}"""))
    // It is 10:00: the run of 02:00 is 8 hours late.
    assertFalse(starts(lastOf21, ""","startingDeadlineSeconds":3600"""))
    assertTrue(starts(lastOf21, ""","startingDeadlineSeconds":36000"""))
  }

  @Test
  fun aCronJobWhoseRunsFailIsToldByThatAlone() {
    val failing = AttentionItem.FailingCronJob("shop", "backup", 2, "Error", null)
    assertEquals(listOf(failing), Attention.listed(listOf(failing), listOf(item(null, "2026-12-23T02:00:00Z"))))
  }
}
