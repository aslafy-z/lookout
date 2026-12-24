package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodUseTest {
  private val summary =
    KubeClient.json.decodeFromString(
      StatsSummary.serializer(),
      """{"node":{"nodeName":"worker-1"},"pods":[
        {"podRef":{"name":"web-1","namespace":"media","uid":"a"},"cpu":{"time":"2026-12-24T10:00:00Z","usageNanoCores":250000000},"memory":{"usageBytes":900000000,"workingSetBytes":536870912},"ephemeral-storage":{"usedBytes":1048576,"capacityBytes":10}},
        {"podRef":{"name":"db-0","namespace":"media"},"cpu":{"usageNanoCores":1500000000},"memory":{"workingSetBytes":1610612736},"ephemeral-storage":{"usedBytes":5368709120}},
        {"podRef":{"name":"new-1","namespace":"media"},"volume":[]}]}""",
    )

  private val uses = PodUses.of(summary)

  private fun pod(name: String) = PodSummary("media", name, "worker-1", "Running", 1, 1, 0)

  @Test
  fun aPodSaysItsWorkingSetItsCpuAndItsDisk() {
    val web = uses.getValue("media/web-1")
    assertEquals(PodUse(memory = 536870912.0, cores = 0.25, disk = 1048576.0), web)
    assertEquals(listOf("512Mi", "512Mi", "250m", "1Mi"), PodSort.entries.map { it.said(web) })
    // Just started: the kubelet measured nothing of it yet.
    assertNull(PodSort.STATE.said(uses.getValue("media/new-1")))
  }

  @Test
  fun theLargestUseComesFirstAndWhatIsNotKnownLast() {
    val pods = listOf("gone-1", "new-1", "web-1", "db-0").map(::pod)
    assertEquals(pods, PodUses.sorted(pods, uses, PodSort.STATE))
    for (sort in listOf(PodSort.MEMORY, PodSort.CPU, PodSort.DISK)) assertEquals("$sort", listOf("db-0", "web-1", "gone-1", "new-1"), PodUses.sorted(pods, uses, sort).map { it.name })
  }

  @Test
  fun aMachineUnderPressureOpensOnWhatItIsShortOf() {
    assertEquals(PodSort.STATE, PodSort.first(emptyList()))
    assertEquals(PodSort.STATE, PodSort.first(listOf("PIDPressure")))
    assertEquals(PodSort.MEMORY, PodSort.first(listOf("DiskPressure", "MemoryPressure")))
    assertEquals(PodSort.DISK, PodSort.first(listOf("DiskPressure")))
  }
}
