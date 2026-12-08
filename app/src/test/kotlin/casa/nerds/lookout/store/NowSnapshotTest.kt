package casa.nerds.lookout.store

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.WorkloadRef
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class NowSnapshotTest {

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
        certificates = listOf(AttentionItem.Certificate("media", "tv", raw("Expired 2 d ago"), failing = true)),
        databases = listOf(AttentionItem.Database("media", "pg-main", raw("No primary"), failing = true)),
        vpas = listOf(AttentionItem.OomBelowTarget("media", "Deployment", "worker", "worker", "worker", "250 MiB", "48 MiB", limit = true, killedAt = "2026-12-08T00:59:21Z")),
      )
    val json = Json { ignoreUnknownKeys = true }
    val back = json.decodeFromString(NowSnapshot.serializer(), json.encodeToString(NowSnapshot.serializer(), snapshot))
    assertEquals(snapshot, back)
  }
}
