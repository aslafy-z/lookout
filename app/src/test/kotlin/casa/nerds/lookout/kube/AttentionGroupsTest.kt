package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AttentionGroupsTest {

  private fun failing(name: String, reason: String = "CrashLoopBackOff", namespace: String = "media") =
    AttentionItem.FailingWorkload(WorkloadRef("Deployment", namespace, name), reason, 3, emptyList())

  private fun pending(name: String) = AttentionItem.Unschedulable(WorkloadRef("Deployment", "media", name), null, emptyList())

  private fun cert(name: String, failing: Boolean) = CertManagerModule.item("edge", name, raw(if (failing) "issuer not found" else "Expires in 3 d, not renewed"), failing)

  @Test
  fun identityIsTheObjectAndItsKindOfTrouble() {
    assertEquals("Deployment|media|api|failing", failing("api").id.key)
    assertEquals(failing("api", "CrashLoopBackOff").id, failing("api", "ImagePullBackOff").id)
    assertNotEquals(failing("api").id, pending("api").id)
    assertNotEquals(failing("api").id, failing("api", namespace = "batch").id)
    assertEquals("CronJob|batch|backup|failed-runs", AttentionItem.FailingCronJob("batch", "backup", 2, "Error", null).id.key)
    assertEquals("Node||n1|not-ready", AttentionItem.NodeNotReady(KubeNode(metadata = NodeMeta(name = "n1"))).id.key)
  }

  @Test
  fun aCrashLoopKeepsOneTroubleWhateverThePollReads() {
    assertEquals(listOf(Reason.CRASH), listOf("CrashLoopBackOff", "Error", "OOMKilled").map { failing("api", it).trouble }.distinct())
    assertEquals(Reason.IMAGE, failing("api", "ErrImagePull").trouble)
    assertEquals(Reason.CONFIG, failing("api", "CreateContainerConfigError").trouble)
    assertEquals("Degraded", ArgoModule.item("a", "argo", "Synced", "Degraded").trouble)
    assertEquals("OutOfSync", ArgoModule.item("a", "argo", "OutOfSync", "Healthy").trouble)
    assertEquals(cert("a", failing = false).trouble, CertManagerModule.item("edge", "a", raw("Expires in 2 d, not renewed"), false).trouble)
  }

  private fun app(name: String, sync: String = "Synced", health: String = "Healthy", condition: String? = null, since: String? = null) =
    ArgoModule.item(name, "argo", sync, health, condition, condition?.let { "$name cannot be read" }, since)

  @Test
  fun anArgoAppIsToldByItsWorstTrouble() {
    assertEquals("ComparisonError", app("a", sync = "Unknown", condition = "ComparisonError").trouble)
    assertEquals("SyncError", app("a", condition = "SyncError").trouble)
    assertEquals(Reason.HEALTH_UNKNOWN, app("a", health = "Unknown").trouble)
    assertEquals(Reason.PROGRESSING, app("a", health = "Progressing", since = "2026-12-02T08:00:00Z").trouble)
    // Health comes before sync, sync before an error, an error before the rest.
    assertEquals("Degraded", app("a", sync = "OutOfSync", health = "Degraded", condition = "SyncError").trouble)
    assertEquals("OutOfSync", app("a", sync = "OutOfSync", health = "Progressing", condition = "SyncError", since = "2026-12-02T08:00:00Z").trouble)
    assertEquals("ComparisonError", app("a", sync = "Unknown", health = "Unknown", condition = "ComparisonError").trouble)
    assertEquals(Reason.HEALTH_UNKNOWN, app("a", sync = "Unknown", health = "Unknown").trouble)
    // What moves from poll to poll is not the trouble: the message, since when.
    assertEquals(app("a", health = "Progressing", since = "2026-12-02T08:00:00Z").trouble, app("b", health = "Progressing", since = "2026-12-05T08:00:00Z").trouble)
  }

  @Test
  fun argoAppsGroupByTheirTroubleAndAllUnderOneReasonClass() {
    val unreadable = listOf("a", "b", "c").map { app(it, sync = "Unknown", condition = "ComparisonError") }
    val unsynced = app("d", condition = "SyncError")
    val blind = listOf("e", "f", "g").map { app(it, health = "Unknown") }
    val slow = listOf("h", "i", "j").map { app(it, health = "Progressing", since = "2026-12-02T08:00:00Z") }
    val out = listOf(app("k", sync = "OutOfSync"), app("l", sync = "OutOfSync"))
    val entries = AttentionGroups.entries(unreadable + unsynced + blind + slow + out)
    assertEquals(
      listOf(
        AttentionEntry.Group("gitops", "ComparisonError", unreadable),
        AttentionEntry.One(unsynced),
        AttentionEntry.Group("gitops", Reason.HEALTH_UNKNOWN, blind),
        AttentionEntry.Group("gitops", Reason.PROGRESSING, slow),
        AttentionEntry.One(out[0]),
        AttentionEntry.One(out[1]),
      ),
      entries,
    )
    assertEquals(listOf("gitops|ComparisonError", "gitops|health-unknown", "gitops|progressing"), entries.filterIsInstance<AttentionEntry.Group>().map { it.key })
  }

  @Test
  fun anErrorOnADegradedAppGoesWithTheDegradedOnes() {
    val degraded = listOf(app("a", health = "Degraded"), app("b", sync = "OutOfSync", health = "Degraded", condition = "SyncError"), app("c", health = "Degraded"))
    val entries = AttentionGroups.entries(listOf(app("z", condition = "SyncError")) + degraded)
    assertEquals(listOf(AttentionEntry.Group("gitops", "Degraded", degraded), AttentionEntry.One(app("z", condition = "SyncError"))), entries)
    assertEquals(listOf(Severity.FAIL, Severity.WARN), entries.map { it.severity })
  }

  @Test
  fun threeOrMoreOfOneTroubleMakeOneGroup() {
    val items = listOf(failing("a"), failing("b", "Error", namespace = "batch"), failing("pull", "ImagePullBackOff"), failing("c"), pending("p1"), pending("p2"))
    val entries = AttentionGroups.entries(items)
    assertEquals(
      listOf(
        AttentionEntry.Group(ReasonClass.FAILING, Reason.CRASH, listOf(items[0], items[1], items[3])),
        AttentionEntry.One(items[2]),
        AttentionEntry.One(items[4]),
        AttentionEntry.One(items[5]),
      ),
      entries,
    )
    assertEquals(listOf("batch", "media"), (entries.first() as AttentionEntry.Group).namespaces)
  }

  @Test
  fun theNodesOfAZoneThatIsDownAreOneGroupFromTwoOn() {
    fun down(name: String, zone: String? = null) = AttentionItem.NodeNotReady(KubeNode(metadata = NodeMeta(name = name)), zone = zone)
    val (first, second, other) = listOf(down("b1", "b"), down("b2", "b"), down("c1"))
    assertEquals(listOf(AttentionEntry.Group(ReasonClass.NOT_READY, "zone:b", listOf(first, second)), AttentionEntry.One(other)), AttentionGroups.entries(listOf(first, second, other)))
    assertEquals(listOf(AttentionEntry.One(first), AttentionEntry.One(other)), AttentionGroups.entries(listOf(first, other)))
  }

  @Test
  fun aGroupIsAsBadAsItsWorstItemAndSortsWithIt() {
    val warn = AttentionItem.NodeNotReady(KubeNode(metadata = NodeMeta(name = "n1")))
    val certs = listOf(cert("a", failing = false), cert("b", failing = false), cert("c", failing = false))
    val failed = listOf(cert("x", failing = true), cert("y", failing = true), cert("z", failing = true))
    val entries = AttentionGroups.entries(listOf(warn) + certs + failed)
    assertEquals(listOf(Severity.FAIL, Severity.WARN, Severity.WARN), entries.map { it.severity })
    assertEquals(AttentionEntry.Group(ReasonClass.CERTIFICATE, Reason.FAILING, failed), entries.first())
    assertEquals(AttentionEntry.One(warn), entries[1])
  }

  private fun ceph(namespace: String, said: String, failing: Boolean) = AttentionItem.OfModule(IntegrationKind.ROOK_CEPH, "CephCluster", "ceph.rook.io", namespace, "main", raw(said), failing, "HEALTH")

  @Test
  fun nowListsOneItemPerId() {
    val worst = ceph("rook", "1 pg down", failing = true)
    val same = ceph("rook", "1 osd down", failing = false)
    val other = ceph("rook-2", "1 osd down", failing = false)
    assertEquals(listOf(worst, other), Attention.listed(listOf(same), listOf(other, worst)))
  }
}
