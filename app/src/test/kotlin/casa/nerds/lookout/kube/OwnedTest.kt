package casa.nerds.lookout.kube

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedTest {

  private val objects =
    listOf(
      IndexedObject("StatefulSet", "db", "pg", uid = "s", owners = listOf("c")),
      IndexedObject("Service", "db", "pg-rw", uid = "v", owners = listOf("c")),
      IndexedObject("Secret", "db", "pg-app", uid = "x", owners = listOf("other")),
      // A cycle of owners is followed once.
      IndexedObject("ConfigMap", "db", "loop", uid = "l", owners = listOf("l", "c")),
    )

  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun line(name: String, uid: String, status: String = "Running", namespace: String = "db", owner: String = "c") =
    PodSummary(namespace, name, "worker-1", status, 1, 1, 0, meta = PodMeta(name, namespace, uid, ownerReferences = listOf(OwnerReference("Cluster", "pg", owner, controller = true))))

  private fun of(uid: String, others: List<IndexedObject>, vararg pods: PodSummary) = Owned.of(uid, others, Owned.pods("db", Loaded(pods.toList()))!!, now)

  @Test
  fun anOwnerHasWhatItOwnsAtAnyDepth() {
    val m = of("c", objects, line("pg-0", "p0", status = "CrashLoopBackOff", owner = "s"), line("pg-1", "p1", owner = "s"))!!
    // Worst first: the failing pod, then the rest.
    assertEquals("Pod/pg-0", m.rows.first().let { "${it.kind}/${it.name}" })
    assertEquals(setOf("StatefulSet/pg", "Pod/pg-0", "Pod/pg-1", "Service/pg-rw", "ConfigMap/loop"), m.rows.map { "${it.kind}/${it.name}" }.toSet())
    assertEquals(RowHealth.FAIL, m.rows.first().health)
    assertEquals(1, m.counts[ManagedFilter.LOOK])
    assertEquals(ObjectKey("StatefulSet", "db", "pg", null), m.rows.single { it.kind == "StatefulSet" }.target)
    assertEquals("apps", m.rows.single { it.kind == "StatefulSet" }.group)
  }

  @Test
  fun anObjectThatOwnsNothingHasNoTab() {
    assertNull(of("nobody", objects))
    assertNull(of("", objects))
  }

  @Test
  fun onlyACustomKindHasTheTab() {
    assertTrue(Owned.reads("Cluster", "postgresql.cnpg.io"))
    // A page of a built-in kind names no group.
    assertFalse(Owned.reads("Deployment", null))
    assertFalse(Owned.reads("Pod", ""))
    assertFalse(Owned.reads("Deployment", "apps"))
    assertFalse(Owned.reads("StorageClass", "storage.k8s.io"))
    assertFalse(Owned.reads("ControllerRevision", "apps"))
    // A kind named like a built-in one in another group is custom.
    assertTrue(Owned.reads("Job", "example.com"))
  }

  @Test
  fun thePodsAreThoseOfTheClustersListNow() {
    val others = listOf(IndexedObject("Service", "db", "pg-rw", uid = "v", owners = listOf("c")))
    fun rows(vararg pods: PodSummary) = of("c", others, *pods)!!.rows.map { "${it.kind}/${it.name}" to it.health }.toSet()
    val service = "Service/pg-rw" to RowHealth.OK
    assertEquals(setOf("Pod/pg-1" to RowHealth.OK, "Pod/pg-2" to RowHealth.OK, service), rows(line("pg-1", "1"), line("pg-2", "2"), line("pg-1", "3", namespace = "staging")))
    assertEquals("a pod deleted leaves the rows", setOf("Pod/pg-2" to RowHealth.OK, service), rows(line("pg-2", "2")))
    assertEquals(setOf("Pod/pg-1" to RowHealth.FAIL, service), rows(line("pg-1", "4", status = "CrashLoopBackOff")))
  }

  /** The row of the one pod a custom object owns, from its line. */
  private fun podRow(status: String, ready: Int = 1, node: String? = "worker-1", created: String = "2026-12-24T11:59:00Z", deleted: String? = null): Pair<RowHealth, String?> {
    val meta = PodMeta("pg-1", "db", "1", ownerReferences = listOf(OwnerReference("Cluster", "pg", "c", controller = true)), creationTimestamp = created, deletionTimestamp = deleted, deletionGracePeriodSeconds = deleted?.let { 30 })
    val line = PodSummary("db", "pg-1", node, status, ready, 1, 0, meta = meta)
    return of("c", emptyList(), line)!!.rows.single().let { it.health to it.message?.en() }
  }

  @Test
  fun aPodIsNotAsExpectedUntilItRunsReady() {
    assertEquals(RowHealth.OK to null, podRow("Running"))
    assertEquals(RowHealth.OK to null, podRow("Completed", ready = 0))
    assertEquals(RowHealth.PENDING to "Terminating for 1 min", podRow("Terminating", deleted = "2026-12-24T11:59:30Z"))
    assertEquals(RowHealth.PENDING to "0 of 1 containers ready", podRow("Running", ready = 0))
    assertEquals(RowHealth.PENDING to "ContainerCreating", podRow("ContainerCreating", ready = 0))
    assertEquals(RowHealth.PENDING to "Unschedulable", podRow("Pending", ready = 0, node = null))
  }

  @Test
  fun aPodAsksForALookOnceNowListsIt() {
    assertEquals(RowHealth.WARN to "Terminating for 1 h", podRow("Terminating", deleted = "2026-12-24T11:00:30Z"))
    assertEquals(RowHealth.WARN to "Unschedulable", podRow("Pending", ready = 0, node = null, created = "2026-12-24T11:50:00Z"))
    assertEquals(RowHealth.WARN to "Starting for 1 h", podRow("ContainerCreating", ready = 0, created = "2026-12-24T11:00:00Z"))
    assertEquals(RowHealth.FAIL to "Evicted by its node", podRow("Evicted", ready = 0))
  }

  @Test
  fun aPodThatIsNotReadyIsReadWholeForSinceWhen() {
    val lines = Owned.pods("db", Loaded(listOf(line("pg-1", "1"), line("pg-2", "2").copy(ready = 0), line("pg-3", "3", status = "ContainerCreating").copy(ready = 0), line("web-1", "4", owner = "other").copy(ready = 0))))!!
    val undated = Owned.undated(Owned.of("c", emptyList(), lines, now), lines)
    assertEquals("only a pod of the object that runs", listOf("pg-2"), undated.map { it.metadata.name })
    val whole = undated.single().let { it.copy(status = it.status.copy(conditions = listOf(PodCondition("Ready", "False", lastTransitionTime = "2026-12-24T11:00:00Z")))) }
    val dated = Attention.withDetails(lines, mapOf(("pg-2" to "db") to whole))
    val row = Owned.of("c", emptyList(), dated, now)!!.rows.first()
    assertEquals(Triple("pg-2", RowHealth.WARN, "Not ready for 1 h"), Triple(row.name, row.health, row.message?.en()))
    assertEquals(setOf(ManagedFilter.LOOK), row.tags)
    // The next poll's line keeps the time, and is not read again.
    val next = Attention.withTimesOf(lines, dated)
    assertEquals(emptyList<KubePod>(), Owned.undated(Owned.of("c", emptyList(), next, now), next))
  }

  @Test
  fun podsThatCannotBeReadLeaveTheOtherRows() {
    assertNull("still read", Owned.pods("db", Loaded()))
    assertEquals(emptyList<KubePod>(), Owned.pods("db", Loaded(error = ReadFailure(FailureKind.FORBIDDEN, raw("no"), raw("no")))))
  }

  @Test
  fun aClaimThatFillsUpAsksForALookAsOnNow() {
    fun fill(claim: String, percent: Int, shared: Boolean = false) = "db/$claim" to ClaimFill("db", claim, percent.toLong(), 100, null, null, "worker-1", "pg-0", listOf("pg-0"), shared)
    val claims = listOf("full", "filling", "fine", "local").map { IndexedObject("PersistentVolumeClaim", "db", it, uid = it, owners = listOf("c")) }
    val m = of("c", claims)!!
    assertTrue(Owned.hasClaim(m))
    val filled = Owned.filled(m, VolumeUse(mapOf(fill("full", 97), fill("filling", 91), fill("fine", 40), fill("local", 99, shared = true))))
    assertEquals(listOf("full" to RowHealth.FAIL, "filling" to RowHealth.WARN, "fine" to RowHealth.OK, "local" to RowHealth.OK), filled.rows.map { it.name to it.health })
    assertEquals("97 % full", filled.rows.first().message?.en())
    assertEquals(2, filled.counts[ManagedFilter.LOOK])
  }

  @Test
  fun anObjectNamesTheOwnerThatControlsIt() {
    fun owned(refs: String) = Json.parseToJsonElement("""{"metadata": {"ownerReferences": [$refs]}}""").jsonObject
    val cluster = """{"apiVersion": "postgresql.cnpg.io/v1", "kind": "Cluster", "name": "pg", "controller": true}"""
    assertEquals(ObjectFacts.Owner("Cluster", "postgresql.cnpg.io", "pg"), ObjectFacts.controller(owned("""{"apiVersion": "v1", "kind": "ConfigMap", "name": "x"}, $cluster""")))
    assertNull(ObjectFacts.controller(owned("""{"apiVersion": "v1", "kind": "ConfigMap", "name": "x"}""")))
    // An owner with its chip on the page has no row.
    assertEquals(listOf("ConfigMap/x"), ObjectFacts.general(owned("""{"apiVersion": "v1", "kind": "ConfigMap", "name": "x"}, $cluster"""), linked = setOf("Cluster/pg")).map { it.second.en() })
  }
}
