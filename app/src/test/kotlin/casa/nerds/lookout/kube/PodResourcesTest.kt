package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodResourcesTest {

  private fun pod(json: String): KubePod = KubeClient.json.decodeFromString(KubePod.serializer(), json)

  private fun container(requests: String = "", limits: String = "", extra: String = "") =
    """{"name":"c","resources":{"requests":{$requests},"limits":{$limits}}$extra}"""

  private fun podOf(vararg containers: String, phase: String = "Running", more: String = "") =
    pod("""{"spec":{"containers":[${containers.joinToString(",")}]$more},"status":{"phase":"$phase"}}""")

  @Test
  fun sumsRequestsAndLimitsAcrossContainersAndPods() {
    val a = podOf(container(""""cpu":"250m","memory":"64Mi"""", """"cpu":"1","memory":"128Mi""""), container(""""cpu":"0.5","memory":"1G"""", """"cpu":"1500m","memory":"1Gi""""))
    val b = podOf(container(""""cpu":"250m","memory":"64Mi"""", """"cpu":"500m","memory":"128Mi""""))
    val cpu = PodResources.cpu(listOf(a, b))
    assertEquals(1.0, cpu.request!!, 1e-9)
    assertEquals(3.0, cpu.limit!!, 1e-9)
    assertEquals(0, cpu.unbounded)
    assertEquals(3, cpu.containers)
    val memory = PodResources.memory(listOf(a, b))
    assertEquals(2 * 64 * 1024.0 * 1024 + 1e9, memory.request!!, 1.0)
    assertEquals((128 + 128 + 1024) * 1024.0 * 1024, memory.limit!!, 1.0)
  }

  @Test
  fun aContainerWithoutALimitLeavesThePodsWithoutOne() {
    val levels = PodResources.memory(listOf(podOf(container(""""memory":"64Mi"""", """"memory":"128Mi""""), container(""""memory":"32Mi""""))))
    assertEquals(96 * 1024.0 * 1024, levels.request!!, 1.0)
    assertNull(levels.limit)
    assertEquals(1, levels.unbounded)
    assertEquals(2, levels.containers)
  }

  @Test
  fun nothingSetIsNoRequestAndNoLimit() {
    val levels = PodResources.cpu(listOf(pod("""{"spec":{"containers":[{"name":"c"}]}}""")))
    assertEquals(ResourceLevels(null, null, 1, 1), levels)
    assertEquals(ResourceLevels(null, null, 0, 0), PodResources.cpu(emptyList()))
  }

  @Test
  fun onlySidecarsCountAmongInitContainers() {
    val init = container(""""cpu":"2"""", """"cpu":"2"""")
    val sidecar = container(""""cpu":"100m"""", """"cpu":"200m"""", ""","restartPolicy":"Always"""")
    val levels = PodResources.cpu(listOf(podOf(container(""""cpu":"100m"""", """"cpu":"300m""""), more = ""","initContainers":[$init,$sidecar]""")))
    assertEquals(0.2, levels.request!!, 1e-9)
    assertEquals(0.5, levels.limit!!, 1e-9)
    assertEquals(2, levels.containers)
  }

  @Test
  fun podLevelResourcesStandForTheContainers() {
    val levels = PodResources.cpu(listOf(podOf(container(""""cpu":"100m""""), container(), more = ""","resources":{"requests":{"cpu":"400m"},"limits":{"cpu":"1"}}""")))
    assertEquals(0.4, levels.request!!, 1e-9)
    assertEquals(1.0, levels.limit!!, 1e-9)
    assertEquals(0, levels.unbounded)
  }

  @Test
  fun endedPodsHoldNothing() {
    val done = podOf(container(""""cpu":"1"""", """"cpu":"1""""), phase = "Succeeded")
    val failed = podOf(container(""""cpu":"1"""", """"cpu":"1""""), phase = "Failed")
    val running = podOf(container(""""cpu":"100m"""", """"cpu":"200m""""))
    assertEquals(ResourceLevels(0.1, 0.2, 0, 1), PodResources.cpu(listOf(done, failed, running)))
  }


  @Test
  fun theOverheadCountsAndTheInitStepIsKeptByTheScheduler() {
    val init = container(""""cpu":"2"""")
    val pod = podOf(container(""""cpu":"100m"""", """"cpu":"300m""""), more = ""","overhead":{"cpu":"250m"},"initContainers":[$init]""")
    val levels = PodResources.cpu(listOf(pod))
    assertEquals(0.35, levels.request!!, 1e-9)
    assertEquals(0.55, levels.limit!!, 1e-9)
    assertEquals(4.5, PodResources.cpuKept(listOf(pod, pod))!!, 1e-9)
    assertNull(PodResources.memoryKept(emptyList()))
  }
}
