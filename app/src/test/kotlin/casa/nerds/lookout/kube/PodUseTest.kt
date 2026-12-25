package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.jsonObject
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
    assertEquals(listOf("512Mi", "512Mi", "250m", "1Mi", null), PodSort.entries.map { it.said(web)?.en() })
    // Just started: the kubelet measured nothing of it yet.
    assertNull(PodSort.STATE.said(uses.getValue("media/new-1")))
  }

  @Test
  fun theLargestUseComesFirstAndWhatIsNotKnownLast() {
    val pods = listOf("gone-1", "new-1", "web-1", "db-0").map(::pod)
    assertEquals(pods, PodUses.sorted(pods, uses, PodSort.STATE))
    for (sort in listOf(PodSort.MEMORY, PodSort.CPU, PodSort.DISK)) assertEquals("$sort", listOf("db-0", "web-1", "gone-1", "new-1"), PodUses.sorted(pods, uses, sort).map { it.name })
  }

  private fun bound(name: String, requests: String, priority: Int? = null) =
    KubeClient.json
      .parseToJsonElement(
        """{"metadata":{"name":"$name","namespace":"media"},"spec":{${priority?.let { "\"priority\":$it," }.orEmpty()}"containers":[{"name":"app","resources":{"requests":$requests}}]},"status":{"phase":"Running"}}"""
      )
      .jsonObject

  @Test
  fun aUseIsToldNextToWhatThePodAsksFor() {
    val asks = NodeResources.asks(listOf(bound("web-1", """{"memory":"128Mi","cpu":"500m"}"""), bound("db-0", """{"memory":"8Gi"}""", priority = 1000))).byPod
    assertEquals(PodRequests(mapOf("cpu" to 0.5, "memory" to 134217728.0)), asks["media/web-1"])
    assertEquals(1000, asks.getValue("media/db-0").priority)
    fun said(name: String, sort: PodSort) = sort.beside(uses.getValue("media/$name"), asks.getValue("media/$name"))?.let { it.said.en() to it.over }
    assertEquals("asks 128Mi" to true, said("web-1", PodSort.MEMORY))
    assertEquals("asks 500m" to false, said("web-1", PodSort.CPU))
    assertEquals("asks none" to true, said("web-1", PodSort.DISK))
    assertEquals("asks 8Gi" to false, said("db-0", PodSort.MEMORY))
    assertNull("the state orders them", said("web-1", PodSort.STATE))
    assertNull("nothing was measured", PodSort.MEMORY.beside(uses.getValue("media/new-1"), asks.getValue("media/web-1")))
  }

  @Test
  fun aMachineShortOfMemoryListsWhatItEvictsFirst() {
    fun use(memory: Double) = PodUse(memory * GI, null, null)
    fun asks(memory: Double, priority: Int = 0) = PodRequests(mapOf("memory" to memory * GI), priority)
    val pods = listOf("db", "web", "cache", "agent", "small", "new").map(::pod)
    val used = mapOf("media/db" to use(6.0), "media/web" to use(2.0), "media/cache" to use(3.0), "media/agent" to use(4.0), "media/small" to use(0.5))
    val asked = mapOf("media/db" to asks(8.0), "media/web" to asks(0.125), "media/cache" to asks(2.0), "media/agent" to asks(1.0, priority = 2_000_000_000), "media/small" to asks(1.0), "media/new" to asks(1.0))
    // Over what they ask for: web by the most, then cache; agent matters more than both. Under it: small by the least.
    assertEquals(listOf("web", "cache", "agent", "small", "db", "new"), PodUses.evicted(pods, used, asked, PodSort.MEMORY).map { it.name })
    assertEquals(listOf(true, false, false), listOf(PodSort.MEMORY, PodSort.CPU, PodSort.DISK).map { it.evicts(listOf("MemoryPressure")) })
    assertEquals(listOf(false, false, false, true, false), PodSort.entries.map { it.evicts(listOf("DiskPressure")) })
  }

  @Test
  fun aMachineUnderPressureOpensOnWhatItIsShortOf() {
    assertEquals(PodSort.STATE, PodSort.first(emptyList()))
    assertEquals(PodSort.STATE, PodSort.first(listOf("PIDPressure")))
    assertEquals(PodSort.MEMORY, PodSort.first(listOf("DiskPressure", "MemoryPressure")))
    assertEquals(PodSort.DISK, PodSort.first(listOf("DiskPressure")))
  }

  private companion object {
    const val GI = 1024.0 * 1024 * 1024
  }
}
