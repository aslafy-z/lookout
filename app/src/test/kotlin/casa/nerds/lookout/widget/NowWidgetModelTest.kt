package casa.nerds.lookout.widget

import casa.nerds.lookout.kube.AlertInstance
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Snooze
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NowWidgetModelTest {
  private val cluster = StoredCluster("f1", "admin@lab", "https://10.0.0.1:6443", null)

  private fun failing(name: String) = AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", name), "CrashLoopBackOff", 3, listOf(KubePod(PodMeta(name = "$name-1", namespace = "media"))))

  private fun cordoned(node: String) = AttentionItem.NodeCordoned(node, "2026-12-07T10:00:00Z")

  private fun snapshot(core: List<AttentionItem>, alerts: List<AttentionItem> = emptyList(), summary: NowSummary = NowSummary()) =
    NowSnapshot(core = core, gitOps = emptyList(), storage = emptyList(), firstFailureLog = null, summary = summary, savedAt = SAVED, alerts = alerts)

  private fun saved(model: NowWidgetModel) = model as NowWidgetModel.Saved

  @Test
  fun countsWhatNeedsYouWorstFirst() {
    val alert = AttentionItem.Alert("NodeDown", listOf(AlertInstance("fp1")))
    val model = saved(NowWidgetModels.of(cluster, snapshot(listOf(cordoned("w1"), failing("api")), alerts = listOf(alert)), emptyMap(), namesHidden = false, now = NOW))
    assertEquals(3, model.count)
    assertEquals(2, model.failing)
    assertEquals(listOf(Severity.FAIL, Severity.FAIL, Severity.WARN), model.items.map { it.severity })
    assertEquals(listOf("api", "NodeDown", "w1"), model.items.map { it.name.en() })
    assertEquals("Deployment · media", model.items[0].where)
    assertEquals("admin@lab", model.cluster)
    assertEquals(SAVED, model.savedAt)
  }

  @Test
  fun leavesSnoozedItemsOutAsNowDoes() {
    val snoozed = cordoned("w1")
    val snoozes = mapOf(snoozed.id.key to Snooze(until = NOW + 60_000))
    val model = saved(NowWidgetModels.of(cluster, snapshot(listOf(snoozed, failing("api"))), snoozes, namesHidden = false, now = NOW))
    assertEquals(1, model.count)
    assertEquals(listOf("api"), model.items.map { it.name.en() })
  }

  @Test
  fun aSnoozeThatEndedCountsAgain() {
    val item = cordoned("w1")
    val model = saved(NowWidgetModels.of(cluster, snapshot(listOf(item)), mapOf(item.id.key to Snooze(until = NOW - 1)), namesHidden = false, now = NOW))
    assertEquals(1, model.count)
  }

  @Test
  fun rowsShowTheWorstThatFit() {
    val model = saved(NowWidgetModels.of(cluster, snapshot((1..4).map { cordoned("w$it") } + failing("api")), emptyMap(), namesHidden = false, now = NOW))
    assertEquals(listOf("api", "w1", "w2"), model.rows(3).map { it.name.en() })
    assertEquals(5, model.rows(8).size)
    assertEquals(5, model.count)
  }

  @Test
  fun lockedShowsCountsAndTheClusterButNoName() {
    val summary = NowSummary(nodesReady = 2, nodes = 3, podsRunning = 40, pods = 42, firingAlerts = 1)
    val model = saved(NowWidgetModels.of(cluster, snapshot(listOf(cordoned("worker-secret"), failing("payments-api")), summary = summary), emptyMap(), namesHidden = true, now = NOW))
    assertTrue(model.namesHidden)
    assertEquals(2, model.count)
    assertEquals(1, model.failing)
    assertTrue(model.items.isEmpty())
    assertTrue(model.rows(5).isEmpty())
    assertEquals(summary, model.summary)
    assertEquals("admin@lab", model.cluster)
    // Nothing the model holds names an object, whatever a layout later reads from it.
    listOf("worker-secret", "payments-api", "media").forEach { assertFalse(it, it in model.toString()) }
  }

  @Test
  fun quietWhenNothingNeedsYou() {
    val model = saved(NowWidgetModels.of(cluster, snapshot(emptyList()), emptyMap(), namesHidden = false, now = NOW))
    assertEquals(0, model.count)
    assertEquals(0, model.failing)
    assertTrue(model.items.isEmpty())
  }

  @Test
  fun withoutAClusterOrASnapshotSaysSo() {
    assertEquals(NowWidgetModel.NoCluster, NowWidgetModels.of(null, null, emptyMap(), namesHidden = false, now = NOW))
    assertEquals(NowWidgetModel.NotRead("admin@lab", "lookout://now?cluster=admin@lab"), NowWidgetModels.of(cluster, null, emptyMap(), namesHidden = false, now = NOW))
  }

  @Test
  fun aTapOpensNowOfTheWidgetsCluster() {
    val model = saved(NowWidgetModels.of(cluster, snapshot(emptyList()), emptyMap(), namesHidden = true, now = NOW))
    assertEquals("lookout://now?cluster=admin@lab", model.link)
  }

  @Test
  fun aLinkNamesTheClusterByItsServerWhenAnotherHasItsContext() {
    val twin = StoredCluster("f2", "admin@lab", "https://10.0.0.2:6443", null)
    val model = saved(NowWidgetModels.of(cluster, snapshot(listOf(cordoned("w1"))), emptyMap(), namesHidden = false, now = NOW, stored = listOf(twin, cluster)))
    assertEquals("lookout://now?cluster=10.0.0.1:6443", model.link)
    assertEquals("lookout://machine/w1?cluster=10.0.0.1:6443", model.items.single().link)
    // Another user of the same server is told apart by its context.
    val user = StoredCluster("f3", "viewer@lab", "https://10.0.0.1:6443", null)
    assertEquals("admin@lab", NowWidgetModels.linkName(cluster, listOf(cluster, user)))
  }

  @Test
  fun anItemLinksToThePageNowOpensIt() {
    val node = KubeNode(NodeMeta(name = "w2"))
    val links =
      listOf(
          failing("api"),
          AttentionItem.NodeNotReady(node),
          AttentionItem.Alert("Down", listOf(AlertInstance("fp1"))),
          AttentionItem.Alert("Down", listOf(AlertInstance("fp1"), AlertInstance("fp2"))),
          AttentionItem.PendingClaim("db", "data-0", "2026-12-07T10:00:00Z", null, classMissing = false),
          AttentionItem.GitOpsApp("shop", "argocd", "OutOfSync", "Healthy"),
          AttentionItem.Certificate("web", "tls", raw("Expired"), failing = true),
          AttentionItem.HelmRelease("web", "nginx", "failed", 4, null),
          AttentionItem.Etcd(null, listOf("NOSPACE"), 3, 3),
        )
        .map { NowWidgetModels.link(it, "lab") }
    assertEquals(
      listOf(
        "lookout://object/Deployment/media/api?cluster=lab",
        "lookout://machine/w2?cluster=lab",
        "lookout://alert/fp1?cluster=lab",
        "lookout://alerts?cluster=lab",
        "lookout://object/PersistentVolumeClaim/db/data-0?cluster=lab",
        "lookout://object/Application.argoproj.io/argocd/shop?cluster=lab",
        "lookout://object/Certificate.cert-manager.io/web/tls?cluster=lab",
        "lookout://object/Release.helm.sh/web/nginx?cluster=lab",
        "lookout://now?cluster=lab",
      ),
      links,
    )
  }

  @Test
  fun anItemWithoutAnObjectGoesByNowsTitle() {
    val model = saved(NowWidgetModels.of(cluster, snapshot(emptyList()).copy(storage = listOf(AttentionItem.Storage("HEALTH_WARN", "1 osd down"))), emptyMap(), namesHidden = false, now = NOW))
    assertEquals("Ceph HEALTH_WARN", model.items.single().name.en())
    assertEquals("CephCluster", model.items.single().where)
  }

  private companion object {
    const val SAVED = 1_765_100_000_000L
    const val NOW = SAVED + 3_600_000L
  }
}
