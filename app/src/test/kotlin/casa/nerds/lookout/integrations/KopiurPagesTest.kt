package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ClaimRef
import casa.nerds.lookout.kube.KindPageEn
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Volume
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.page.PageHealth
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
 * The Kopiur pages, on objects Kopiur 0.11.4 wrote on a throwaway kind cluster
 * (`src/test/resources/kopiur/`, `dev/kopiur/capture.py`): scheduled and manual snapshots of a
 * claim into an S3 repository, one schedule whose hook fails, one whose claim is missing, one
 * waiting on credentials of a ClusterRepository, a suspended schedule on a repository that
 * failed, two restores, maintenance and both replications. Read a minute after the capture.
 */
class KopiurPagesTest {

  private val now = Instant.parse("2026-12-09T01:23:00Z")

  private fun list(plural: String): List<JsonObject> =
    (Json.parseToJsonElement(javaClass.getResource("/kopiur/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private fun named(plural: String, name: String) = list(plural).first { (it["metadata"] as JsonObject)["name"] == JsonPrimitive(name) }

  private fun labelled(label: String, value: String) = list("snapshots").filter { ((it["metadata"] as JsonObject)["labels"] as? JsonObject)?.get(label) == JsonPrimitive(value) }

  private fun row(page: KindPageEn, label: String) = page.rows.first { it.first == label }.second

  @Test
  fun aScheduleThatRuns() {
    val page = KopiurPages.schedule(named("snapshotschedules", "photos-hourly"), labelled(KopiurPages.SCHEDULE_LABEL, "photos-hourly"), now).en()
    assertEquals("Active", page.headline)
    assertNull(page.problem)
    assertEquals(Stat("17 min", "next run"), page.stats[0])
    assertEquals(Stat("2", "snapshots"), page.stats[2])
    assertEquals(3, page.stats.size)
    assertEquals("*/20 * * * * · Every 20 min", row(page, "Cron"))
    assertTrue(row(page, "Last run"), row(page, "Last run").endsWith(" · Completed"))
    assertEquals("Snapshots", page.listTitle)
    assertEquals(listOf("photos-hourly-20261209012000", "photos-hourly-20261209010959"), page.entries.map { it.title })
    assertTrue(page.entries.first().detail!!, page.entries.first().detail!!.startsWith("Completed · ") && page.entries.first().detail!!.endsWith(" · 8 MiB"))
    assertEquals(listOf("policy" to Ref("SnapshotPolicy", "media", "photos", KopiurPages.GROUP), "last snapshot" to Ref("Snapshot", "media", "photos-hourly-20261209012000", KopiurPages.GROUP)), page.links)
  }

  @Test
  fun aScheduleWhoseHookFails() {
    val page = KopiurPages.schedule(named("snapshotschedules", "notes-often"), labelled(KopiurPages.SCHEDULE_LABEL, "notes-often"), now).en()
    assertEquals("Needs a look", page.headline)
    assertTrue(page.problem!!, page.problem.startsWith("1 snapshot failed in the last day, "))
    assertEquals(false, page.entries.single().ok)
  }

  @Test
  fun aScheduleWhosePolicyDoesNotExist() {
    val obj = named("snapshotschedules", "photos-hourly")
    val page = KopiurPages.schedule(obj, now = now.plusSeconds(8L * 86400), policyGone = true)
    // Its next run is late too: the missing policy is why.
    assertEquals("Blocked" to "SnapshotPolicy photos does not exist: this schedule takes no snapshot", page.en().headline to page.en().problem)
    assertEquals(PageHealth.FAIL, PageHealth.of(page.health, page.problem))
    assertTrue(page.links.none { it.second.kind == "SnapshotPolicy" })
    val suspended = named("snapshotschedules", "archive-weekly")
    assertNull(KopiurPages.scheduleTrouble(suspended, now.plusSeconds(8L * 86400), policyGone = true))
  }

  @Test
  fun aSuspendedSchedule() {
    val page = KopiurPages.schedule(named("snapshotschedules", "archive-weekly"), now = now).en()
    assertEquals("Suspended", page.headline)
    assertEquals(Stat("suspended", "next run"), page.stats[0])
    assertEquals("Europe/Paris", row(page, "Time zone"))
    assertEquals("30 3 * * 0 · Every Sunday at 03:30 Europe/Paris", row(page, "Cron"))
    assertNull(KopiurPages.scheduleTrouble(named("snapshotschedules", "archive-weekly"), now.plusSeconds(30L * 86400)))
  }

  /** The pages whose headline words the phase: Details does not repeat it. The others keep it there. */
  @Test
  fun aPageWhoseHeadlineIsThePhaseTellsItOnce() {
    val told = mapOf("Snapshot" to "snapshots", "Restore" to "restores", "Repository" to "repositories", "ClusterRepository" to "clusterrepositories", "RepositoryReplication" to "repositoryreplications", "SnapshotReplication" to "snapshotreplications")
    for ((kind, plural) in told) assertTrue(kind, KopiurPages.of(kind, list(plural).first(), now)!!.phaseTold)
    // A phase the page has no words for shows as written, since Details leaves it out.
    assertEquals("Bogus", KopiurPages.replication("RepositoryReplication", Json.parseToJsonElement("""{"status":{"phase":"Bogus"}}""").jsonObject, now).en().headline)
    for ((kind, plural) in mapOf("SnapshotSchedule" to "snapshotschedules", "SnapshotPolicy" to "snapshotpolicies", "Maintenance" to "maintenances")) assertFalse(kind, KopiurPages.of(kind, list(plural).first(), now)!!.phaseTold)
  }

  @Test
  fun aSnapshotThatSucceeded() {
    val page = KopiurPages.snapshot(named("snapshots", "photos-hourly-20261209010959"), now, job = true).en()
    assertEquals("Completed", page.headline)
    assertNull(page.problem)
    assertEquals(Stat("8 MiB", "size"), page.stats[0])
    assertEquals(Stat("42", "files"), page.stats[1])
    assertEquals("by its schedule", row(page, "Made"))
    assertEquals("ce6c753c1bc33d256ed5c621639a3e69", row(page, "Kopia snapshot"))
    assertEquals("photos@media:/pvc/photos-data", row(page, "Kopia identity"))
    assertEquals("Delete", row(page, "On delete"))
    assertEquals("Snapshot created: ce6c753c1bc33d256ed5c621639a3e69", row(page, "Log tail"))
    assertEquals(
      listOf(
        "schedule" to Ref("SnapshotSchedule", "media", "photos-hourly", KopiurPages.GROUP),
        "policy" to Ref("SnapshotPolicy", "media", "photos", KopiurPages.GROUP),
        "repository" to Ref("Repository", "media", "primary", KopiurPages.GROUP),
        "claim" to Ref("PersistentVolumeClaim", "media", "photos-data"),
        "mover job" to Ref("Job", "media", "photos-hourly-20261209010959"),
      ),
      page.links,
    )
    // A Job its time to live removed is not linked.
    assertFalse(KopiurPages.snapshot(named("snapshots", "photos-hourly-20261209010959"), now).en().links.any { it.first == "mover job" })
  }

  @Test
  fun aSnapshotWhoseHookFailedSaysWhy() {
    val page = KopiurPages.snapshot(named("snapshots", "notes-often-20261209012201"), now).en()
    assertEquals("Failed", page.headline)
    assertTrue(page.problem!!, page.problem.startsWith("beforeSnapshot hook #0 (HttpRequest) failed"))
  }

  @Test
  fun aSnapshotThatWaitsOnAMissingClaim() {
    val obj = named("snapshots", "database-nightly-20261209010959")
    assertNull(KopiurPages.snapshot(obj, now).en().problem)
    val later = KopiurPages.snapshot(obj, now.plusSeconds(3600))
    assertEquals("Waiting to start", later.en().headline)
    assertTrue(later.en().problem!!, later.en().problem!!.startsWith("source PVC `media/database-data` does not exist"))
    assertEquals(PageHealth.WARN, later.health)
  }

  @Test
  fun aCopiedSnapshotNamesWhereItCameFrom() {
    val copy = list("snapshots").first { (it["metadata"] as JsonObject)["name"].toString().contains("photos-to-archive-copy-9c24") }
    val page = KopiurPages.snapshot(copy, now).en()
    assertEquals("copied from another repository", row(page, "Made"))
    assertEquals("media/primary", row(page, "Copied from"))
    assertTrue(page.links.contains("replication" to Ref("SnapshotReplication", "media", "photos-to-archive", KopiurPages.GROUP)))
  }

  @Test
  fun aPolicyListsItsSnapshots() {
    val page = KopiurPages.policy(named("snapshotpolicies", "photos"), labelled(KopiurPages.POLICY_LABEL, "photos"), now).en()
    assertEquals("Ready", page.headline)
    assertEquals("media/photos-data", row(page, "Claims"))
    assertEquals("latest 5 · daily 7", row(page, "Keeps"))
    assertEquals("Direct", row(page, "Copy method"))
    assertEquals(3, page.entries.size)
    assertEquals(listOf("repository" to Ref("Repository", "media", "primary", KopiurPages.GROUP), "claim" to Ref("PersistentVolumeClaim", "media", "photos-data")), page.links)
  }

  @Test
  fun snapshotsThatCouldNotBeReadAreNotCounted() {
    val untold = Json.parseToJsonElement("""{"metadata":{"name":"new","namespace":"media"},"spec":{}}""").jsonObject
    fun kept(read: List<JsonObject>?) = KopiurPages.policy(untold, read, now).en().stats.firstOrNull { it.label == "kept" }?.value
    assertEquals("0", kept(emptyList()))
    assertNull(kept(null))
  }

  @Test
  fun aRestoreThatCompletedAndOneThatFailed() {
    val done = KopiurPages.restore(named("restores", "photos-copy"), now).en()
    assertEquals("Completed", done.headline)
    assertNull(done.problem)
    assertEquals("media/photos-restored · 1Gi", row(done, "Claim"))
    assertTrue(done.links.contains("snapshot" to Ref("Snapshot", "media", "photos-hourly-20261209010959", KopiurPages.GROUP)))
    val failed = KopiurPages.restore(named("restores", "photos-old"), now).en()
    assertEquals("Failed", failed.headline)
    assertTrue(failed.problem!!, failed.problem.startsWith("snapshot restore failed (class NotFound)"))
    assertEquals("NotFound · snapshot restore", row(failed, "Failure"))
  }

  @Test
  fun aRestoreIsFollowedToItsEnd() {
    val follow = KopiurWrites.Restore("media", "s", "restore-s", "photos-data", "photos-data-restored").follow
    fun at(status: String) = Json.parseToJsonElement("""{"metadata":{"name":"restore-s","namespace":"media"},"spec":{"target":{"pvc":{"name":"photos-data-restored"}}},"status":{$status}}""").jsonObject
    assertFalse(follow.taken(at(""""phase":"Pending"""")))
    assertEquals("Restoring, 1.0 GiB written", follow.on(at(""""phase":"Restoring","progress":{"bytesRestored":1073741824}"""))!!.en())
    assertNull(follow.ended(at(""""phase":"Restoring"""")))
    assertEquals("Restore completed: the data is in claim photos-data-restored", follow.ended(at(""""phase":"Completed""""))!!.text.en())
    val failed = follow.ended(at(""""phase":"Failed","failure":{"message":"repository locked"}"""))!!
    assertEquals("repository locked" to true, failed.text.en() to failed.trouble)
  }

  @Test
  fun aRestoreSaysWhatUsesTheClaimItWrote() {
    val restore = named("restores", "photos-copy")
    val written = KopiurPages.written(restore)!!
    assertEquals(KopiurPages.Written("media", "photos-restored", "photos-data"), written)
    assertNull("one that failed wrote nothing", KopiurPages.written(named("restores", "photos-old")))
    fun pod(owner: String, name: String, claim: String, phase: String = "Running", labels: Map<String, String> = emptyMap()) =
      KubePod(
        PodMeta(name = "$name-0", namespace = "media", labels = labels, ownerReferences = listOf(OwnerReference(owner, name, controller = true))),
        PodSpec(volumes = listOf(Volume(name = "data", persistentVolumeClaim = ClaimRef(claim)))),
        PodStatus(phase = phase),
      )
    val old = pod("StatefulSet", "photos", "photos-data")
    val movers = listOf(pod("Job", "photos-copy", "photos-restored", labels = mapOf("${KopiurPages.GROUP}/restore" to "photos-copy")), pod("Job", "check", "photos-restored", phase = "Succeeded"))
    fun page(pods: List<KubePod>) = KopiurPages.restore(restore, now, uses = KopiurPages.uses(written, pods)).en()
    assertEquals("No pod yet: StatefulSet photos still uses photos-data", row(page(movers + old), "Used by"))
    assertTrue(page(movers + old).links.contains("statefulset" to Ref("StatefulSet", "media", "photos")))
    assertEquals("No pod yet", row(page(movers), "Used by"))
    assertEquals("StatefulSet photos", row(page(listOf(old, pod("StatefulSet", "photos", "photos-restored"))), "Used by"))
    assertTrue("the claim could not be read", KopiurPages.restore(restore, now).en().rows.none { it.first == "Used by" })
  }

  @Test
  fun repositories() {
    val primary = KopiurPages.repository("Repository", named("repositories", "primary"), now).en()
    assertEquals("Ready", primary.headline)
    assertNull(primary.problem)
    assertEquals("S3 · s3.storage.svc.cluster.local:8333 · kopia/media/", row(primary, "Backend"))
    assertTrue(primary.links.contains("maintenance" to Ref("Maintenance", "media", "primary", KopiurPages.GROUP)))
    val offsite = KopiurPages.repository("Repository", named("repositories", "offsite"), now).en()
    assertEquals("Failed", offsite.headline)
    assertTrue(offsite.problem!!, offsite.problem.contains("no such host"))
    // A shared repository whose maintenance could not be made answers, and asks for a look.
    val sharedPage = KopiurPages.repository("ClusterRepository", named("clusterrepositories", "shared"), now)
    assertEquals(PageHealth.WARN, sharedPage.health)
    val shared = sharedPage.en()
    assertEquals("Ready", shared.headline)
    assertTrue(shared.problem!!, shared.problem.startsWith("maintenance is enabled for ClusterRepository shared"))
    assertEquals("home", row(shared, "Namespaces allowed"))
  }

  @Test
  fun maintenanceAndReplication() {
    val maintenance = KopiurPages.maintenance(named("maintenances", "primary"), now).en()
    assertEquals("Scheduled", maintenance.headline)
    assertEquals("kopiur/media/primary", row(maintenance, "Lease held by"))
    val mirror = KopiurPages.replication("RepositoryReplication", named("repositoryreplications", "primary-mirror"), now).en()
    assertEquals("Completed", mirror.headline)
    assertEquals("S3", row(mirror, "Destination"))
    val copies = KopiurPages.replication("SnapshotReplication", named("snapshotreplications", "photos-to-archive"), now, labelled(KopiurPages.REPLICATION_LABEL, "photos-to-archive")).en()
    assertEquals(Stat("3", "snapshots copied"), copies.stats.first { it.label == "snapshots copied" })
    assertEquals(3, copies.entries.size)
    assertEquals(listOf("source" to Ref("Repository", "media", "primary", KopiurPages.GROUP), "destination" to Ref("Repository", "media", "archive", KopiurPages.GROUP)), copies.links)
  }

  @Test
  fun comingUpTellsTheRunsKopiurPlanned() {
    val runs = KopiurPages.runsAhead(list("snapshotschedules"), now)
    // The suspended weekly schedule and runs past the hour are left out.
    assertEquals(listOf("database-nightly", "notes-often", "photos-hourly", "config-hourly"), runs.map { it.name })
    assertEquals(Instant.parse("2026-12-09T01:40:00.325025120Z"), runs.first { it.name == "photos-hourly" }.at)
    assertEquals(KopiurPages.GROUP, runs.first().group)
  }

  @Test
  fun timesWithAnOffsetAndNanoseconds() {
    assertEquals(Instant.parse("2026-12-09T02:11:17.265393988Z"), KopiurPages.time(JsonPrimitive("2026-12-09T02:11:17.265393988+00:00")))
    assertEquals(Instant.parse("2026-12-09T01:10:00Z"), KopiurPages.time(JsonPrimitive("2026-12-09T01:10:00Z")))
  }
}
