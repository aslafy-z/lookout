package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class TopTest {
  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun podsSumTheirContainersInTheOrderAsked() {
    val body =
      """{"kind":"PodMetricsList","items":[""" +
        """{"metadata":{"name":"web-1","namespace":"media"},"timestamp":"2026-12-06T18:00:00Z","window":"20s","containers":[{"name":"app","usage":{"cpu":"250m","memory":"100Mi"}},{"name":"proxy","usage":{"cpu":"1500000n","memory":"20Mi"}}]},""" +
        """{"metadata":{"name":"web-0","namespace":"media"},"containers":[{"name":"app","usage":{"cpu":"1","memory":"1Gi"}}]},""" +
        """{"metadata":{"name":"other","namespace":"media"},"containers":[{"name":"app","usage":{"cpu":"5","memory":"5Gi"}}]}""" +
        """]}"""
    val list = json.decodeFromString(PodMetricsList.serializer(), body)
    val pods = Top.pods(list, listOf("web-0", "web-1", "web-2"))
    assertEquals(listOf("web-0", "web-1"), pods.map { it.first })
    assertEquals(NodeUsage(1.0, 1024.0 * 1024 * 1024), pods[0].second)
    assertEquals(0.2515, pods[1].second.cpuCores!!, 1e-9)
    assertEquals(120.0 * 1024 * 1024, pods[1].second.memoryBytes!!, 1e-6)
  }

  @Test
  fun aNodeReadsItsUsage() {
    assertEquals(NodeUsage(0.171, 2.0 * 1024 * 1024 * 1024), Top.node(NodeMetrics(ObjectMeta(name = "n"), mapOf("cpu" to "171m", "memory" to "2Gi"))))
  }

  @Test
  fun aSumOfNothingKnownIsUnknown() {
    assertEquals(null, Top.sum(listOf(null, null)))
    assertEquals(3.0, Top.sum(listOf(1.0, null, 2.0))!!, 0.0)
  }
}
