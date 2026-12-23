package casa.nerds.lookout.store

import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.VpaModule
import casa.nerds.lookout.kube.OomKill
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.WorkloadRef
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class NowSnapshotTest {

  @Test
  fun thePodsTileLeavesFinishedPodsOutOfBothNumbers() {
    fun pod(phase: String) = KubePod(status = PodStatus(phase = phase))
    val summary = NowSummary().withPods(listOf(pod("Running"), pod("Running"), pod("Succeeded"), pod("Succeeded"), pod("Pending"), pod("Failed")))
    // "2/4 pods running": the Completed pods are not to run, the pending and failed ones are.
    assertEquals(2, summary.podsRunning)
    assertEquals(4, summary.pods)
    assertEquals(NowSummary(podsRunning = 0, podsFailing = 0, pods = 0), NowSummary().withPods(listOf(pod("Succeeded"))))
  }

  @Test
  fun survivesARoundTrip() {
    val snapshot =
      NowSnapshot(
        core = listOf(AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", "ml"), "CrashLoopBackOff", 16, listOf(KubePod(PodMeta(name = "ml-1", namespace = "media"))))),
        gitOps = listOf(AttentionItem.GitOpsApp("media", "argocd", "Synced", "Degraded")),
        storage = listOf(AttentionItem.Storage("HEALTH_WARN", "1 host down")),
        firstFailureLog = "CUDA error",
        summary = NowSummary(nodesReady = 5, nodes = 6, podsRunning = 266, pods = 283),
        savedAt = 42,
        modules = mapOf(IntegrationKind.CERT_MANAGER to listOf(CertManagerModule.item("media", "tv", raw("Expired 2 d ago"), failing = true)), IntegrationKind.VERTICAL_POD_AUTOSCALER to listOf(VpaModule.item(OomKill("media", "Deployment", "worker", "app", "worker-vpa", "250 MiB", "48 MiB", limit = true, killedAt = "2026-12-08T00:59:21Z")).copy(message = raw("Memory limit 48 MiB")))),
        webhooks = listOf(AttentionItem.Webhook("ValidatingWebhookConfiguration", "volume-guard", listOf("pods.guard.dev"), listOf("media/volume-guard"), failClosed = true, skipped = listOf("media/audit"))),
        webhooksSince = mapOf("ValidatingWebhookConfiguration|volume-guard" to 40L),
        webhooksAt = 41L,
      )
    val json = Json { ignoreUnknownKeys = true }
    val back = json.decodeFromString(NowSnapshot.serializer(), json.encodeToString(NowSnapshot.serializer(), snapshot))
    assertEquals(snapshot, back)
  }
}
