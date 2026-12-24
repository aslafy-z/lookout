package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudNativePgBackupsTest {

  private fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** A database without trouble of its own, backed up through a plugin. */
  private fun cluster(conditions: String = "", more: String = "") =
    json(
      """{"metadata":{"namespace":"media","name":"pg","creationTimestamp":"2026-01-01T00:00:00Z"},
      "spec":{"instances":1,"plugins":[{"name":"barman-cloud.cloudnative-pg.io","isWALArchiver":true,"parameters":{"barmanObjectName":"store"}}]},
      "status":{"readyInstances":1,"currentPrimary":"pg-1","targetPrimary":"pg-1","conditions":[$conditions]$more}}"""
    )

  private fun schedule(last: String?, cron: String = "0 0 2 * * *", suspend: Boolean = false, cluster: String = "pg", namespace: String = "media", created: String = "2026-12-01T00:00:00Z") =
    json(
      """{"metadata":{"namespace":"$namespace","name":"$cluster-daily","creationTimestamp":"$created"},
      "spec":{"schedule":"$cron","suspend":$suspend,"cluster":{"name":"$cluster"},"method":"plugin","backupOwnerReference":"self","pluginConfiguration":{"name":"barman-cloud.cloudnative-pg.io"}},
      "status":{${last?.let { """"lastScheduleTime":"$it"""" }.orEmpty()}}}"""
    )

  private fun backup(name: String, phase: String?, stopped: String?) =
    json("""{"metadata":{"namespace":"media","name":"$name","creationTimestamp":"2026-12-20T00:00:00Z"},"status":{${listOfNotNull(phase?.let { """"phase":"$it"""" }, stopped?.let { """"stoppedAt":"$it"""" }).joinToString(",")}}}""")

  private fun trouble(cluster: JsonObject, vararg schedules: JsonObject) = CloudNativePgPages.databaseTrouble(cluster, now, schedules.toList())?.en()

  private fun amber(said: String) = Trouble(said, failing = false)

  @Test
  fun theConditionTellsAFailedBackupOfEveryMethod() {
    fun last(status: String, reason: String) = cluster("""{"type":"LastBackupSucceeded","status":"$status","reason":"$reason","message":"rpc error: access denied","lastTransitionTime":"2026-12-24T02:00:00Z"}""")
    assertEquals(amber("The last backup failed 10 h ago: rpc error: access denied"), trouble(last("False", "LastBackupFailed")))
    assertNull("one that runs has not failed", trouble(last("False", "BackupStarted")))
    assertNull(trouble(last("True", "LastBackupSucceeded")))
    val unset = JsonObject(last("False", "LastBackupFailed") + ("spec" to json("""{"instances":1}""")))
    assertNull("tried once, and set for no backup", trouble(unset))
    assertEquals("planned all the same", amber("The last backup failed 10 h ago: rpc error: access denied"), trouble(unset, schedule("2026-12-24T02:00:00Z")))
  }

  @Test
  fun aScheduleThatRunsNoMoreIsToldAfterADay() {
    assertNull(trouble(cluster(), schedule("2026-12-24T02:00:00Z")))
    assertNull("one run missed may be on its way", trouble(cluster(), schedule("2026-12-23T02:00:00Z")))
    assertEquals(amber("Backups stopped: the last one was planned 3 d ago"), trouble(cluster(), schedule("2026-12-21T02:00:00Z")))
    assertNull("every five minutes, within the day", trouble(cluster(), schedule("2026-12-24T08:00:00Z", cron = "0 */5 * * * *")))
    assertNull("a weekly one waits for its week", trouble(cluster(), schedule("2026-12-20T02:00:00Z", cron = "0 0 2 * * 0")))
    assertEquals(amber("Backups are planned, and none ever started"), trouble(cluster(), schedule(null)))
    assertNull("no telling when it runs", trouble(cluster(), schedule("2026-12-01T02:00:00Z", cron = "@every 3h")))
  }

  private fun planned(name: String, next: String?, suspend: Boolean = false, last: String = "2026-12-24T02:00:00Z", cron: String = "0 0 2 * * *") =
    json(
      """{"metadata":{"namespace":"media","name":"$name","creationTimestamp":"2026-12-01T00:00:00Z"},"spec":{"schedule":"$cron","suspend":$suspend,"cluster":{"name":"pg"},"method":"plugin","target":"prefer-standby"},
      "status":{"lastScheduleTime":"$last"${next?.let { ""","nextScheduleTime":"$it""" + '"' }.orEmpty()}}}"""
    )

  @Test
  fun theNextBackupsAreComingUp() {
    val schedules = listOf(planned("night", "2026-12-25T02:00:00Z"), planned("evening", "2026-12-24T18:00:00Z"), planned("far", "2027-01-30T02:00:00Z", cron = "0 0 2 30 * *"), planned("off", "2026-12-24T18:00:00Z", suspend = true), planned("due", "2026-12-24T11:59:00Z"))
    val runs = CloudNativePgBackups.runsAhead(schedules, now, within = Duration.ofDays(1))
    assertEquals(listOf("evening" to Instant.parse("2026-12-24T18:00:00Z"), "night" to Instant.parse("2026-12-25T02:00:00Z")), runs.map { it.name to it.at })
    assertEquals("ScheduledBackup", runs.first().kind)
  }

  @Test
  fun aScheduleSaysWhenItRunsForWhomAndWhatItMade() {
    val page = CloudNativePgBackups.schedule(planned("night", "2026-12-25T02:00:00Z"), listOf(backup("night-1", "completed", "2026-12-24T02:03:00Z")), now).en()
    assertEquals(listOf("14 h" to "next run", "10 h ago" to "last backup", "plugin" to "method"), page.stats.map { it.value to it.label })
    assertEquals("prefer-standby", page.rows.toMap()["Target"])
    assertEquals(listOf("cluster" to Ref("Cluster", "media", "pg", "postgresql.cnpg.io")), page.links)
    assertNull(page.problem)
    val stopped = CloudNativePgBackups.schedule(planned("night", null, last = "2026-12-21T02:00:00Z"), null, now)
    assertEquals("Backups stopped: the last one was planned 3 d ago", stopped.problem?.en())
    val off = CloudNativePgBackups.schedule(planned("night", null, suspend = true, last = "2026-12-01T02:00:00Z"), null, now)
    assertNull("suspended on purpose: its cluster says what that leaves it without", off.problem)
    assertEquals("suspended", off.stats.first().value.en())
  }

  @Test
  fun aScheduleIsSuspendedAndResumed() {
    fun actions(suspend: Boolean) = IntegrationModules.actions("postgresql.cnpg.io", "ScheduledBackup", planned("night", null, suspend), "/p")
    assertEquals(listOf(CloudNativePgWrites.SuspendSchedule("/p", "media", "night", suspend = true)), actions(false))
    assertEquals(listOf(CloudNativePgWrites.SuspendSchedule("/p", "media", "night", suspend = false)), actions(true))
    assertEquals("""{"spec":{"suspend":true}}""", CloudNativePgWrites.suspendSchedule(true))
  }

  @Test
  fun suspendedBackupsAreToldUnlessAnotherScheduleRuns() {
    val paused = schedule("2026-12-21T12:00:00Z", suspend = true)
    assertEquals(amber("Backups are suspended: the last one was planned 3 d ago"), trouble(cluster(), paused))
    assertEquals(amber("Backups are suspended, and none ever started"), trouble(cluster(), schedule(null, suspend = true)))
    assertNull("a day to work on it", trouble(cluster(), schedule("2026-12-24T02:00:00Z", suspend = true)))
    assertNull(trouble(cluster(), paused, schedule("2026-12-24T02:00:00Z")))
    assertNull("no schedule is no trouble", trouble(cluster()))
  }

  @Test
  fun aScheduleBelongsToTheClusterOfItsNamespace() {
    val all = listOf(schedule(null), schedule(null, cluster = "other"), schedule(null, namespace = "shop"))
    assertEquals(all.take(1), CloudNativePgBackups.schedulesOf(cluster(), all))
    val read = Databases(listOf(cluster()), listOf(schedule("2026-12-01T02:00:00Z", namespace = "shop")))
    assertTrue(CloudNativePgModule.problems(read, now).isEmpty())
  }

  @Test
  fun aScheduleHasItsSecondsFirst() {
    assertEquals("0 2 * * 1", CloudNativePgBackups.cron("0 0 2 * * 1"))
    assertEquals("the day of the week may be left out", "0 2 * * *", CloudNativePgBackups.cron("0 0 2 * *"))
    assertEquals("@daily", CloudNativePgBackups.cron("@daily"))
  }

  @Test
  fun thePageDatesTheLastBackupAndListsThem() {
    val backups = listOf(backup("pg-1", "completed", "2026-12-23T02:00:00Z"), backup("pg-3", "failed", "2026-12-24T09:00:00Z"), backup("pg-2", "completed", "2026-12-24T02:00:00Z"))
    val page = CloudNativePgPages.database(cluster(), now, CloudNativePgPages.Beside(listOf(schedule("2026-12-24T02:00:00Z")), backups)).en()
    assertEquals(Stat("10 h ago", "last backup"), page.stats.last())
    assertEquals("Every day at 02:00 UTC", page.rows.single { it.first == "Backups planned" }.second)
    assertEquals(Ref("ScheduledBackup", "media", "pg-daily", CloudNativePgPages.GROUP), page.links.single { it.first == "backup schedule" }.second)
    assertEquals(listOf("pg-3" to false, "pg-2" to true, "pg-1" to true), page.lists.single().second.map { it.title to it.ok })
    assertEquals("failed · 3 h ago", page.lists.single().second.first().detail)
  }

  @Test
  fun thePageTellsNoBackupFromOnesItCannotRead() {
    fun page(schedules: List<JsonObject>?, backups: List<JsonObject>?) = CloudNativePgPages.database(cluster(), now, CloudNativePgPages.Beside(schedules, backups)).en()
    val none = page(emptyList(), emptyList())
    assertEquals("none", none.rows.single { it.first == "Backups planned" }.second)
    assertFalse("nothing plans one: not one that is missing", none.stats.any { it.label == "last backup" })
    assertNull(none.problem)
    assertEquals(Stat("never", "last backup", true), page(listOf(schedule(null, created = "2026-12-24T06:00:00Z")), emptyList()).stats.last())
    val refused = page(null, null)
    assertFalse(refused.rows.any { it.first == "Backups planned" })
    assertTrue(refused.lists.isEmpty())
  }

  @Test
  fun aBackupIsMadeAsItsScheduleMakesIt() {
    val made = json(CloudNativePgWrites.backup(cluster(), listOf(schedule("2026-12-20T02:00:00Z", suspend = true), schedule("2026-12-10T02:00:00Z")), "pg-now", "v1"))
    assertEquals(
      json(
        """{"apiVersion":"postgresql.cnpg.io/v1","kind":"Backup","metadata":{"name":"pg-now","namespace":"media","labels":{"cnpg.io/cluster":"pg"}},
        "spec":{"cluster":{"name":"pg"},"method":"plugin","pluginConfiguration":{"name":"barman-cloud.cloudnative-pg.io"}}}"""
      ),
      made,
    )
  }

  @Test
  fun withoutAScheduleABackupIsMadeAsTheClusterIsSet() {
    fun spec(cluster: JsonObject) = json(CloudNativePgWrites.backup(cluster, emptyList(), "pg-now", "v1"))["spec"]
    fun set(spec: String) = json("""{"metadata":{"namespace":"media","name":"pg"},"spec":$spec}""")
    assertEquals(json("""{"cluster":{"name":"pg"},"method":"plugin","pluginConfiguration":{"name":"barman-cloud.cloudnative-pg.io"}}"""), spec(cluster()))
    assertEquals(json("""{"cluster":{"name":"pg"},"method":"volumeSnapshot"}"""), spec(set("""{"backup":{"volumeSnapshot":{"className":"csi"}}}""")))
    assertEquals(json("""{"cluster":{"name":"pg"},"method":"barmanObjectStore"}"""), spec(set("""{"backup":{"barmanObjectStore":{}}}""")))
    val error = runCatching { spec(set("{}")) }.exceptionOrNull()
    assertTrue(error?.en().orEmpty().startsWith("Nothing says how to back this cluster up"))
  }
}
