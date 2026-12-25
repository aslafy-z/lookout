package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LonghornTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private val samples = Json.parseToJsonElement(File("src/test/resources/longhorn/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun condition(type: String, status: String, reason: String = "", message: String = "", since: String = "2026-12-24T20:00:00Z") =
    """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$since"}"""

  private fun volume(robustness: String, vararg conditions: String, state: String = "attached", degraded: String = "", made: String = "2026-12-01T09:00:00Z", more: String = "", standby: Boolean = false) =
    json(
      """{"metadata":{"namespace":"longhorn-system","name":"pvc-1","creationTimestamp":"$made"$more},"spec":{"numberOfReplicas":2,"dataLocality":"best-effort"},""" +
        """"status":{"state":"$state","isStandby":$standby,"robustness":"$robustness","lastDegradedAt":"$degraded","conditions":[${conditions.joinToString()}]}}"""
    )

  private fun said(volume: JsonObject) = Longhorn.standing(volume, now).let { listOf(it.said?.en(), it.why?.en(), it.health, it.trouble) }

  @Test
  fun aVolumeSaysHowItsDataIs() {
    val full = condition("Scheduled", "False", "ReplicaSchedulingFailure", "insufficient storage")
    assertEquals(listOf("Healthy", null, null, null), said(volume("healthy", condition("Scheduled", "True"))))
    assertEquals(listOf("Not in use", null, null, null), said(volume("unknown", state = "detached")))
    assertEquals(listOf(null, null, null, null), said(volume("unknown", state = "attaching")))
    assertEquals(listOf("Its data cannot be read", "No copy of it works, or its engine stopped", PageHealth.FAIL, Reason.FAILING), said(volume("faulted", full, state = "detached")))
    assertEquals("Its restore from a backup failed", said(volume("faulted", condition("Restore", "False", "RestoreFailure")))[1])
    assertEquals(listOf("Being restored from a backup", null, PageHealth.PENDING, null), said(volume("degraded", condition("Restore", "True", "RestoreInProgress"))))
    assertEquals(listOf("Its copies have no place yet", "No disk takes a new copy: insufficient storage", PageHealth.WARN, Reason.DEGRADED), said(volume("unknown", full, state = "detached")))
  }

  @Test
  fun aLocalCopyWithNoPlaceIsNotOneOfThoseAskedFor() {
    val local = condition("Scheduled", "False", "LocalReplicaSchedulingFailure", "insufficient storage")
    assertEquals(listOf("Healthy", null, null, null), said(volume("healthy", local)))
    assertEquals("the lost copy may find a place elsewhere", listOf("Fewer copies than asked for (2)", null, PageHealth.PENDING, null), said(volume("degraded", local, degraded = "2026-12-24T23:40:00Z")))
  }

  @Test
  fun aStandbyVolumeIsAlwaysRestoringAndStillTellsItsCopies() {
    val follows = condition("Restore", "True", "RestoreInProgress")
    assertEquals(listOf("Standby: follows the backups of another volume", null, null, null), said(volume("healthy", follows, standby = true)))
    assertEquals(listOf("Fewer copies than asked for (2)", null, PageHealth.WARN, Reason.DEGRADED), said(volume("degraded", follows, degraded = "2026-12-24T23:20:00Z", standby = true)))
  }

  @Test
  fun aRestoreThatIsTriedAgainSaysWhy() {
    val error = "Restore is being retried after an engine-level error: no such backup"
    val retried = condition("Restore", "True", "RestoreInProgress", error)
    assertEquals(listOf("Being restored from a backup", error, PageHealth.WARN, null), said(volume("degraded", retried)))
    assertEquals(listOf("Standby: follows the backups of another volume", error, PageHealth.WARN, null), said(volume("healthy", retried, standby = true)))
  }

  @Test
  fun aVolumeShortOfACopyIsGivenTheTimeToGetItBack() {
    val full = condition("Scheduled", "False", "ReplicaSchedulingFailure", "insufficient storage")
    assertEquals(listOf("Fewer copies than asked for (2)", null, PageHealth.PENDING, null), said(volume("degraded", degraded = "2026-12-24T23:40:00Z")))
    assertEquals(listOf("Fewer copies than asked for (2)", null, PageHealth.WARN, Reason.DEGRADED), said(volume("degraded", degraded = "2026-12-24T23:20:00Z")))
    assertEquals("no disk will do, so waiting is no use", Reason.DEGRADED, said(volume("degraded", full, degraded = "2026-12-24T23:40:00Z"))[3])
    assertNull("just made", said(volume("degraded", full, degraded = "2026-12-24T23:58:00Z", made = "2026-12-24T23:57:00Z"))[3])
  }

  private fun replica(name: String, node: String, healthy: String = "2026-12-01T09:01:00Z", failed: String = "") =
    json(
      """{"metadata":{"namespace":"longhorn-system","name":"pvc-0d2f7f0e-r-$name"},"spec":{"volumeName":"pvc-0d2f7f0e","nodeID":"$node","diskPath":"/var/lib/longhorn/","healthyAt":"$healthy","failedAt":"$failed"}}"""
    )

  @Test
  fun aVolumeListsItsCopies() {
    val replicas = listOf(replica("bbbb", "worker-2", healthy = ""), replica("aaaa", "worker-1"), replica("cccc", "worker-3", failed = "2026-12-24T22:00:00Z"), replica("dddd", "", healthy = ""))
    val page = Longhorn.volume(samples.getValue("Volume"), now, replicas, samples.getValue("Engine"))
    assertEquals(listOf("1 of 3" to "copies up to date", "10.0 GiB" to "size"), page.en().stats.map { it.value to it.label })
    assertEquals(
      listOf(
        Triple("pvc-0d2f7f0e-r-dddd", "No disk can take it", null),
        Triple("worker-1", "/var/lib/longhorn/", true),
        Triple("worker-2", "Being rebuilt, 43% · /var/lib/longhorn/", null),
        Triple("worker-3", "Failed 2 h ago · /var/lib/longhorn/", false),
      ),
      copies(page).entries.map { Triple(it.title, it.detail?.en(), it.ok) },
    )
    assertEquals("Each copy takes" to "3.0 GiB", page.rows.first().let { (label, value) -> label.en() to value.en() })
    assertEquals(listOf(Ref("PersistentVolumeClaim", "shop", "data-db-0"), Ref("Node", null, "worker-1")), page.links.map { it.second })
    val unread = copies(Longhorn.volume(samples.getValue("Volume"), now, replicas = null))
    assertEquals("not read is not none", listOf("Replica") to null, unread.unread to unread.empty)
    assertEquals("It has no copy.", copies(Longhorn.volume(samples.getValue("Volume"), now, replicas = emptyList())).empty?.en())
  }

  private fun copies(page: KindPage): EntryList = page.lists.first { it.key == "copies" }

  private fun taken(name: String, label: String, value: String = "enabled", backup: String = "", state: String = "attached") =
    json("""{"metadata":{"namespace":"longhorn-system","name":"$name","labels":{"$label":"$value"}},"status":{"state":"$state","lastBackupAt":"$backup"}}""")

  @Test
  fun aRecurringJobTellsWhatItDoesAndTheVolumesItTakes() {
    val job = samples.getValue("RecurringJob")
    val volumes =
      listOf(
        samples.getValue("Volume"),
        taken("other", "recurring-job.longhorn.io/weekly"),
        taken("off", "recurring-job.longhorn.io/daily", value = "disabled"),
        taken("new", "recurring-job.longhorn.io/daily", state = "detached"),
        taken("old", "recurring-job-group.longhorn.io/default", backup = "2026-12-20T00:00:00Z"),
      )
    val page = Longhorn.job(job, now, volumes)
    assertEquals(listOf("Task" to "Backup", "Schedule" to "Every day at 03:00 UTC · 0 3 * * *", "Keeps" to "The last 7", "Groups" to "default"), page.rows.map { (label, value) -> label.en() to value.en() })
    assertEquals(listOf(Ref("CronJob", "longhorn-system", "daily")), page.links.map { it.second })
    assertEquals(
      listOf("new" to "No backup yet · Not in use", "old" to "Last backup 5 d ago", "shop/data-db-0" to "Last backup 21 h ago"),
      page.lists.single().entries.map { it.title to it.detail?.en() },
    )
    assertEquals(Ref("Volume", "longhorn-system", "pvc-0d2f7f0e", Longhorn.GROUP), page.lists.single().entries.last().target)
    assertEquals("No volume has it, nor one of its groups.", Longhorn.job(job, now, emptyList()).lists.single().empty?.en())
    assertEquals("not read is not none", listOf("Volume") to null, Longhorn.job(job, now).lists.single().let { it.unread to it.empty })
  }

  @Test
  fun aJobThatTakesNoBackupSaysNothingOfThem() {
    fun job(spec: String, vararg volumes: JsonObject) = Longhorn.job(json("""{"metadata":{"namespace":"longhorn-system","name":"j"},"spec":{$spec}}"""), now, volumes.toList())
    fun words(page: KindPage) = page.rows.map { it.second.en() }
    val trim = job(""""task":"filesystem-trim","cron":"0 4 * * 0","retain":3""", taken("v", "recurring-job.longhorn.io/j"))
    assertEquals(listOf("Gives unused space back", "Every Sunday at 04:00 UTC · 0 4 * * 0"), words(trim))
    assertEquals(listOf("v" to null), trim.lists.single().entries.map { it.title to it.detail })
    assertEquals(listOf("Snapshot", "Those under 30 d old"), words(job(""""task":"snapshot","retain":0,"retentionPolicy":"age-based","retainAge":"720h0m0s"""")))
    val system = job(""""task":"system-backup","retain":1""", taken("v", "recurring-job.longhorn.io/j"))
    assertEquals(listOf("Backup of Longhorn itself", "The last one") to 0, words(system) to system.lists.size)
    assertEquals("a task of a later version", listOf("snapshot-group"), words(job(""""task":"snapshot-group"""")))
  }

  @Test
  fun aVolumeListsTheRecurringJobsThatTakeIt() {
    fun jobs(volume: JsonObject, jobs: List<JsonObject>?) = Longhorn.volume(volume, now, emptyList(), jobs = jobs).lists.first { it.key == "jobs" }
    val all = listOf(samples.getValue("RecurringJob"), json("""{"metadata":{"namespace":"longhorn-system","name":"weekly"},"spec":{"task":"snapshot-delete","cron":"5 4 1,15 * *"}}"""))
    val entry = jobs(samples.getValue("Volume"), all).entries.single()
    assertEquals(listOf("daily", "Backup · Every day at 03:00 UTC", Ref("RecurringJob", "longhorn-system", "daily", Longhorn.GROUP)), listOf(entry.title, entry.detail?.en(), entry.target))
    assertEquals("a schedule with no short words is as written", listOf("Deletes old snapshots · 5 4 1,15 * *"), jobs(taken("v", "recurring-job.longhorn.io/weekly"), all).entries.map { it.detail?.en() })
    assertEquals("No recurring job takes it.", jobs(volume("healthy"), all).empty?.en())
    assertEquals(listOf("RecurringJob") to null, jobs(volume("healthy"), null).let { it.unread to it.empty })
  }

  @Test
  fun thePageOfARecurringJobReadsTheVolumesOfItsNamespace() {
    val paths = CopyOnWriteArrayList<String>()
    server.dispatcher = { request ->
      paths += request.url.encodedPath
      MockResponse(body = """{"items":[${samples.getValue("Volume")}]}""")
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject(Longhorn.GROUP, "RecurringJob", "longhorn-system", "daily", emptyList()) { samples.getValue("RecurringJob") }
    fun page() = runBlocking { withTimeout(10_000) { LonghornModule.page(of, kube) { _, _ -> "v1beta2" } } }?.lists?.single()
    assertEquals(listOf("shop/data-db-0"), page()?.entries?.map { it.title })
    assertEquals(listOf("/apis/longhorn.io/v1beta2/namespaces/longhorn-system/volumes"), paths.toList())
    server.dispatcher = { MockResponse(code = 403, body = "{}") }
    assertEquals(listOf("Volume") to null, page()?.let { it.unread to it.empty })
  }

  @Test
  fun aMachineTellsWhatEachDiskHasLeft() {
    val page = Longhorn.node(samples.getValue("Node"))
    assertEquals("A disk that cannot be used" to PageHealth.WARN, page.headline?.en() to page.health)
    assertEquals(
      listOf(
        listOf("/mnt/ssd", null, "failed to get disk config: no such file or directory", false, false),
        listOf("/mnt/usb", "50.0 GiB free of 100.0 GiB · closed to new copies", null, true, false),
        listOf("/var/lib/longhorn/", "20.0 GiB free of 100.0 GiB · 2 copies · too full for new copies", null, true, true),
      ),
      page.entries.map { listOf(it.title, it.detail?.en(), it.lines?.en(), it.ok, it.look) },
    )
    val down = Longhorn.node(json("""{"metadata":{"name":"w"},"spec":{"allowScheduling":false},"status":{"conditions":[${condition("Ready", "False", "ManagerPodMissing", "Manager pod is missing")}]}}"""))
    assertEquals(listOf("Longhorn does not run here", "Manager pod is missing", "Closed to new copies"), listOf(down.headline, down.problem, down.stopped).map { it?.en() })
  }

  @Test
  fun aStoreAndABackupSayWhetherTheyCanBeUsed() {
    val out = Longhorn.target(samples.getValue("BackupTarget"), now)
    assertEquals(listOf("Does not answer", "failed to list system backups in s3://backups@eu-west-1/: timeout"), listOf(out.headline?.en(), out.problem?.en()))
    assertEquals(listOf(Ref("Secret", "longhorn-system", "backup-key")), out.links.map { it.second })
    val none = Longhorn.target(json("""{"spec":{"backupTargetURL":""},"status":{"conditions":[${condition("Unavailable", "True", "Unavailable", "backup target URL is empty")}]}}"""), now)
    assertEquals(listOf("No address: nothing can be backed up", null, null), listOf(none.headline?.en(), none.problem, none.health))
    val done = Longhorn.backup(samples.getValue("Backup"), now)
    assertEquals(listOf("Complete", null), listOf(done.headline?.en(), done.health))
    assertEquals(listOf("3.0 GiB" to "size", "100 MiB" to "sent"), done.en().stats.map { it.value to it.label })
    val failed = Longhorn.backup(json("""{"status":{"state":"Error","error":"no space left in the bucket"}}"""), now)
    assertEquals(listOf("Failed", "no space left in the bucket", PageHealth.FAIL), listOf(failed.headline?.en(), failed.problem?.en(), failed.health))
  }

  @Test
  fun nowTellsWhatAPersonShouldLookAt() {
    val volumes = listOf(samples.getValue("Volume"), volume("faulted", state = "detached"), volume("healthy"), volume("faulted", more = ""","deletionTimestamp":"2026-12-24T23:00:00Z""""))
    val items = LonghornModule.problems(LonghornLists(volumes, listOf(samples.getValue("Node")), listOf(samples.getValue("BackupTarget"))), now)
    assertEquals(
      listOf(
        listOf("pvc-1", null, "Its data cannot be read\nNo copy of it works, or its engine stopped", true),
        listOf("default", "Longhorn backup store default", "failed to list system backups in s3://backups@eu-west-1/: timeout", false),
        listOf("worker-1", null, "Longhorn cannot use the disk at /mnt/ssd: failed to get disk config: no such file or directory", false),
        listOf("pvc-0d2f7f0e", "shop/data-db-0", "Fewer copies than asked for (3)\nNo disk takes a new copy: insufficient storage", false),
      ),
      items.map { listOf(it.name, it.title?.en(), it.message.en(), it.failing) },
    )
    assertEquals("Degraded" to "2026-12-24T22:00:00Z", items.last().event?.let { it.said.en() to it.at })
    val young = json("""{"metadata":{"name":"w"},"spec":{},"status":{"conditions":[${condition("Ready", "True")}],"diskStatus":{"d":{"diskPath":"/d","conditions":[${condition("Ready", "False", since = "2026-12-24T23:58:00Z")}]}}}}""")
    val behind = json("""{"metadata":{"name":"w"},"spec":{},"status":{"conditions":[${condition("Ready", "False")}],"diskStatus":{"d":{"diskPath":"/d","conditions":[${condition("Ready", "False")}]}}}}""")
    assertTrue("a machine that is down has its own item", LonghornModule.problems(LonghornLists(emptyList(), listOf(young, behind)), now).isEmpty())
  }

  private val asked = CopyOnWriteArrayList<String>()
  private val server =
    FakeServer().apply {
      dispatcher = { request ->
        asked += "${request.url.encodedPath} ${request.url.queryParameter("fieldSelector")}"
        MockResponse(body = JsonObject(mapOf("items" to JsonArray(listOf(samples.getValue("Volume"))))).toString())
      }
    }

  private fun about(kind: String, obj: String, vararg found: IntegrationKind): EntryList? {
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject("", kind, "shop".takeIf { kind == "PersistentVolumeClaim" }, "data", found.map { Integration(it, raw("")) }) { json(obj) }
    return runBlocking { withTimeout(10_000) { LonghornModule.about(of, kube) { _, _ -> "v1beta2" } } }
  }

  @Test
  fun aClaimSaysHowItsVolumeIs() {
    fun claim(driver: String) = """{"metadata":{"annotations":{"volume.kubernetes.io/storage-provisioner":"$driver"}},"spec":{"volumeName":"pvc-0d2f7f0e"}}"""
    val volume = """{"spec":{"csi":{"driver":"driver.longhorn.io","volumeHandle":"pvc-0d2f7f0e"}}}"""
    assertNull("Longhorn is not in the cluster", about("PersistentVolumeClaim", claim(Longhorn.DRIVER)))
    assertNull("another driver made it", about("PersistentVolumeClaim", claim("ebs.csi.aws.com"), IntegrationKind.LONGHORN))
    assertNull("not bound yet", about("PersistentVolumeClaim", claim(Longhorn.DRIVER).replace("pvc-0d2f7f0e", ""), IntegrationKind.LONGHORN))
    assertTrue(asked.isEmpty())
    for (entry in listOf(about("PersistentVolumeClaim", claim(Longhorn.DRIVER), IntegrationKind.LONGHORN), about("PersistentVolume", volume, IntegrationKind.LONGHORN)).map { it?.entries?.single() }) {
      assertEquals("Fewer copies than asked for (3) · No disk takes a new copy: insufficient storage", entry?.detail?.en())
      assertEquals(Ref("Volume", "longhorn-system", "pvc-0d2f7f0e", Longhorn.GROUP) to true, entry?.target to entry?.look)
    }
    assertEquals(setOf("/apis/longhorn.io/v1beta2/volumes metadata.name=pvc-0d2f7f0e"), asked.toSet())
    server.dispatcher = { MockResponse(code = 403, body = "{}") }
    val refused = about("PersistentVolumeClaim", claim(Longhorn.DRIVER), IntegrationKind.LONGHORN)
    assertEquals(listOf("Volume") to 0, refused?.unread to refused?.entries?.size)
  }

  @Test
  fun theDeleteOfAVolumeOrABackupSaysWhatGoes() {
    fun warned(kind: String, group: String = Longhorn.GROUP) = LonghornModule.deletes(kind, group)?.let { it.typed to it.warning?.en().orEmpty().substringBefore(",") }
    assertEquals(true to "Its data goes with every copy of it", warned("Volume"))
    assertEquals(true to "The backup is also deleted from its store", warned("Backup"))
    assertEquals(true to "Every backup of this volume is also deleted from its store", warned("BackupVolume"))
    assertNull(warned("Node"))
    val job = LonghornModule.deletes("RecurringJob", Longhorn.GROUP)
    assertEquals("Longhorn takes it off its volumes. The snapshots and backups it made stay, and no job deletes the old ones any more.", job?.note?.en())
    assertEquals(null to false, job?.warning to job?.typed)
    assertNull("the backup of another tool", warned("Backup", "velero.io"))
  }

  @Test
  fun aBackupLabeledToStayInItsStoreIsNotToldAsLost() {
    fun sheet(kind: String, labels: String): ModuleDelete? {
      server.dispatcher = { MockResponse(body = """{"metadata":{"name":"b","labels":{$labels}}}""") }
      val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
      return runBlocking { withTimeout(10_000) { LonghornModule.deleted(kube, kind, Longhorn.GROUP, "u", "/apis/longhorn.io/v1beta2/namespaces/longhorn-system/x/b") } }
    }
    val label = """"longhorn.io/delete-custom-resource-only":"true""""
    for (kind in listOf("Backup", "BackupVolume")) {
      assertEquals(LonghornModule.deletes(kind, Longhorn.GROUP), sheet(kind, ""))
      val kept = sheet(kind, label)
      assertEquals(listOf(null, "It stays in its store: a label asks Longhorn to delete this object only.", false), listOf(kept?.warning, kept?.note?.en(), kept?.typed))
    }
    assertEquals("a volume has no copy in a store", LonghornModule.deletes("Volume", Longhorn.GROUP), sheet("Volume", label))
  }

  @Test
  fun theDeleteOfItsNamespaceCountsTheDataThatGoes() {
    val kept = json("""{"metadata":{"name":"kept","labels":{"longhorn.io/delete-custom-resource-only":"true"}}}""")
    val gone = json("""{"metadata":{"name":"gone"}}""")
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val counts = LonghornModule.reaching.associate { kind -> kind.kind to runBlocking { kind.count(kube, listOf(kept, gone), "longhorn-system") } }
    assertEquals(mapOf("Volume" to 2, "Backup" to 1, "BackupVolume" to 1), counts)
  }
}
