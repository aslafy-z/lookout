package casa.nerds.lookout.widget

import casa.nerds.lookout.store.NowTile

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateWaiting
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
      cronJobs = emptyMap(),
      warnings = listOf(warning("2026-12-07T11:30:00Z"), warning("2026-12-07T09:00:00Z")),
      claims = emptyList(),
    )

  @Test
  fun derivesNowsItemsAndTilesAsNowDoes() {
    val snapshot = reads.snapshot(previous = null, now = now)
    assertEquals(listOf("api-1", "w2"), snapshot.core!!.map { (it as? AttentionItem.FailingWorkload)?.workload?.name ?: (it as AttentionItem.NodeNotReady).node.metadata.name })
    assertEquals(NowSummary(nodesReady = 1, nodes = 2, podsRunning = 2, podsFailing = 1, pods = 2, warningsLastHour = 1, helmWarn = false, limited = false), snapshot.summary)
    assertEquals(now.toEpochMilli(), snapshot.savedAt)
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
    assertNull(summary.apps)
    assertNull(summary.cephHealth)
    assertNull(summary.helmReleases)
  }

  @Test
  fun alertsThatPageBecomeItemsAndEveryFiringOneCounts() {
    val paging = AmAlert(labels = mapOf("alertname" to "Down", "severity" to "critical"), fingerprint = "a")
    val warn = AmAlert(labels = mapOf("alertname" to "Slow", "severity" to "warning"), fingerprint = "b")
    val silenced = AmAlert(labels = mapOf("alertname" to "Muted", "severity" to "critical"), fingerprint = "c", status = AmStatus(silencedBy = listOf("s")))
    val snapshot = reads.copy(alerts = listOf(paging, warn, silenced)).snapshot(null, now)
    assertEquals(2, snapshot.summary.firingAlerts)
    assertEquals(1, snapshot.summary.criticalAlerts)
    assertEquals(listOf("Down"), snapshot.alerts.map { (it as AttentionItem.Alert).name })
  }

  @Test
  fun anAlertOfSeverityNoneIsNotCounted() {
    // The Watchdog of kube-prometheus-stack always fires, to show alerting works; InfoInhibitor serves inhibit rules.
    val watchdog = AmAlert(labels = mapOf("alertname" to "Watchdog", "severity" to "none"), fingerprint = "w")
    val warn = AmAlert(labels = mapOf("alertname" to "Slow", "severity" to "warning"), fingerprint = "b")
    assertEquals(0, reads.copy(alerts = listOf(watchdog)).snapshot(null, now).summary.firingAlerts)
    assertEquals(1, reads.copy(alerts = listOf(watchdog, warn)).snapshot(null, now).summary.firingAlerts)
  }

  @Test
  fun anIntegrationThatFailedKeepsWhatItLastSaid() {
    val down = listOf(AttentionItem.Alert("Down", emptyList()))
    val previous = NowSnapshot(core = emptyList(), gitOps = emptyList(), storage = emptyList(), firstFailureLog = null, summary = NowSummary(firingAlerts = 4), savedAt = 1, alerts = down)
    val snapshot = reads.copy(failed = setOf(IntegrationKind.ALERTMANAGER)).snapshot(previous, now)
    assertEquals(down, snapshot.alerts)
    assertEquals(4, snapshot.summary.firingAlerts)
    // The rest is read again.
    assertEquals(2, snapshot.summary.nodes)
  }

  @Test
  fun keepsWhatABackgroundReadDoesNotAskFor() {
    val talos = listOf(AttentionItem.TalosServices("cp-1", "10.0.0.1", listOf("etcd")))
    val etcd = listOf(AttentionItem.Etcd(null, listOf("NOSPACE"), 3, 3))
    val volumes = listOf(AttentionItem.VolumeFilling("db", "pg-main-1", 91, null, 91, 100, listOf("pg-main-1")))
    val rules = listOf(AttentionItem.AlertRules("vmalert", 1, 12, "bad query"))
    val webhooks = listOf(AttentionItem.Webhook("ValidatingWebhookConfiguration", "volume-guard", listOf("pods.guard.dev"), listOf("media/volume-guard"), failClosed = true))
    val since = mapOf("ValidatingWebhookConfiguration|volume-guard" to 1L)
    val previous = NowSnapshot(core = emptyList(), gitOps = emptyList(), storage = emptyList(), firstFailureLog = "panic", summary = NowSummary(etcdMembers = 3), savedAt = 1, talos = talos, etcd = etcd, volumes = volumes, alertRules = rules, webhooks = webhooks, webhooksSince = since, webhooksAt = 1)
    val snapshot = reads.snapshot(previous, now)
    // The admission read failed: the webhooks stay as the last snapshot said; read, none is down.
    assertEquals(webhooks, snapshot.webhooks)
    assertEquals(since, snapshot.webhooksSince)
    assertEquals(1L, snapshot.webhooksAt)
    val answered = reads.copy(admission = AdmissionRead()).snapshot(previous, now)
    assertEquals(emptyList<AttentionItem>(), answered.webhooks)
    assertEquals(emptyMap<String, Long>(), answered.webhooksSince)
    assertEquals(now.toEpochMilli(), answered.webhooksAt)
    assertEquals(talos, snapshot.talos)
    assertEquals(etcd, snapshot.etcd)
    assertEquals(volumes, snapshot.volumes)
    assertEquals(rules, snapshot.alertRules)
    assertEquals(3, snapshot.summary.etcdMembers)
    // The log line was of a pod that may have changed since: the app reads it again.
    assertNull(snapshot.firstFailureLog)
  }
}
