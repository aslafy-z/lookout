package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CronJobRunsTest {
  private fun cronJob(vararg active: String, scheduled: String = "2026-12-08T00:49:00Z") =
    Json.parseToJsonElement("""{"metadata":{"name":"backup","namespace":"lab"},"status":{"lastScheduleTime":"$scheduled","active":[${active.joinToString { """{"kind":"Job","namespace":"lab","name":"$it"}""" }}]}}""") as JsonObject

  private val scheduledAt = Instant.parse("2026-12-08T00:49:00Z").toEpochMilli()

  private val owners =
    mapOf(
      ("lab" to "backup-29944849") to "backup",
      ("lab" to "backup-29944850") to "backup",
      ("lab" to "backup-nightly-29944850") to "backup-nightly",
      ("prod" to "backup-29944850") to "backup",
    )

  @Test
  fun theJobsItStartedInItsNamespaceAreRead() {
    assertEquals(listOf("backup-29944849", "backup-29944850"), CronJobRuns.names(owners, "lab", "backup", cronJob()))
  }

  @Test
  fun aJobThatStartedAfterTheOwnersWereListedIsReadFromItsStatus() {
    assertEquals(listOf("backup-29944849", "backup-29944850", "backup-29944851"), CronJobRuns.names(owners, "lab", "backup", cronJob("backup-29944850", "backup-29944851")))
    assertEquals(listOf("backup-29944851"), CronJobRuns.names(emptyMap(), "lab", "backup", cronJob("backup-29944851")))
  }

  @Test
  fun ownersReadWellAfterTheLastScheduleStillHoldEveryRun() {
    assertTrue(CronJobRuns.holdsEveryRun(owners, scheduledAt + 3 * 60_000, "lab", "backup", cronJob("backup-29944850")))
  }

  @Test
  fun ownersReadBeforeOrJustAfterTheLastScheduleAreReadAgain() {
    assertFalse(CronJobRuns.holdsEveryRun(owners, scheduledAt - 1_000, "lab", "backup", cronJob()))
    // The Job of that schedule may not have been made yet.
    assertFalse(CronJobRuns.holdsEveryRun(owners, scheduledAt + 10_000, "lab", "backup", cronJob()))
  }

  @Test
  fun ownersWithoutARunTheStatusSaysIsActiveAreReadAgain() {
    assertFalse(CronJobRuns.holdsEveryRun(owners, scheduledAt + 3 * 60_000, "lab", "backup", cronJob("backup-29944851")))
  }

  @Test
  fun aCronJobNeverScheduledNeedsOwnersReadOnce() {
    val never = Json.parseToJsonElement("""{"metadata":{"name":"backup","namespace":"lab"},"status":{}}""") as JsonObject
    assertTrue(CronJobRuns.holdsEveryRun(emptyMap(), 0, "lab", "backup", never))
  }
}
