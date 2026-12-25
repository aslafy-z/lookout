package casa.nerds.lookout.widget

import casa.nerds.lookout.integrations.AlertmanagerModule
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.ModuleObject
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.store.NowTile

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.JobRun
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.kube.ObjectReference
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.ReplicaCount
import casa.nerds.lookout.kube.StateTerminated
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowReadsTest {
  private val now = Instant.parse("2026-12-07T12:00:00Z")

  private fun node(name: String, ready: Boolean) = KubeNode(NodeMeta(name = name), status = NodeStatus(conditions = listOf(NodeCondition("Ready", if (ready) "True" else "False"))))

  private fun running(name: String) = KubePod(PodMeta(name = name, namespace = "shop"), status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("app", ready = true))))

  private fun crashing(name: String) =
    KubePod(PodMeta(name = name, namespace = "shop"), status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("app", restartCount = 7, state = ContainerState(waiting = StateWaiting("CrashLoopBackOff"))))))

  private fun warning(at: String) = KubeEvent(ObjectMeta(name = "e-$at", uid = at), type = "Warning", lastTimestamp = at)

  private val reads =
    NowReads(
      nodes = listOf(node("w1", ready = true), node("w2", ready = false)),
      pods = listOf(running("web-1"), crashing("api-1"), KubePod(PodMeta(name = "migrate-1", namespace = "shop"), status = PodStatus(phase = "Succeeded"))),
      jobs = JobHistory(),
      warnings = listOf(warning("2026-12-07T11:30:00Z"), warning("2026-12-07T09:00:00Z")),
      claims = emptyList(),
    )

  @Test
  fun derivesNowsItemsAndTilesAsNowDoes() {
    val snapshot = reads.snapshot(previous = null, now = now)
    assertEquals(listOf("api-1", "w2"), snapshot.core!!.map { (it as? AttentionItem.FailingWorkload)?.workload?.name ?: (it as AttentionItem.NodeNotReady).node.metadata.name })
    assertEquals(NowSummary(nodesReady = 1, nodes = 2, podsRunning = 2, podsFailing = 1, pods = 2, warningsLastHour = 1, limited = false), snapshot.summary)
    assertEquals(now.toEpochMilli(), snapshot.savedAt)
  }

  @Test
  fun anAccessThatWasNotToldKeepsWhatWasKnownOfIt() {
    val untold = reads.copy(limited = null, within = emptyList())
    val some = NowSnapshot(core = emptyList(), firstFailureLog = null, summary = NowSummary(limited = true, within = listOf("shop")), savedAt = 1)
    assertEquals(true, untold.snapshot(some, now).summary.limited)
    assertEquals(listOf("shop"), untold.snapshot(some, now).summary.within)
    assertNull("never told", untold.snapshot(null, now).summary.limited)
    assertEquals("told anew", emptyList<String>(), reads.snapshot(some, now).summary.within)
  }

  @Test
  fun listsTheCredentialsMayNotReadAreRefusedNotCountedAsNone() {
    val summary = reads.copy(nodes = emptyList(), warnings = emptyList(), refused = setOf(NowTile.NODES, NowTile.WARNINGS), limited = true).snapshot(null, now).summary
    assertNull(summary.nodes)
    assertNull(summary.nodesReady)
    assertNull(summary.warningsLastHour)
    assertEquals(setOf(NowTile.NODES, NowTile.WARNINGS), summary.refused)
    assertEquals(true, summary.limited)
  }

  @Test
  fun anIntegrationNotReadLeavesItsTileEmpty() {
    val summary = reads.snapshot(null, now).summary
    assertNull(summary.firingAlerts)
  }

  private fun firing(vararg alerts: AmAlert) = AlertmanagerModule.firing(Integration(IntegrationKind.ALERTMANAGER, raw("")) to alerts.toList())

  @Test
  fun alertsThatPageBecomeItemsAndEveryFiringOneCounts() {
    val paging = AmAlert(labels = mapOf("alertname" to "Down", "severity" to "critical"), fingerprint = "a")
    val warn = AmAlert(labels = mapOf("alertname" to "Slow", "severity" to "warning"), fingerprint = "b")
    val silenced = AmAlert(labels = mapOf("alertname" to "Muted", "severity" to "critical"), fingerprint = "c", status = AmStatus(silencedBy = listOf("s")))
    val snapshot = reads.copy(firing = firing(paging, warn, silenced)).snapshot(null, now)
    assertEquals(2, snapshot.summary.firingAlerts)
    assertEquals(1, snapshot.summary.criticalAlerts)
    assertEquals(listOf("Down"), snapshot.alerts.map { (it as AttentionItem.Alert).name })
  }

  @Test
  fun anAlertOfSeverityNoneIsNotCounted() {
    // The Watchdog of kube-prometheus-stack always fires, to show alerting works; InfoInhibitor serves inhibit rules.
    val watchdog = AmAlert(labels = mapOf("alertname" to "Watchdog", "severity" to "none"), fingerprint = "w")
    val warn = AmAlert(labels = mapOf("alertname" to "Slow", "severity" to "warning"), fingerprint = "b")
    assertEquals(0, reads.copy(firing = firing(watchdog)).snapshot(null, now).summary.firingAlerts)
    assertEquals(1, reads.copy(firing = firing(watchdog, warn)).snapshot(null, now).summary.firingAlerts)
  }

  @Test
  fun anIntegrationThatFailedKeepsWhatItLastSaid() {
    val down = listOf(AttentionItem.Alert("Down", emptyList()))
    val previous = NowSnapshot(core = emptyList(), firstFailureLog = null, summary = NowSummary(firingAlerts = 4), savedAt = 1, alerts = down)
    val snapshot = reads.copy(failed = setOf(IntegrationKind.ALERTMANAGER)).snapshot(previous, now)
    assertEquals(down, snapshot.alerts)
    assertEquals(4, snapshot.summary.firingAlerts)
    // The rest is read again.
    assertEquals(2, snapshot.summary.nodes)
  }

  @Test
  fun whatOnlyTheAppReadsKeepsItsTimeAndGoesWithItsMachine() {
    fun services(machine: String) = TalosItem.Services(machine, "10.0.0.1", listOf("etcd"))
    fun stage(machine: String) = TalosItem.Stage(machine, "10.0.0.1", "booting", "2026-12-07T10:00:00Z")
    fun disk(node: String) = AttentionItem.NodePressure(node, emptyList())
    val previous =
      NowSnapshot(core = emptyList(), firstFailureLog = null, summary = NowSummary(), savedAt = 5, talos = listOf(services("w1"), services("gone")), fleet = listOf(stage("new")), volumes = listOf(disk("w2"), disk("gone")))
    val first = reads.snapshot(previous, now)
    assertEquals("the app saved it then", 5L, first.appReadAt)
    assertEquals(listOf<AttentionItem>(services("w1")), first.talos)
    assertEquals(listOf<AttentionItem>(disk("w2")), first.volumes)
    assertEquals("a machine may tell of its stage before it joins", listOf<AttentionItem>(stage("new")), first.fleet)
    assertEquals("through the reads that follow", 5L, reads.snapshot(first, now.plusSeconds(60)).appReadAt)
    assertNull("nothing kept", reads.snapshot(null, now).appReadAt)
    val refused = reads.copy(nodes = emptyList(), refused = setOf(NowTile.NODES)).snapshot(previous, now)
    assertEquals("the nodes are not known", previous.talos, refused.talos)
  }

  @Test
  fun aModuleKeepsWhatItLastSaidOnlyWhenItsReadFailed() {
    val told = mapOf(IntegrationKind.CROSSPLANE to listOf(AttentionItem.OfModule(IntegrationKind.CROSSPLANE, "Website", "platform.example.com", "web", "blog", raw("not ready"), failing = true, "failing")))
    val previous = NowSnapshot(core = emptyList(), firstFailureLog = null, summary = NowSummary(), savedAt = 1, modules = told)
    assertEquals(told, reads.copy(failed = setOf(IntegrationKind.CROSSPLANE)).snapshot(previous, now).modules)
    assertEquals("not in use any more", emptyMap<IntegrationKind, List<AttentionItem>>(), reads.snapshot(previous, now).modules)
    val tiles = mapOf(IntegrationKind.KARPENTER to ModuleTile(raw("1/2"), raw("node pools"), ModuleObject("NodePool", "karpenter.sh", "", "")))
    assertEquals(tiles, reads.copy(failed = setOf(IntegrationKind.KARPENTER)).snapshot(previous.copy(tiles = tiles), now).tiles)
    assertEquals(emptyMap<IntegrationKind, ModuleTile>(), reads.snapshot(previous.copy(tiles = tiles), now).tiles)
    val fine = mapOf(IntegrationKind.CROSSPLANE to emptyList<AttentionItem>())
    assertEquals(fine, reads.copy(modules = fine).snapshot(previous, now).modules)
  }

  @Test
  fun keepsWhatABackgroundReadDoesNotAskFor() {
    val talos = listOf(TalosItem.Services("w1", "10.0.0.1", listOf("etcd")))
    val etcd = listOf(TalosItem.Etcd(null, listOf("NOSPACE"), 3, 3))
    val volumes = listOf(AttentionItem.VolumeFilling("db", "pg-main-1", 91, null, 91, 100, listOf("pg-main-1")))
    val rules = listOf(AttentionItem.AlertRules("vmalert", 1, 12, "bad query"))
    val webhooks = listOf(AttentionItem.Webhook("ValidatingWebhookConfiguration", "volume-guard", listOf("pods.guard.dev"), listOf("media/volume-guard"), failClosed = true))
    val since = mapOf("ValidatingWebhookConfiguration|volume-guard" to 1L)
    val previous = NowSnapshot(core = emptyList(), firstFailureLog = "panic", summary = NowSummary(etcdMembers = 3), savedAt = 1, talos = talos, etcd = etcd, volumes = volumes, alertRules = rules, webhooks = webhooks, webhooksSince = since, webhooksAt = 1)
    val snapshot = reads.snapshot(previous, now)
    // The admission read failed: the webhooks stay as the last snapshot said; read, none is down.
    assertEquals(webhooks, snapshot.webhooks)
    assertEquals(since, snapshot.webhooksSince)
    assertEquals(1L, snapshot.webhooksAt)
    val answered = reads.copy(admission = AdmissionRead()).snapshot(previous, now)
    assertEquals(emptyList<AttentionItem>(), answered.webhooks)
    assertEquals(emptyMap<String, Long>(), answered.webhooksSince)
    assertEquals(now.toEpochMilli(), answered.webhooksAt)
    val stuck = listOf(AttentionItem.StuckNamespace("old-shop", "2026-12-12T10:00:00Z"))
    ClusterWatch.entries.forEach { watch ->
      val held = previous.copy(watches = mapOf(watch to stuck))
      assertEquals("the read of $watch failed", stuck, reads.snapshot(held, now).watches[watch])
      assertEquals(emptyList<AttentionItem>(), reads.copy(watches = mapOf(watch to emptyList())).snapshot(held, now).watches[watch])
      assertEquals(stuck, reads.copy(watches = mapOf(watch to stuck)).snapshot(previous, now).watches[watch])
    }
    assertEquals(talos, snapshot.talos)
    assertEquals(etcd, snapshot.etcd)
    assertEquals(volumes, snapshot.volumes)
    assertEquals(rules, snapshot.alertRules)
    assertEquals(3, snapshot.summary.etcdMembers)
    // The log line was of a pod that may have changed since: the app reads it again.
    assertNull(snapshot.firstFailureLog)
  }

  @Test
  fun aPendingClaimHasItsLastWarning() {
    fun claim(name: String) = AttentionItem.PendingClaim("shop", name, "2026-12-07T10:00:00Z", "fast", classMissing = false)
    val event = KubeEvent(ObjectMeta(name = "e"), ObjectReference("PersistentVolumeClaim", "data", "shop"), "ProvisioningFailed", "pool is full", "Warning", lastTimestamp = "2026-12-07T11:58:00Z")
    val claims = reads.copy(claims = listOf(claim("data"), claim("cache")), warnings = listOf(event)).snapshot(null, now).claims
    assertEquals(listOf("ProvisioningFailed: pool is full", null), claims.map { (it as AttentionItem.PendingClaim).warning })
  }

  private fun short(name: String) = AttentionItem.ShortWorkload(WorkloadRef("StatefulSet", "shop", name), 1, 3, "exceeded quota", "2026-12-07T10:00:00Z")

  private fun before(core: List<AttentionItem> = emptyList(), claims: List<AttentionItem> = emptyList()) =
    NowSnapshot(core = core, firstFailureLog = null, summary = NowSummary(warningsLastHour = 7), savedAt = 1, claims = claims)

  @Test
  fun aCoreListThatFailedKeepsWhatItLastSaid() {
    val claim = listOf(AttentionItem.PendingClaim("shop", "data", "2026-12-06T10:00:00Z", "fast", classMissing = true))
    assertEquals(claim, reads.copy(unread = setOf(CoreList.CLAIMS)).snapshot(before(claims = claim), now).claims)
    assertEquals("read and empty, it is over", emptyList<AttentionItem>(), reads.snapshot(before(claims = claim), now).claims)
    val quiet = reads.copy(warnings = emptyList(), unread = setOf(CoreList.WARNINGS))
    assertEquals(7, quiet.snapshot(before(), now).summary.warningsLastHour)
    assertNull(quiet.snapshot(null, now).summary.warningsLastHour)
  }

  @Test
  fun aWorkloadShortOfPodsStaysWhileWhatTellsItIsUnread() {
    val previous = before(core = listOf(short("db"), short("api-1")))
    fun kept(reads: NowReads) = reads.snapshot(previous, now).core!!.filterIsInstance<AttentionItem.ShortWorkload>().map { it.workload.name }
    assertEquals(emptyList<String>(), kept(reads))
    assertEquals(listOf("db", "api-1"), kept(reads.copy(unread = setOf(CoreList.WORKLOADS))))
    // The counts were read: the one that has all of its pods is over.
    val counts = listOf(ReplicaCount(WorkloadRef("StatefulSet", "shop", "db"), 3, 1), ReplicaCount(WorkloadRef("StatefulSet", "shop", "api-1"), 3, 3))
    assertEquals(listOf("db"), kept(reads.copy(warnings = emptyList(), replicas = counts, unread = setOf(CoreList.WARNINGS))))
  }

  @Test
  fun aFailedJobStaysWhileTheJobsAreUnread() {
    val failed = listOf(AttentionItem.FailedJob("shop", "import", null), AttentionItem.FailingCronJob("shop", "backup", 1, "Failed", null))
    fun kept(reads: NowReads) = reads.snapshot(before(core = failed), now).core!!.filter { it in failed }
    assertEquals(emptyList<AttentionItem>(), kept(reads))
    assertEquals(failed, kept(reads.copy(unread = setOf(CoreList.CRON_JOBS))))
  }

  @Test
  fun aJobWhosePodsAreRefusedIsToldAndStaysWhileItsReadsAreMissing() {
    val refused = AttentionItem.ShortWorkload(WorkloadRef("Job", "shop", "migrate"), 0, 1, "exceeded quota: pods", "2026-12-07T11:40:00Z")
    val warning =
      KubeEvent(
        ObjectMeta(name = "e", uid = "e"),
        ObjectReference(kind = "Job", name = "migrate", namespace = "shop", apiVersion = "batch/v1"),
        reason = "FailedCreate",
        message = "Error creating: exceeded quota: pods",
        type = "Warning",
        firstTimestamp = "2026-12-07T11:40:00Z",
        lastTimestamp = "2026-12-07T11:59:00Z",
      )
    val jobs = JobHistory.of(listOf(JobRun("shop", "migrate", null, null, complete = false, failed = false)))
    fun kept(reads: NowReads, previous: NowSnapshot? = before(core = listOf(refused))) = reads.snapshot(previous, now).core!!.filterIsInstance<AttentionItem.ShortWorkload>()
    assertEquals(listOf(refused), kept(reads.copy(jobs = jobs, warnings = listOf(warning)), previous = null))
    assertEquals(listOf(refused), kept(reads.copy(jobs = jobs, warnings = emptyList(), unread = setOf(CoreList.WARNINGS))))
    assertEquals(listOf(refused), kept(reads.copy(unread = setOf(CoreList.CRON_JOBS))))
    assertEquals(emptyList<AttentionItem>(), kept(reads))
  }

  @Test
  fun aFailedRunIsItsCronJobsEvenWhenTheJobsAreUnread() {
    val run =
      KubePod(
        PodMeta(name = "backup-29771520-x", namespace = "shop", ownerReferences = listOf(OwnerReference("Job", "backup-29771520", controller = true))),
        status = PodStatus(phase = "Failed", containerStatuses = listOf(ContainerStatus("main", state = ContainerState(terminated = StateTerminated("Error", 1))))),
      )
    val core = reads.copy(pods = listOf(run), unread = setOf(CoreList.CRON_JOBS)).snapshot(null, now).core!!
    assertEquals(listOf("backup"), core.filterIsInstance<AttentionItem.FailingCronJob>().map { it.name })
  }
}
