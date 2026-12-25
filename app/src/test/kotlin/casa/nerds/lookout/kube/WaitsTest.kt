package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitsTest {
  private fun psi(some: Double) = """"psi":{"full":{"total":1,"avg10":0,"avg60":0,"avg300":0.5},"some":{"total":9,"avg10":90,"avg60":80,"avg300":$some}}"""

  /** A machine whose disk is slow, as the kubelet of Kubernetes 1.36 tells it, and a pod of an older one, which tells nothing. */
  private val summary =
    KubeClient.json.decodeFromString(
      StatsSummary.serializer(),
      """{"node":{"nodeName":"worker-1","cpu":{"time":"2026-12-25T02:00:00Z","usageNanoCores":9,${psi(2.4)}},"memory":{"workingSetBytes":9,${psi(0.0)}},"io":{"time":"2026-12-25T02:00:00Z",${psi(55.7)}}},"pods":[
        {"podRef":{"name":"films-0","namespace":"media"},"cpu":{"usageNanoCores":9,${psi(3.2)}},"memory":{"workingSetBytes":9,${psi(15.02)}},"io":{${psi(50.85)}}},
        {"podRef":{"name":"web-1","namespace":"media"},"cpu":{"usageNanoCores":9,${psi(12.0)}},"memory":{${psi(0.0)}},"io":{${psi(0.4)}}},
        {"podRef":{"name":"calm-1","namespace":"media"},"cpu":{${psi(0.1)}},"memory":{${psi(0.0)}},"io":{${psi(0.0)}}},
        {"podRef":{"name":"old-1","namespace":"media"},"cpu":{"usageNanoCores":9},"memory":{"workingSetBytes":9}}]}""",
    )

  private val waits = Waits.byPod(summary)

  @Test
  fun aPodSaysWhatItWaitsForTheMostThenTheRest() {
    val films = waits.getValue("media/films-0")
    assertEquals("disk 51 %" to "Share of the last 5 min some process waited \u00b7 memory 15 % \u00b7 CPU 3 %", films.said.en() to films.words?.en())
    assertEquals("CPU 12 %" to "Share of the last 5 min some process waited", waits.getValue("media/web-1").let { it.said.en() to it.words?.en() })
    val calm = waits.getValue("media/calm-1")
    assertEquals("none", calm.said.en())
    assertNull(calm.words)
    assertNull("its kubelet does not count it", waits["media/old-1"])
  }

  @Test
  fun aShortWaitIsToldOnlyToWhoAsks() {
    assertTrue(waits.getValue("media/web-1").told)
    assertFalse(waits.getValue("media/calm-1").told)
    assertFalse(Waits(cpu = 9.9, memory = 0.0, disk = 0.0).told)
  }

  @Test
  fun aWorkloadTellsThePodThatWaitsTheMost() {
    val most = Waits.most(waits, "media", listOf("web-1", "films-0", "old-1"))
    assertEquals("Share of the last 5 min some process waited \u00b7 films-0 \u00b7 memory 15 % \u00b7 CPU 3 %", most?.words?.en())
    assertNull("it is the only one", Waits.most(waits, "media", listOf("films-0"))?.pod)
    assertNull(Waits.most(waits, "home", listOf("films-0")))
  }

  @Test
  fun thePodsOfAMachineAreOrderedByWhatTheyWait() {
    val uses = PodUses.of(summary)
    val pods = listOf("old-1", "calm-1", "web-1", "films-0").map { PodSummary("media", it, "worker-1", "Running", 1, 1, 0) }
    assertEquals(listOf("films-0" to "disk 51 %", "web-1" to "CPU 12 %", "calm-1" to null, "old-1" to null), PodUses.sorted(pods, uses, PodSort.WAITS).map { p -> p.name to uses["media/${p.name}"]?.let(PodSort.WAITS::said)?.en() })
    assertNull("a wait has no request", PodSort.WAITS.beside(uses.getValue("media/films-0"), PodRequests(mapOf("cpu" to 1.0))))
  }

  @Test
  fun oneAnswerOfAKubeletTellsTheMachineToo() {
    val machine = summary.node.let { Waits.of(it.cpu, it.memory, it.io) }
    assertEquals("disk 56 %", machine?.said?.en())
  }
}
