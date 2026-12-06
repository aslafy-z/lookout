package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AttentionGroupsTest {

  private fun failing(name: String, reason: String = "CrashLoopBackOff", namespace: String = "media") =
    AttentionItem.FailingWorkload(WorkloadRef("Deployment", namespace, name), reason, 3, emptyList())

  private fun pending(name: String) = AttentionItem.Unschedulable(WorkloadRef("Deployment", "media", name), null, emptyList())

  private fun cert(name: String, failing: Boolean) = AttentionItem.Certificate("edge", name, raw(if (failing) "issuer not found" else "Expires in 3 d, not renewed"), failing)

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
    assertEquals("Degraded", AttentionItem.GitOpsApp("a", "argo", "Synced", "Degraded").trouble)
    assertEquals("OutOfSync", AttentionItem.GitOpsApp("a", "argo", "OutOfSync", "Healthy").trouble)
    assertEquals(cert("a", failing = false).trouble, AttentionItem.Certificate("edge", "a", raw("Expires in 2 d, not renewed"), false).trouble)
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
  fun aGroupIsAsBadAsItsWorstItemAndSortsWithIt() {
    val warn = AttentionItem.NodeNotReady(KubeNode(metadata = NodeMeta(name = "n1")))
    val certs = listOf(cert("a", failing = false), cert("b", failing = false), cert("c", failing = false))
    val failed = listOf(cert("x", failing = true), cert("y", failing = true), cert("z", failing = true))
    val entries = AttentionGroups.entries(listOf(warn) + certs + failed)
    assertEquals(listOf(Severity.FAIL, Severity.WARN, Severity.WARN), entries.map { it.severity })
    assertEquals(AttentionEntry.Group(ReasonClass.CERTIFICATE, Reason.FAILING, failed), entries.first())
    assertEquals(AttentionEntry.One(warn), entries[1])
  }

  @Test
  fun cephHealthIsNeverGrouped() {
    val items = List(3) { AttentionItem.Storage("HEALTH_WARN", "1 osd down") }
    assertEquals(items.map { AttentionEntry.One(it) }, AttentionGroups.entries(items))
  }
}
