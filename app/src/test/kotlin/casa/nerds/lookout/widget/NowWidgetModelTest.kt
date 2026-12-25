package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.HelmModule
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AlertInstance
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeAddress
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Snooze
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.LinkPlan
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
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
    NowSnapshot(core = core, firstFailureLog = null, summary = summary, savedAt = SAVED, alerts = alerts)

  private fun one(snapshot: NowSnapshot?, snoozes: Map<String, Snooze>, namesHidden: Boolean, stored: List<StoredCluster> = listOf(cluster)) =
    NowWidgetModels.of(listOf(NowWidgetModels.report(cluster, snapshot, snoozes, namesHidden, NOW, stored)), namesHidden) as NowWidgetModel.Report

  @Test
  fun countsWhatNeedsYouWorstFirst() {
    val alert = AttentionItem.Alert("NodeDown", listOf(AlertInstance("fp1")))
    val model = one(snapshot(listOf(cordoned("w1"), failing("api")), alerts = listOf(alert)), emptyMap(), namesHidden = false)
    assertEquals(3, model.count)
    assertEquals(2, model.failing)
    assertEquals(listOf(Severity.FAIL, Severity.FAIL, Severity.WARN), model.items.map { it.severity })
    assertEquals(listOf("api", "NodeDown", "w1"), model.items.map { it.name.en() })
    assertEquals("Deployment · media", model.items[0].where)
    assertEquals("admin@lab", model.single!!.cluster)
    assertEquals(SAVED, model.savedAt)
  }

  @Test
  fun countsTheVolumesAndRulesNowSaved() {
    val volume = AttentionItem.VolumeFilling("db", "pg-main-1", 91, null, 91, 100, listOf("pg-main-1"))
    val rules = AttentionItem.AlertRules("vmalert", 1, 12, "bad query")
    val model = one(snapshot(listOf(cordoned("w1"))).copy(volumes = listOf(volume), alertRules = listOf(rules)), emptyMap(), namesHidden = false)
    assertEquals(3, model.count)
  }

  @Test
  fun whatOnlyTheAppReadsSaysWhenItWasSeenOnceThatIsLongAgo() {
    val volume = AttentionItem.VolumeFilling("db", "pg-main-1", 91, null, 91, 100, listOf("pg-main-1"))
    val disk = AttentionItem.NodePressure("w1", emptyList())
    fun seen(appReadAt: Long?) =
      one(snapshot(listOf(failing("api"), AttentionItem.NodePressure("w1", listOf("DiskPressure")))).copy(volumes = listOf(volume, disk), appReadAt = appReadAt), emptyMap(), namesHidden = false).items.associate { it.name.en() to it.seenAt }
    val old = NOW - RefreshSchedule.OLD_AFTER - 1
    assertEquals("the pressure of the machine was just read", mapOf("api" to null, "pg-main-1" to old, "w1" to null), seen(old))
    assertEquals(setOf(null), seen(NOW - 60_000).values.toSet())
    assertEquals("saved by the app, as the line of its age says", setOf(null), seen(null).values.toSet())
  }

  @Test
  fun leavesSnoozedItemsOutAsNowDoes() {
    val snoozed = cordoned("w1")
    val snoozes = mapOf(snoozed.id.key to Snooze(until = NOW + 60_000))
    val model = one(snapshot(listOf(snoozed, failing("api"))), snoozes, namesHidden = false)
    assertEquals(1, model.count)
    assertEquals(listOf("api"), model.items.map { it.name.en() })
  }

  @Test
  fun aSnoozeThatEndedCountsAgain() {
    val item = cordoned("w1")
    val model = one(snapshot(listOf(item)), mapOf(item.id.key to Snooze(until = NOW - 1)), namesHidden = false)
    assertEquals(1, model.count)
  }

  @Test
  fun rowsShowTheWorstThatFit() {
    val model = one(snapshot((1..4).map { cordoned("w$it") } + failing("api")), emptyMap(), namesHidden = false)
    assertEquals(listOf("api", "w1", "w2"), model.rows(3).map { it.name.en() })
    assertEquals(5, model.rows(8).size)
    assertEquals(5, model.count)
  }

  @Test
  fun lockedShowsCountsAndTheClusterButNoName() {
    val summary = NowSummary(nodesReady = 2, nodes = 3, podsRunning = 40, pods = 42, firingAlerts = 1)
    val model = one(snapshot(listOf(cordoned("worker-secret"), failing("payments-api")), summary = summary), emptyMap(), namesHidden = true)
    assertTrue(model.namesHidden)
    assertEquals(2, model.count)
    assertEquals(1, model.failing)
    assertTrue(model.items.isEmpty())
    assertTrue(model.rows(5).isEmpty())
    assertEquals(summary, model.single!!.summary)
    assertEquals("admin@lab", model.single!!.cluster)
    // Nothing the model holds names an object, whatever a layout later reads from it.
    listOf("worker-secret", "payments-api", "media").forEach { assertFalse(it, it in model.toString()) }
  }

  @Test
  fun quietWhenNothingNeedsYou() {
    val model = one(snapshot(emptyList()), emptyMap(), namesHidden = false)
    assertEquals(0, model.count)
    assertEquals(0, model.failing)
    assertTrue(model.items.isEmpty())
  }

  @Test
  fun aSummaryWhoseAccessIsNotKnownIsNotToldQuiet() {
    // Now saves its snapshot before the access was read after the lists: the app says Checking, the widget may not say quiet.
    val unknown = one(snapshot(emptyList(), summary = NowSummary(limited = null)), emptyMap(), namesHidden = false)
    assertEquals(0, unknown.count)
    assertEquals("as Now says it", R.string.now_checking, unknown.quiet)
  }

  @Test
  fun nothingFoundWhereTheCredentialsMayNotReadEverythingIsNotQuiet() {
    assertEquals(R.string.now_quiet, one(snapshot(emptyList(), summary = NowSummary(limited = false)), emptyMap(), namesHidden = false).quiet)
    val limited = one(snapshot(emptyList(), summary = NowSummary(refused = setOf(NowTile.NODES), limited = true)), emptyMap(), namesHidden = false)
    assertEquals(0, limited.count)
    assertEquals(R.string.now_quiet_limited, limited.quiet)
  }

  @Test
  fun withoutAClusterOrASnapshotSaysSo() {
    assertEquals(NowWidgetModel.NoCluster, NowWidgetModels.of(emptyList(), namesHidden = false))
    assertEquals(NowWidgetModel.ChosenGone, NowWidgetModels.of(emptyList(), namesHidden = false, chosenGone = true))
    val notRead = one(null, emptyMap(), namesHidden = false)
    assertFalse(notRead.read)
    assertEquals(ClusterReport("admin@lab", "lookout://now?cluster=admin@lab", null, 0, 0, emptyList(), null), notRead.single)
  }

  @Test
  fun aTapOpensNowOfTheWidgetsCluster() {
    val model = one(snapshot(emptyList()), emptyMap(), namesHidden = true)
    assertEquals("lookout://now?cluster=admin@lab", model.link)
  }

  @Test
  fun aLinkNamesTheServerTooWhenAnotherClusterHasItsContext() {
    val twin = StoredCluster("f2", "admin@lab", "https://10.0.0.2:6443", null)
    val model = one(snapshot(listOf(cordoned("w1"))), emptyMap(), namesHidden = false, stored = listOf(twin, cluster))
    assertEquals("lookout://now?cluster=admin@lab&server=10.0.0.1:6443", model.link)
    assertEquals("lookout://machine/w1?cluster=admin@lab&server=10.0.0.1:6443", model.items.single().link)
    // Another user of the same server is told apart by its context, and the twin in use does not take the tap.
    val user = StoredCluster("f3", "viewer@lab", "https://10.0.0.1:6443", null)
    assertEquals("lookout://now?cluster=admin@lab", one(snapshot(emptyList()), emptyMap(), namesHidden = false, stored = listOf(cluster, user)).link)
    assertEquals(cluster, (Links.plan(model.link, listOf(twin, user, cluster), twin) as LinkPlan.Ask).cluster)
  }

  @Test
  fun aClusterOfSeveralThatWasNotReadTakesTheCalmHeadlineAway() {
    fun report(savedAt: Long?, trouble: FailureKind? = null, checking: Boolean = false) =
      ClusterReport("lab", "", savedAt, 0, 0, emptyList(), NowSummary(limited = false).takeIf { savedAt != null }, trouble, checking)
    fun quiet(vararg reports: ClusterReport) = NowWidgetModel.Report(reports.toList(), namesHidden = false, link = "").quiet
    assertEquals(R.string.now_quiet, quiet(report(1), report(2)))
    assertEquals(R.string.widget_not_all_read, quiet(report(1), report(null, FailureKind.SIGN_IN)))
    assertEquals(R.string.widget_not_all_read, quiet(report(1), report(2, FailureKind.NO_ANSWER)))
    assertEquals(R.string.widget_not_all_read, quiet(report(1), report(null)))
    assertEquals("its first read is under way", R.string.now_checking, quiet(report(1), report(null, checking = true)))
    assertEquals("its age says why", R.string.now_quiet, quiet(report(1, FailureKind.NO_ANSWER)))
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
          ArgoModule.item("shop", "argocd", "OutOfSync", "Healthy"),
          CertManagerModule.item("web", "tls", raw("Expired"), failing = true),
          HelmModule.item("web", "nginx", "failed", 4, null),
          TalosItem.Services("cp-1", "192.0.2.1", listOf("kubelet")),
          TalosItem.Etcd(null, listOf("NOSPACE"), 3, 3),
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
        "lookout://machine/cp-1?cluster=lab",
        "lookout://now?cluster=lab",
      ),
      links,
    )
  }

  @Test
  fun anItemWithoutAnObjectGoesByNowsTitle() {
    val model = one(snapshot(emptyList()).copy(modules = mapOf(IntegrationKind.ROOK_CEPH to listOf(AttentionItem.OfModule(IntegrationKind.ROOK_CEPH, "CephCluster", "ceph.rook.io", "", "", raw("1 osd down"), failing = false, "HEALTH_WARN", title = raw("Ceph HEALTH_WARN"))))), emptyMap(), namesHidden = false)
    assertEquals("Ceph HEALTH_WARN", model.items.single().name.en())
    assertEquals("CephCluster", model.items.single().where)
  }

  private val prod = StoredCluster("f2", "prod", "https://10.0.0.2:6443", null)

  private fun several(vararg parts: Pair<StoredCluster, NowSnapshot?>, namesHidden: Boolean = false, troubles: Map<String, FailureKind> = emptyMap()) =
    NowWidgetModels.of(parts.map { (c, snap) -> NowWidgetModels.report(c, snap, emptyMap(), namesHidden, NOW, listOf(cluster, prod), troubles[c.key], tagged = true) }, namesHidden) as NowWidgetModel.Report

  @Test
  fun severalClustersMixWorstFirstTakingTurns() {
    val lab = snapshot(listOf(failing("a1"), failing("a2"), failing("a3"), cordoned("n1")))
    val other = snapshot(listOf(failing("b1"), cordoned("m1"), cordoned("m2")))
    val model = several(cluster to lab, prod to other)
    assertEquals(listOf("a1", "b1", "a2", "a3", "n1", "m1", "m2"), model.items.map { it.name.en() })
    assertEquals(listOf("admin@lab", "prod", "admin@lab"), model.rows(3).map { it.cluster })
    assertEquals(7, model.count)
    assertEquals(4, model.failing)
    assertEquals(null, model.single)
  }

  @Test
  fun eachItemOfSeveralOpensOnItsOwnCluster() {
    val model = several(cluster to snapshot(listOf(cordoned("n1"))), prod to snapshot(listOf(cordoned("m1"))))
    assertEquals(listOf("lookout://machine/n1?cluster=admin@lab", "lookout://machine/m1?cluster=prod"), model.items.map { it.link })
    // A tap elsewhere opens Now on the cluster in use.
    assertEquals("lookout://now", model.link)
  }

  @Test
  fun anUnreachableClusterKeepsItsLastGoodState() {
    val model = several(cluster to snapshot(listOf(cordoned("n1"))), prod to snapshot(emptyList()).copy(savedAt = SAVED - 7_200_000), troubles = mapOf(prod.key to FailureKind.NO_ANSWER))
    val down = model.clusters.single { it.cluster == "prod" }
    assertEquals(FailureKind.NO_ANSWER, down.trouble)
    assertEquals(SAVED - 7_200_000, down.savedAt)
    assertEquals(null, model.clusters.single { it.cluster == "admin@lab" }.trouble)
    // The widget is as of its oldest cluster.
    assertEquals(SAVED - 7_200_000, model.savedAt)
  }

  @Test
  fun aClusterNeverReadCountsNothingAndSaysWhy() {
    val model = several(cluster to snapshot(listOf(cordoned("n1"))), prod to null, troubles = mapOf(prod.key to FailureKind.SIGN_IN))
    assertTrue(model.read)
    assertEquals(1, model.count)
    assertEquals(SAVED, model.savedAt)
    assertEquals(ClusterReport("prod", "lookout://now?cluster=prod", null, 0, 0, emptyList(), null, FailureKind.SIGN_IN), model.clusters[1])
  }

  @Test
  fun aClusterNotReadIsToldInTheWordsAndToneOfNow() {
    val model = several(cluster to snapshot(emptyList()), prod to snapshot(emptyList()), troubles = mapOf(prod.key to FailureKind.CREDENTIALS, cluster.key to FailureKind.NO_ANSWER))
    val refused = model.clusters.single { it.cluster == "prod" }.notice!!
    assertEquals("Credentials refused", refused.title.en())
    assertEquals(Tone.CRITICAL, refused.tone)
    assertEquals("Connection timed out", model.clusters.single { it.cluster == "admin@lab" }.notice!!.title.en())
    assertEquals(R.drawable.widget_stale_critical, NowWidgetViews.staleGlyph(refused.tone))
  }

  @Test
  fun contentThatMissedItsReadsSaysItWasNotReadSince() {
    fun of(vararg reports: ClusterReport) = NowWidgetModels.of(reports.toList(), namesHidden = false) as NowWidgetModel.Report
    fun report(c: StoredCluster, trouble: FailureKind? = null, checking: Boolean = false, old: Boolean = true) =
      NowWidgetModels.report(c, snapshot(emptyList()), emptyMap(), false, NOW, listOf(cluster, prod), trouble, checking = checking, old = old)
    val lone = of(report(cluster))
    assertEquals("not read since", lone.staleWhy?.en())
    assertEquals(Tone.CAUTION, lone.stale)
    assertEquals(null, of(report(cluster, old = false)).staleWhy)
    assertEquals(null, of(report(cluster, old = false)).stale)
    // A read that failed says why, and one under way is waited for.
    assertEquals("Credentials refused", of(report(cluster, FailureKind.CREDENTIALS)).staleWhy?.en())
    assertEquals(Tone.CRITICAL, of(report(cluster, FailureKind.CREDENTIALS)).stale)
    assertEquals(null, of(report(cluster, checking = true)).staleWhy)
    assertEquals(null, of(report(cluster, checking = true)).stale)
    // One of several is enough, and an old quiet may hide trouble.
    val both = of(report(cluster, old = false), report(prod))
    assertEquals("not read since", both.staleWhy?.en())
    assertEquals(Tone.CAUTION, both.stale)
    assertEquals(R.string.widget_not_all_read, both.quiet)
    // The line under the headline says why each of several failed.
    assertEquals(null, of(report(cluster, old = false), report(prod, FailureKind.NO_ANSWER)).staleWhy)
  }

  @Test
  fun aClusterStillBeingReadSaysSoBesideTheOthers() {
    val model =
      NowWidgetModels.of(
        listOf(
          NowWidgetModels.report(cluster, snapshot(listOf(cordoned("n1"))), emptyMap(), false, NOW, listOf(cluster, prod), tagged = true),
          // Its last read did not answer; this one is under way.
          NowWidgetModels.report(prod, snapshot(emptyList()), emptyMap(), false, NOW, listOf(cluster, prod), FailureKind.NO_ANSWER, tagged = true, checking = true),
        ),
        namesHidden = false,
      ) as NowWidgetModel.Report
    assertEquals(listOf("admin@lab 1", "prod 0, refreshing…"), model.clusters.map { it.line.en() })
    assertEquals(1, model.count)
    // One never read is checked, as Now's headline says it.
    assertEquals("prod: Checking…", model.clusters[1].copy(savedAt = null).line.en())
  }

  @Test
  fun eachClusterOfSeveralSaysItsCountOrWhyItWasNotRead() {
    val model = several(cluster to snapshot(listOf(cordoned("n1"))), prod to null, troubles = mapOf(prod.key to FailureKind.NO_ANSWER))
    assertEquals(listOf("admin@lab 1", "prod: Connection timed out"), model.clusters.map { it.line.en() })
    assertEquals("prod not read", several(cluster to null, prod to null).clusters[1].line.en())
  }

  @Test
  fun oldContentIsNeverQuieterThanNowsStrip() {
    // A role that may not read is gray on a page with nothing, amber over content kept from before, as on Now.
    val model = several(cluster to snapshot(emptyList()), prod to null, troubles = mapOf(cluster.key to FailureKind.FORBIDDEN, prod.key to FailureKind.FORBIDDEN))
    val kept = model.clusters.single { it.cluster == "admin@lab" }.notice!!
    assertEquals(FailureKind.FORBIDDEN.toNotice().stale(java.time.Instant.ofEpochMilli(SAVED)).tone, kept.tone)
    assertEquals(R.drawable.widget_stale_caution, NowWidgetViews.staleGlyph(kept.tone))
    assertEquals(Tone.NEUTRAL, model.clusters.single { it.cluster == "prod" }.notice!!.tone)
  }

  @Test
  fun lockedSeveralShowCountsPerClusterOnly() {
    val model = several(cluster to snapshot(listOf(failing("payments-api"))), prod to snapshot(listOf(cordoned("worker-secret"))), namesHidden = true)
    assertEquals(listOf(1, 1), model.clusters.map { it.count })
    assertTrue(model.items.isEmpty())
    listOf("worker-secret", "payments-api").forEach { assertFalse(it, it in model.toString()) }
  }

  @Test
  fun aMachineRebootedFromHereNeedsNobody() {
    val node = KubeNode(NodeMeta(name = "worker-1"), status = NodeStatus(addresses = listOf(NodeAddress("InternalIP", "10.0.0.5"))))
    val saved = snapshot(listOf(AttentionItem.NodeNotReady(node)))
    val count = { reboots: Map<String, Long> -> NowWidgetModels.report(cluster, saved, emptyMap(), false, NOW, reboots = reboots).count }
    assertEquals(1, count(emptyMap()))
    assertEquals(0, count(mapOf("10.0.0.5" to SAVED)))
  }

  private companion object {
    const val SAVED = 1_765_100_000_000L
    const val NOW = SAVED + 3_600_000L
  }
}
