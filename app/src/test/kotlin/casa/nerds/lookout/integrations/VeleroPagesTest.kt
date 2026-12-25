package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Velero pages, on objects a Velero 1.19.0 server wrote on a throwaway kind cluster
 * (`src/test/resources/velero/`, `dev/velero/capture.py`): backups by hand and from schedules,
 * one partly failed by a hook, one refused by a read-only location, a file system backup of an
 * emptyDir, two restores. What no server made there (a data mover upload, a stuck restore) is
 * written by hand below.
 */
class VeleroPagesTest {

  private val now = Instant.parse("2026-12-08T05:20:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun list(plural: String): List<JsonObject> =
    (Json.parseToJsonElement(javaClass.getResource("/velero/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private fun named(plural: String, name: String) = list(plural).first { (it["metadata"] as JsonObject)["name"] == JsonPrimitive(name) }

  private fun withKind(kind: String, items: List<JsonObject>) = items.map { JsonObject(it + ("kind" to JsonPrimitive(kind))) }

  /** Each page words the phase in its headline: Details does not repeat it. */
  @Test
  fun everyPageTellsThePhaseInItsHeadline() {
    val pages =
      mapOf(
        "Backup" to named("backups", "media-fs2"),
        "Restore" to list("restores").first(),
        "Schedule" to list("schedules").first(),
        "BackupStorageLocation" to list("backupstoragelocations").first(),
        "PodVolumeBackup" to list("podvolumebackups").first(),
      )
    for ((kind, obj) in pages) assertEquals(kind, true, VeleroPages.of(kind, obj, now)!!.phaseTold)
    assertEquals(true, VeleroPages.of("BackupRepository", json("""{"status":{"phase":"Ready"}}"""), now)!!.phaseTold)
    // A phase a page has no words for shows as written, since Details leaves it out.
    assertEquals("Bogus", VeleroPages.repository(json("""{"status":{"phase":"Bogus"}}"""), now).en().headline)
    assertEquals(true, VeleroPages.of("VolumeSnapshotLocation", json("""{"spec":{"provider":"aws"},"status":{"phase":"Available"}}"""), now)!!.phaseTold)
  }

  @Test
  fun aFileSystemBackupThatCompleted() {
    val volumes = withKind("PodVolumeBackup", list("podvolumebackups").filter { it.toString().contains("\"media-fs2\"") })
    val page = VeleroPages.backup(named("backups", "media-fs2"), volumes, now).en()
    assertEquals("Completed", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("29/29", "items"), Stat("0", "errors"), Stat("0", "warnings"), Stat("5 s", "took")), page.stats)
    assertEquals("media", page.rows.first { it.first == "Namespaces" }.second)
    // The chips name its location and its schedule, and when it expires says how long it is kept.
    assertEquals(emptyList<String>(), page.rows.map { it.first }.filter { it in setOf("Storage location", "Schedule", "TTL") })
    assertEquals("Volumes", page.listTitle)
    val volume = page.entries.single()
    assertTrue(volume.title, volume.title.startsWith("jellyfin-") && volume.title.endsWith(" · cache"))
    assertEquals("Completed · 8 MiB / 8 MiB", volume.detail)
    assertEquals(true, volume.ok)
    assertEquals("PodVolumeBackup", volume.target!!.kind)
    assertEquals(listOf("location" to Ref("BackupStorageLocation", "velero", "default", "velero.io"), "snapshots" to Ref("VolumeSnapshotLocation", "velero", "default", "velero.io")), page.links)
  }

  @Test
  fun aScheduledBackupThatPartlyFailed() {
    val page = VeleroPages.backup(named("backups", "daily-20261208051508"), now = now).en()
    assertEquals("Partially failed", page.headline)
    assertEquals("1 error: Errors and warnings or the log tell which", page.problem)
    assertEquals(Stat("1", "error", failed = true), page.stats[1])
    assertEquals("media, home", page.rows.first { it.first == "Namespaces" }.second)
    assertEquals("1 run, 1 failed", page.rows.first { it.first == "Hooks" }.second)
    assertEquals("schedule" to Ref("Schedule", "velero", "daily", "velero.io"), page.links.first())
  }

  @Test
  fun aBackupVeleroRefused() {
    val page = VeleroPages.backup(named("backups", "offsite-try"), now = now).en()
    assertEquals("Not valid", page.headline)
    assertTrue(page.problem!!, page.problem.startsWith("backup can't be created because backup storage location offsite is currently in read-only mode\n"))
    assertEquals("location" to Ref("BackupStorageLocation", "velero", "offsite", "velero.io"), page.links.first())
  }

  @Test
  fun aScheduleListsItsBackupsWorstFirst() {
    val backups = list("backups").filter { it.toString().contains("\"velero.io/schedule-name\":\"hourly-home\"") }
    val page = VeleroPages.schedule(named("schedules", "hourly-home"), backups, now).en()
    assertEquals("Enabled", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("56 min", "next run"), Stat("3 min ago", "last backup"), Stat("2", "backups"), Stat("3 d", "kept for")), page.stats)
    assertEquals("@every 1h · Every 1 h", page.rows.first { it.first == "Cron" }.second)
    assertEquals(clockOf(Instant.parse("2026-12-08T06:16:08Z"), now).en(), page.rows.first { it.first == "Next run" }.second)
    assertTrue(page.rows.first { it.first == "Last backup" }.second.let { "ago" !in it && it.endsWith(" · Completed") })
    assertEquals("secrets", page.rows.first { it.first == "Resources left out" }.second)
    assertEquals(listOf("hourly-home-20261208051408", "hourly-home-20261208051643"), page.entries.map { it.title })
    assertEquals(Entry("hourly-home-20261208051408", "Partially failed · 5 min ago · 1 error", ok = false, target = Ref("Backup", "velero", "hourly-home-20261208051408", "velero.io")), page.entries.first())
    assertEquals(true, page.entries.last().ok)
  }

  @Test
  fun aScheduleSaysWhatNowSaysOfItsBackups() {
    val backups = list("backups").filter { it.toString().contains("\"velero.io/schedule-name\":\"daily\"") }
    val page = VeleroPages.schedule(named("schedules", "daily"), backups, now).en()
    assertEquals("Needs a look", page.headline)
    assertEquals("2 backups failed in the last day, the last 4 min ago", page.problem)
    assertEquals(Stat("4 min ago", "last backup", warn = true), page.stats[1])
  }

  @Test
  fun backupsSyncedFromTheLocationGoByWhenTheyStarted() {
    // A backup synced from its storage location is created at the sync: its start says when it ran.
    fun backup(name: String, created: String, started: String, phase: String) =
      json(
        """{"metadata":{"name":"$name","namespace":"velero","creationTimestamp":"$created","labels":{"velero.io/schedule-name":"nightly"}},
        "status":{"phase":"$phase","startTimestamp":"$started","completionTimestamp":"$started"}}"""
      )
    val schedule = json("""{"metadata":{"name":"nightly","namespace":"velero","creationTimestamp":"2026-11-01T00:00:00Z"},"spec":{"schedule":"0 2 * * *"},"status":{"phase":"Enabled","lastBackup":"2026-12-08T02:00:01Z"}}""")
    val synced = backup("nightly-old", "2026-12-08T05:10:00Z", "2026-12-01T02:00:01Z", "Completed")
    val last = backup("nightly-new", "2026-12-08T02:00:01Z", "2026-12-08T02:00:01Z", "PartiallyFailed")
    val page = VeleroPages.schedule(schedule, listOf(synced, last), now).en()
    assertEquals(clockOf(Instant.parse("2026-12-08T02:00:01Z"), now).en() + " · Partially failed", page.rows.first { it.first == "Last backup" }.second)
  }

  @Test
  fun backupsThatCouldNotBeReadAreNotCounted() {
    fun counted(backups: List<JsonObject>?) = VeleroPages.schedule(named("schedules", "daily"), backups, now).en().stats.any { it.label == "backups" }
    assertTrue(counted(emptyList()))
    assertFalse(counted(null))
  }

  @Test
  fun schedulesPausedOrUnread() {
    val paused = VeleroPages.schedule(named("schedules", "weekly-offsite"), now = now).en()
    assertEquals("Paused", paused.headline)
    assertEquals(Stat("paused", "next run"), paused.stats.first())
    assertEquals("30 3 * * 0 · Every Sunday at 03:30 UTC", paused.rows.first { it.first == "Cron" }.second)
    val broken = VeleroPages.schedule(named("schedules", "broken"), now = now).en()
    assertEquals("Not valid", broken.headline)
    // Velero has not validated it yet: it is not enabled yet.
    val fresh = VeleroPages.schedule(json("""{"metadata":{"name":"new","namespace":"velero"},"spec":{"schedule":"0 2 * * *"}}"""), now = now).en()
    assertEquals("Waiting to start", fresh.headline)
    assertEquals("invalid schedule: end of range (61) above maximum (59): \"61\"", broken.problem)
  }

  @Test
  fun theNextRunFollowsVeleroRule() {
    // Never run: counted from its creation; after a backup: from the backup.
    val daily = named("schedules", "daily")
    assertEquals(Instant.parse("2026-12-09T02:00:00Z"), VeleroPages.nextRun(daily))
    assertNull(VeleroPages.nextRun(named("schedules", "weekly-offsite")))
    assertNull(VeleroPages.nextRun(named("schedules", "broken")))
    val fresh = json("""{"metadata":{"name":"n","namespace":"velero","creationTimestamp":"2026-12-08T01:00:00Z"},"spec":{"schedule":"0 2 * * *"}}""")
    assertEquals(Instant.parse("2026-12-08T02:00:00Z"), VeleroPages.nextRun(fresh))
  }

  @Test
  fun comingUpTellsTheBackupsOfTheHour() {
    val runs = VeleroPages.runsAhead(list("schedules"), now)
    assertEquals(listOf(ComingUp.Run("Schedule", "velero", "hourly-home", Instant.parse("2026-12-08T06:16:08Z"), "velero.io")), runs)
    assertEquals(emptyList<ComingUp.Run>(), VeleroPages.runsAhead(list("schedules"), Instant.parse("2026-12-08T04:00:00Z")))
  }

  @Test
  fun storageLocations() {
    val ok = VeleroPages.location(named("backupstoragelocations", "default"), now).en()
    assertEquals("Available", ok.headline)
    assertNull(ok.problem)
    assertEquals(Stat("yes", "default"), ok.stats.first())
    assertEquals("velero", ok.rows.first { it.first == "Bucket" }.second)
    assertEquals("checksumAlgorithm: \nregion: minio\ns3ForcePathStyle: true\ns3Url: http://minio.velero.svc:9000", ok.rows.first { it.first == "Config" }.second)
    assertEquals(ObjectFacts.moment(Instant.parse("2026-12-08T05:16:08Z"), now).en(), ok.rows.first { it.first == "Last sync" }.second)
    val down = VeleroPages.location(named("backupstoragelocations", "offsite"), now).en()
    assertEquals("Unavailable", down.headline)
    assertTrue(down.problem!!, down.problem.contains("NoSuchBucket"))
    assertEquals(Stat("ReadOnly", "access"), down.stats[1])
    assertEquals("missing-bucket/lab", down.rows.first { it.first == "Bucket" }.second)
  }

  @Test
  fun aRestoreIntoAnotherNamespace() {
    val volumes = withKind("PodVolumeRestore", list("podvolumerestores"))
    val page = VeleroPages.restore(named("restores", "media-copy"), volumes, now).en()
    assertEquals("Completed", page.headline)
    assertEquals("media → media-copy", page.rows.first { it.first == "Namespace mapping" }.second)
    assertEquals("media-fs2", page.rows.first { it.first == "Backup" }.second)
    assertEquals(listOf("backup" to Ref("Backup", "velero", "media-fs2", "velero.io"), "namespace" to Ref("Namespace", null, "media-copy")), page.links)
    assertEquals(Stat("9/9", "items"), page.stats.first())
    assertEquals("PodVolumeRestore", page.entries.single().target!!.kind)
  }

  @Test
  fun aRestoreIsFollowedToItsEnd() {
    val follow = VeleroWrites.Restore("velero", "b", "b-1").follow
    fun at(status: String) = json("""{"metadata":{"name":"b-1","namespace":"velero"},"spec":{"backupName":"b"},"status":{$status}}""")
    assertEquals("Restore b-1 created", follow.going.en())
    assertFalse(follow.taken(at("")))
    assertNull(follow.on(at("")))
    val running = at(""""phase":"InProgress","progress":{"totalItems":120,"itemsRestored":40}""")
    assertTrue(follow.taken(running))
    assertEquals("Restoring, 40 of 120", follow.on(running)!!.en())
    assertNull(follow.ended(running))
    assertEquals("its items are not counted yet", "Restoring", follow.on(at(""""phase":"InProgress""""))!!.en())
    fun end(status: String) = follow.ended(at(status))!!.let { Triple(it.text.en(), it.trouble, it.waits) }
    assertEquals(Triple("Restore completed", false, false), end(""""phase":"Completed","progress":{"totalItems":120,"itemsRestored":120}"""))
    assertEquals(Triple("Restore completed with 12 warnings: what exists already is kept as it is", false, true), end(""""phase":"Completed","warnings":12"""))
    assertEquals(Triple("Restored in part: 1 error", true, false), end(""""phase":"PartiallyFailed","errors":1"""))
    assertEquals(Triple("backup b not found", true, false), end(""""phase":"FailedValidation","validationErrors":["backup b not found"]"""))
  }

  @Test
  fun aRestoreWithWarningsSaysThatWhatExistsIsKept() {
    fun page(policy: String) = VeleroPages.restore(json("""{"metadata":{"name":"r","namespace":"velero"},"spec":{"backupName":"b"$policy},"status":{"phase":"Completed","warnings":3}}"""), now = now).en()
    assertEquals("What exists already is kept as it is. Errors and warnings names each.", page("").rows.first { it.first == "Warnings" }.second)
    assertTrue("this one writes over", page(""","existingResourcePolicy":"update"""").rows.none { it.first == "Warnings" })
  }

  @Test
  fun aRestoreThatDoesNotEnd() {
    val stuck = json("""{"metadata":{"name":"r","namespace":"velero","creationTimestamp":"2026-12-07T20:00:00Z"},"spec":{"backupName":"b"},"status":{"phase":"InProgress","startTimestamp":"2026-12-07T20:00:00Z","progress":{"itemsRestored":3,"totalItems":40}}}""")
    val page = VeleroPages.restore(stuck, now = now).en()
    assertEquals("Restoring", page.headline)
    assertEquals("Restoring for 9 h", page.problem)
    assertEquals(Stat("9 h", "running for", warn = true), page.stats.last())
  }

  @Test
  fun aRepositoryAndAVolume() {
    val repo = VeleroPages.repository(named("backuprepositories", "media-default-kopia"), now).en()
    assertEquals("Ready", repo.headline)
    assertEquals(Stat("kopia", "type"), repo.stats.first())
    assertEquals("media", repo.rows.first { it.first == "Volumes of" }.second)
    val upload =
      json(
        """{"metadata":{"name":"b-xk2","namespace":"velero","labels":{"velero.io/backup-name":"b"},"ownerReferences":[{"kind":"Backup","name":"b"}]},
        "spec":{"sourcePVC":"library","sourceNamespace":"media","snapshotType":"CSI","backupStorageLocation":"default"},
        "status":{"phase":"Failed","message":"error to expose snapshot","node":"worker-1","progress":{"bytesDone":1048576,"totalBytes":4194304}}}"""
      )
    val page = VeleroPages.volume("DataUpload", upload, now).en()
    assertEquals("Failed", page.headline)
    assertEquals("error to expose snapshot", page.problem)
    assertEquals(Stat("25 %", "copied"), page.stats.first())
    assertEquals("media/library", page.rows.first { it.first == "Claim" }.second)
    assertEquals(Ref("Backup", "velero", "b", "velero.io"), page.links.first().second)
    assertEquals(Ref("PersistentVolumeClaim", "media", "library"), page.links.first { it.first == "claim" }.second)
  }

  @Test
  fun longNamesAreCutInLabelsAsVeleroCutsThem() {
    assertEquals("daily", VeleroPages.labelValue("daily"))
    val long = "a".repeat(70)
    assertEquals(63, VeleroPages.labelValue(long).length)
    assertEquals("a".repeat(57), VeleroPages.labelValue(long).take(57))
  }
}
