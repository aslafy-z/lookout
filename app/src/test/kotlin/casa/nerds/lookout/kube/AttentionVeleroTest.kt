package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.VeleroLists
import casa.nerds.lookout.integrations.VeleroModule
import casa.nerds.lookout.integrations.VeleroTrouble
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What of Velero Now lists, from what a Velero 1.19.0 server wrote on a throwaway kind cluster, and objects written by hand for what it did not. */
class AttentionVeleroTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun list(plural: String): List<JsonObject> =
    (Json.parseToJsonElement(javaClass.getResource("/velero/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private data class Line(val kind: String, val name: String, val message: String, val failing: Boolean, val trouble: String)

  private fun velero(schedules: List<JsonObject>, backups: List<JsonObject>, locations: List<JsonObject>, restores: List<JsonObject>, now: Instant) =
    VeleroModule.problems(VeleroLists(schedules, backups, locations, restores), now).map { Line(it.kind, it.name, it.message.en(), it.failing, it.trouble) }

  @Test
  fun theKindClusterAsVeleroLeftIt() {
    val now = Instant.parse("2026-12-08T05:20:00Z")
    val items = velero(list("schedules"), list("backups"), list("backupstoragelocations"), list("restores"), now)
    assertEquals(
      listOf(
        // What fails first, by name: a schedule Velero cannot read, a location it cannot reach.
        Line("Schedule", "broken", "invalid schedule: end of range (61) above maximum (59): \"61\"", true, VeleroTrouble.SCHEDULE_INVALID),
        Line("BackupStorageLocation", "offsite", items[1].message, true, VeleroTrouble.LOCATION),
        // A backup by hand Velero refused is told on its own.
        Line("Backup", "offsite-try", "Not valid: backup can't be created because backup storage location offsite is currently in read-only mode", true, VeleroTrouble.BACKUP_FAILED),
        // The daily schedule's backups failed in part; hourly-home's healed with a later one.
        Line("Schedule", "daily", "2 backups failed in the last day, the last 4 min ago", false, VeleroTrouble.BACKUP_PARTIAL),
      ),
      items,
    )
  }

  @Test
  fun aScheduleThatMissedItsRuns() {
    val late = json("""{"metadata":{"name":"nightly","namespace":"velero","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"schedule":"0 2 * * *"},"status":{"phase":"Enabled","lastBackup":"2026-12-05T02:00:03Z"}}""")
    val now = Instant.parse("2026-12-08T05:20:00Z")
    assertEquals(listOf(Line("Schedule", "nightly", "No backup for 3 d; it runs every 1 d", false, VeleroTrouble.SCHEDULE_LATE)), velero(listOf(late), emptyList(), emptyList(), emptyList(), now))
    // Within two periods it is on time; paused, it is stopped on purpose.
    assertEquals(emptyList<Line>(), velero(listOf(late), emptyList(), emptyList(), emptyList(), Instant.parse("2026-12-07T01:00:00Z")))
    val paused = json(late.toString().replace("\"schedule\":\"0 2 * * *\"", "\"schedule\":\"0 2 * * *\",\"paused\":true"))
    assertEquals(emptyList<Line>(), velero(listOf(paused), emptyList(), emptyList(), emptyList(), now))
  }

  @Test
  fun aWeeklyScheduleWhoseLastBackupFailedDaysAgo() {
    val weekly = json("""{"metadata":{"name":"weekly","namespace":"velero","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"schedule":"0 3 * * 0"},"status":{"phase":"Enabled","lastBackup":"2026-12-06T03:00:01Z"}}""")
    val failed =
      json(
        """{"metadata":{"name":"weekly-20261206030001","namespace":"velero","creationTimestamp":"2026-12-06T03:00:01Z","labels":{"velero.io/schedule-name":"weekly"}},
        "status":{"phase":"Failed","failureReason":"upload failed","startTimestamp":"2026-12-06T03:00:01Z","completionTimestamp":"2026-12-06T03:10:00Z"}}"""
      )
    val now = Instant.parse("2026-12-08T05:20:00Z")
    assertEquals(listOf(Line("Schedule", "weekly", "Last backup Failed, 2 d ago", false, VeleroTrouble.LAST_FAILED)), velero(listOf(weekly), listOf(failed), emptyList(), emptyList(), now))
    // Within the day, the failure is told as such, once.
    assertEquals(
      listOf(Line("Schedule", "weekly", "1 backup failed in the last day, 2 h ago: upload failed", true, VeleroTrouble.BACKUP_FAILED)),
      velero(listOf(weekly), listOf(failed), emptyList(), emptyList(), Instant.parse("2026-12-06T05:20:00Z")),
    )
  }

  @Test
  fun restoresThatFailedOrDoNotEnd() {
    val stuck = json("""{"metadata":{"name":"r1","namespace":"velero","creationTimestamp":"2026-12-07T20:00:00Z"},"spec":{"backupName":"b"},"status":{"phase":"InProgress","startTimestamp":"2026-12-07T20:00:00Z"}}""")
    val failed = json("""{"metadata":{"name":"r2","namespace":"velero","creationTimestamp":"2026-12-08T04:00:00Z"},"spec":{"backupName":"b"},"status":{"phase":"Failed","failureReason":"backup not found","completionTimestamp":"2026-12-08T04:00:01Z"}}""")
    val young = json("""{"metadata":{"name":"r3","namespace":"velero","creationTimestamp":"2026-12-08T05:00:00Z"},"spec":{"backupName":"b"},"status":{"phase":"InProgress","startTimestamp":"2026-12-08T05:00:00Z"}}""")
    assertEquals(
      listOf(Line("Restore", "r2", "backup not found", true, VeleroTrouble.RESTORE_FAILED), Line("Restore", "r1", "Restoring for 9 h", false, VeleroTrouble.RESTORE_STUCK)),
      velero(emptyList(), emptyList(), emptyList(), listOf(stuck, failed, young), Instant.parse("2026-12-08T05:20:00Z")),
    )
  }

  @Test
  fun aScheduleThatFailedThenStoppedIsTwoItemsWithTwoKeys() {
    val hourly = json("""{"metadata":{"name":"hourly","namespace":"velero","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"schedule":"0 * * * *"},"status":{"phase":"Enabled","lastBackup":"2026-12-08T01:00:01Z"}}""")
    val failed =
      json(
        """{"metadata":{"name":"hourly-20261208010001","namespace":"velero","creationTimestamp":"2026-12-08T01:00:01Z","labels":{"velero.io/schedule-name":"hourly"}},
        "status":{"phase":"Failed","failureReason":"upload failed","startTimestamp":"2026-12-08T01:00:01Z","completionTimestamp":"2026-12-08T01:10:00Z"}}"""
      )
    val items = VeleroModule.problems(VeleroLists(listOf(hourly), listOf(failed), emptyList(), emptyList()), Instant.parse("2026-12-08T05:20:00Z"))
    assertEquals(listOf(VeleroTrouble.BACKUP_FAILED, VeleroTrouble.SCHEDULE_LATE), items.map { it.trouble })
    assertEquals(listOf("Schedule|velero|hourly|velero", "Schedule|velero|hourly|velero|timing"), items.map { it.id.key })
  }

  @Test
  fun itemsGoBySchedule() {
    val item = VeleroModule.problems(VeleroLists(emptyList(), list("backups"), emptyList(), emptyList()), Instant.parse("2026-12-08T05:20:00Z")).first { it.name == "daily" }
    assertEquals(ItemId("Schedule", "velero", "daily", "velero"), item.id)
    assertEquals(VeleroTrouble.BACKUP_PARTIAL, item.trouble)
  }
}
