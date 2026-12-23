package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.kube.trouble
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.now.whereOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status Cluster Autoscaler publishes, in its two formats: the YAML of 1.30 and later, as a
 * kind cluster served the ConfigMap of `dev/fixtures/autoscaling.yaml` (written by hand after
 * `clusterstate/api/types.go` of 1.36.2), and the text of 1.29 and earlier, laid out as
 * `GetReadableString` of 1.29.0 writes it.
 */
class ClusterAutoscalerTest {

  private fun json(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource("/autoscalers/$name")!!.readText()).jsonObject

  private val structured = json("status-structured.json")
  private val readable = json("status-readable.json")

  @Test
  fun theStructuredStatusReadsWhole() {
    val status = ClusterAutoscaler.status(structured)!!
    assertEquals("Running", status.state)
    assertEquals(Instant.parse("2026-12-08T05:10:25Z"), status.written)
    assertEquals("Healthy", status.cluster.health)
    assertEquals(CaCounts(ready = 6, notStarted = 1, registered = 7), status.cluster.counts)
    assertEquals("InProgress", status.cluster.scaleUp)
    assertEquals(1, status.cluster.candidates)
    assertEquals(listOf("eks-general-a", "eks-general-b", "eks-gpu"), status.groups.map { it.name })
    val gpu = status.groups[2]
    assertTrue(gpu.backoff)
    assertEquals("InsufficientInstanceCapacity", gpu.backoffCode)
    assertEquals(Triple(0, 0, 2), Triple(gpu.target, gpu.min, gpu.max))
    assertEquals(Instant.parse("2026-12-08T05:04:25Z"), gpu.scaleUpSince)
  }

  @Test
  fun theReadableStatusOfOlderReleasesReadsToo() {
    val status = ClusterAutoscaler.status(readable)!!
    assertNull(status.state)
    assertEquals(Instant.parse("2026-12-08T06:09:54.987654321Z"), status.written)
    assertEquals("Unhealthy", status.cluster.health)
    assertEquals(CaCounts(ready = 2, unready = 3, resourceUnready = 1, registered = 5, longUnregistered = 1), status.cluster.counts)
    assertEquals(Instant.parse("2026-12-08T05:41:10.5Z"), status.cluster.healthSince)
    assertEquals(listOf("gke-lab-default-pool-1a2b3c4d-grp", "gke-lab-gpu-pool-5e6f7a8b-grp"), status.groups.map { it.name })
    val first = status.groups[0]
    assertEquals("Backoff", first.scaleUp)
    assertEquals(Triple(4, 1, 4), Triple(first.target, first.min, first.max))
    assertEquals(1, status.groups[1].candidates)
    assertEquals("CandidatesPresent", status.groups[1].scaleDown)
  }

  @Test
  fun thePageTellsHealthGroupsAndBackoff() {
    val now = Instant.parse("2026-12-08T05:12:00Z")
    val page = ClusterAutoscaler.page(structured, ClusterAutoscaler.status(structured)!!, "cluster-autoscaler", now).en()
    assertEquals("In backoff", page.headline)
    assertEquals("eks-gpu: In backoff: InsufficientInstanceCapacity: We currently do not have sufficient g5.xlarge capacity in the Availability Zone you requested (eu-west-1a).", page.problem)
    assertEquals(listOf(Stat("6/7", "nodes ready", true), Stat("3", "node groups"), Stat("InProgress", "scale-up"), Stat("1", "to remove")), page.stats)
    assertEquals("6 of 7 ready · 1 starting", page.rows.toMap()["Nodes"])
    assertEquals("CandidatesPresent · since 13 min ago · 1 node to remove", page.rows.toMap()["Scale down"])
    assertEquals("3 of 4 ready · 1 starting · size 5, 2 to 10 · growing", page.entries[0].detail)
    assertEquals("3 of 3 ready · size 3, 2 to 3 · at its maximum · 1 node to remove", page.entries[1].detail)
    assertTrue(page.entries[2].detail!!.startsWith("no node · size 0, 0 to 2 · In backoff: InsufficientInstanceCapacity"))
    assertEquals(listOf("deployment" to Ref("Deployment", "kube-system", "cluster-autoscaler")), page.links)
    assertEquals(PageHealth.WARN, ClusterAutoscaler.page(structured, ClusterAutoscaler.status(structured)!!, null, now).health)
  }

  @Test
  fun aSilentAutoscalerIsToldFirst() {
    val later = Instant.parse("2026-12-08T05:40:00Z")
    val status = ClusterAutoscaler.status(structured)!!
    val page = ClusterAutoscaler.page(structured, status, null, later).en()
    assertEquals("Not reporting", page.headline)
    assertEquals("No status written for 29 min: Cluster Autoscaler does not run", page.problem)
    val item = ClusterAutoscalerModule.problems(readOf(structured), later).single()
    assertEquals("ClusterAutoscaler|kube-system|cluster-autoscaler|autoscaler", item.id.key)
    assertEquals(Severity.FAIL, item.severity)
    assertEquals("Silent" to "2026-12-08T05:10:25Z", item.event!!.said.en() to item.event.at)
    assertEquals("Its status is not written: it does not run", item.message.en())
    assertEquals("kube-system", whereOf(item)?.en())
    assertEquals(ObjectKey("ConfigMap", "kube-system", ClusterAutoscaler.STATUS, ""), item.target(null))
  }

  @Test
  fun nowTakesAnUnhealthyAutoscalerAndGroupsInBackoff() {
    val now = Instant.parse("2026-12-08T06:12:00Z")
    val status = ClusterAutoscaler.status(readable)!!
    val items = ClusterAutoscalerModule.problems(readOf(readable), now)
    assertEquals(listOf("ClusterAutoscaler|kube-system|cluster-autoscaler|autoscaler", "NodeGroup|kube-system|gke-lab-default-pool-1a2b3c4d-grp|node-group"), items.map { it.id.key })
    assertEquals(listOf("Unhealthy: too many nodes not ready, it stops scaling\nready=2/5 unready=3 longUnregistered=1", "In backoff"), items.map { it.message.en() })
    assertEquals(listOf("Unhealthy", "node-group"), items.map { it.trouble })
    assertEquals("Cluster Autoscaler node group · kube-system", whereOf(items[1])?.en())
    assertEquals(Severity.WARN, items[0].severity)
    val page = ClusterAutoscaler.page(readable, status, null, now).en()
    assertEquals("Unhealthy", page.headline)
    assertEquals("Too many nodes not ready, it stops scaling: 2 of 5 ready · 3 not ready · 1 waiting for a device · 1 not registered for long", page.problem)
    assertEquals(false, page.entries[0].ok)
  }

  @Test
  fun goTimesRead() {
    assertEquals(Instant.parse("2024-03-01T10:00:05.123456789Z"), ClusterAutoscaler.time("2024-03-01 10:00:05.123456789 +0000 UTC m=+12.5"))
    assertEquals(Instant.parse("2024-03-01T09:00:05Z"), ClusterAutoscaler.time("2024-03-01 10:00:05 +0100 CET"))
    assertNull(ClusterAutoscaler.time("0001-01-01 00:00:00 +0000 UTC"))
    assertNull(ClusterAutoscaler.time("later"))
  }

  @Test
  fun aConfigMapWithoutAStatusIsNoStatus() {
    assertNull(ClusterAutoscaler.status(Json.parseToJsonElement("""{"data":{"other":"x"}}""").jsonObject))
    assertNull(ClusterAutoscaler.status(Json.parseToJsonElement("""{"data":{"status":"not: [yaml"}}""").jsonObject))
  }

  @Test
  fun theTileCountsTheHealthyNodeGroups() {
    val now = Instant.parse("2026-12-08T05:12:00Z")
    val read = readOf(structured)
    // eks-gpu backs off: two of three groups are healthy.
    assertEquals("2/3", tile(read, now))
    // An unhealthy group counts out too.
    assertEquals("1/2", tile(readOf(readable), now))
    // With no group, the state in the page's words.
    val bare = read.copy(status = read.status!!.copy(groups = emptyList()))
    assertEquals("Not reporting", tile(bare, Instant.parse("2026-12-08T05:40:00Z")))
    assertEquals("Healthy", tile(bare, now))
    assertNull("no status that reads", tile(read.copy(status = null, written = null), now))
    assertNull("found without a status: no tile", ClusterAutoscalerModule.tile(null, now))
  }

  @Test
  fun thePageTellsTheNodesOfTheGroupsMaximums() {
    val now = Instant.parse("2026-12-08T05:12:00Z")
    val status = ClusterAutoscaler.status(structured)!!
    assertEquals(7 to 15, ClusterAutoscaler.capacity(status.groups))
    assertEquals("7 nodes of 15 at most", ClusterAutoscaler.page(structured, status, null, now).en().rows.toMap()["Capacity"])
    // A group with no maximum, or maximums that sum to none, leave it out.
    assertNull(ClusterAutoscaler.capacity(status.groups + status.groups[0].copy(name = "legacy", min = null, max = null)))
    assertNull(ClusterAutoscaler.capacity(listOf(status.groups[2].copy(max = 0))))
    assertNull(ClusterAutoscaler.page(structured, status.copy(groups = emptyList()), null, now).en().rows.toMap()["Capacity"])
  }

  private fun readOf(map: JsonObject) = ClusterAutoscaler.status(map).let { AutoscalerRead("kube-system", it, ClusterAutoscaler.written(map, it)) }

  private fun tile(read: AutoscalerRead, now: Instant): String? = ClusterAutoscalerModule.tile(read, now)!!.value?.en()
}
