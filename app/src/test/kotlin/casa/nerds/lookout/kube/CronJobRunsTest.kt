package casa.nerds.lookout.kube

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.runBlocking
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

  private fun job(name: String) = Json.parseToJsonElement("""{"metadata":{"name":"$name","namespace":"lab"},"status":{}}""") as JsonObject

  @Test
  fun aRunThatIsGoneIsLeftOutAndOneThatIsNotReadIsAFailure() = runBlocking {
    val gone = KubeApiException(404, "jobs.batch \"backup-1\" not found")
    val refused = KubeApiException(403, "jobs.batch \"backup-1\" is forbidden")
    suspend fun read(first: KubeApiException) = CronJobRuns.read(listOf("backup-1", "backup-2")) { if (it == "backup-1") throw first else job(it) }
    read(gone).let { assertEquals(listOf(job("backup-2")) to null, it.jobs to it.failure) }
    read(refused).let { assertEquals(listOf(job("backup-2")) to refused, it.jobs to it.failure) }
  }

  @Test
  fun theJobsNotReadAreNoEmptyList() {
    val cronJob = cronJob()
    val failure = ReadFailure.of(KubeApiException(403, "jobs.batch is forbidden"))
    val unread = KindPages.cronJob(cronJob, emptyList(), failed = failure)
    assertEquals("Jobs", unread.listTitle?.en())
    assertEquals(failure, unread.failed)
    val part = KindPages.cronJob(cronJob, listOf(job("backup-2")), failed = failure)
    assertEquals("Jobs" to listOf("backup-2"), part.listTitle?.en() to part.entries.map { it.title })
    assertEquals("Jobs (0)", KindPages.cronJob(cronJob, emptyList()).listTitle?.en())
  }

  @Test
  fun aCronJobNeverScheduledNeedsOwnersReadOnce() {
    val never = Json.parseToJsonElement("""{"metadata":{"name":"backup","namespace":"lab"},"status":{}}""") as JsonObject
    assertTrue(CronJobRuns.holdsEveryRun(emptyMap(), 0, "lab", "backup", never))
  }
}
