package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which machines are the closest to take a pod that finds no room. */
class PodRoomsTest {
  private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

  private fun pod(cpu: String, memory: String, spec: String = "") =
    json("""{"metadata":{"name":"web","namespace":"shop"},"spec":{"containers":[{"name":"app","resources":{"requests":{"cpu":"$cpu","memory":"$memory"}}}]$spec}}""")

  private fun node(name: String, cpu: String = "4", memory: String = "16Gi", spec: String = "{}") =
    json("""{"metadata":{"name":"$name","labels":{"kubernetes.io/hostname":"$name"}},"spec":$spec,"status":{"allocatable":{"cpu":"$cpu","memory":"$memory","pods":"110"},"conditions":[{"type":"Ready","status":"True"}]}}""")

  private fun asked(cpu: Double, memoryGi: Double, pods: Int = 1) =
    NodeAsks(mapOf("cpu" to cpu, "memory" to memoryGi * GI), emptyMap(), (1..pods).associate { "ns/p$it" to PodRequests(emptyMap()) })

  private fun rows(pod: JsonObject, nodes: List<JsonObject>, asked: Map<String, NodeAsks>) = PodRooms.of(pod, PodRooms.open(pod, nodes, emptyList()), asked)?.rows?.map { "${it.title}: ${it.detail?.en()}" }

  @Test
  fun theMachineThatLacksTheLeastComesFirst() {
    val nodes = listOf(node("n1"), node("n2"), node("n3"))
    val asked = mapOf("n1" to asked(3.5, 15.0), "n2" to asked(2.5, 4.0), "n3" to asked(4.0, 4.0))
    val rows = listOf("n2: cpu: asks 2, 1.5 left", "n1: cpu: asks 2, 500m left \u00b7 memory: asks 4Gi, 1Gi left", "n3: cpu: asks 2, 0 left")
    assertEquals(rows, rows(pod("2", "4Gi"), nodes, asked))
    assertEquals(Ref("Node", null, "n2"), PodRooms.of(pod("2", "4Gi"), PodRooms.open(pod("2", "4Gi"), nodes, emptyList()), asked)?.rows?.first()?.target)
  }

  /** Its volume may hold it to a machine Lookout does not know of. */
  @Test
  fun nothingIsToldWhileTheVolumesOfThePodAreNotRead() {
    assertEquals(emptyMap<String, Any>(), PodRooms.open(pod("2", "4Gi"), listOf(node("n1")), null))
    assertNull(PodRooms.of(pod("2", "4Gi"), emptyMap(), emptyMap()))
  }

  @Test
  fun aPodTooLargeForAnyMachineIsToldSo() {
    val nodes = listOf(node("n1"), node("n2", cpu = "8"))
    val big = pod("16", "1Gi")
    assertEquals(emptySet<String>(), PodRooms.toRead(big, PodRooms.open(big, nodes, emptyList())))
    assertEquals(true, PodRooms.of(big, PodRooms.open(big, nodes, emptyList()), emptyMap())?.tooSmall)
    assertEquals(listOf("n2: cpu: asks 16, 8 in all", "n1: cpu: asks 16, 4 in all"), rows(big, nodes, emptyMap()))
    assertEquals("not rounded to what it asks", listOf("n1: cpu: asks 4.5, 4460m in all"), rows(pod("4500m", "1Gi"), listOf(node("n1", cpu = "4460m")), emptyMap()))
    // One that is too small is left out while another is large enough.
    assertEquals(listOf("n2: cpu: asks 6, 1 left"), rows(pod("6", "1Gi"), nodes, mapOf("n2" to asked(7.0, 1.0))))
  }

  @Test
  fun machinesShortOfTheSameShareARow() {
    val big = pod("16", "1Gi")
    fun all(count: Int) = (1..count).map { node("n$it") }
    assertEquals(listOf("n1, n2, n3: cpu: asks 16, 4 in all"), rows(big, all(3), emptyMap()))
    assertEquals(listOf("n9: cpu: asks 16, 8 in all", "n1, n2, n3 +2: cpu: asks 16, 4 in all"), rows(big, all(5) + node("n9", cpu = "8"), emptyMap()))
    val row = PodRooms.of(big, PodRooms.open(big, all(3), emptyList()), emptyMap())?.rows?.single()
    assertEquals("it names no one machine to open", null, row?.target)
  }

  private fun gpuPod(cpu: String, message: String) =
    json(
      """{"metadata":{"name":"web","namespace":"shop"},"spec":{"containers":[{"name":"app","resources":{"requests":{"cpu":"$cpu","$GPU":"1"}}}]},"status":{"conditions":[{"type":"PodScheduled","status":"False","message":"$message"}]}}"""
    )

  private fun gpuNode(name: String, gpus: String?) =
    json("""{"metadata":{"name":"$name"},"status":{"allocatable":{"cpu":"4","pods":"110"${gpus?.let { ",\"$GPU\":\"$it\"" }.orEmpty()}},"conditions":[{"type":"Ready","status":"True"}]}}""")

  private fun room(pod: JsonObject, nodes: List<JsonObject>, asked: Map<String, NodeAsks> = emptyMap()) =
    PodRooms.of(pod, PodRooms.open(pod, nodes, emptyList()), asked)?.let { r -> listOf(r.title.en()) + r.rows.map { "${it.title}: ${it.detail?.en()}" } }

  @Test
  fun aDeviceNoMachineHasIsNamed() {
    val pod = gpuPod("1", "0/3 nodes are available: 3 Insufficient $GPU. preemption: 0/3 nodes are available.")
    assertEquals(listOf("No machine it may run on has $GPU", "n1, n2: no device plugin offers it"), room(pod, listOf(gpuNode("n1", null), gpuNode("n2", null))))
    assertEquals(
      "the kubelet says 0 once the plugin is gone, or all it has is broken",
      listOf("No machine it may run on has $GPU", "n1: no device plugin offers it", "n2: its device plugin offers none now"),
      room(pod, listOf(gpuNode("n1", null), gpuNode("n2", "0"))),
    )
    assertEquals("one has it", listOf("Closest to have room", "n2: $GPU: asks 1, 0 left"), room(pod, listOf(gpuNode("n1", null), gpuNode("n2", "1")), mapOf("n2" to NodeAsks(mapOf(GPU to 1.0), emptyMap(), emptyMap()))))
    val large = gpuPod("16", "0/1 nodes are available: 1 Insufficient $GPU, 1 Insufficient cpu.")
    assertEquals(listOf("No machine it may run on has $GPU", "n1: cpu: asks 16, 4 in all \u00b7 no device plugin offers it"), room(large, listOf(gpuNode("n1", null))))
    assertEquals(listOf("No machine it may run on is large enough", "n1: cpu: asks 16, 4 in all"), room(pod("16", "0"), listOf(gpuNode("n1", null))))
  }

  /** A DeviceClass gives it (`extendedResourceName`): the machines have none of it, and the scheduler does not count it as short. */
  @Test
  fun aDeviceTheSchedulerDoesNotMissIsNotToldToBe() {
    val pod = gpuPod("1", "0/1 nodes are available: 1 Insufficient cpu.")
    assertEquals(listOf("Closest to have room", "n1: cpu: asks 1, 500m left"), room(pod, listOf(gpuNode("n1", null)), mapOf("n1" to asked(3.5, 0.0))))
    val shared = gpuPod("1", "0/1 nodes are available: 1 Insufficient $GPU.shared.")
    assertNull("another device of a longer name is", room(shared, listOf(gpuNode("n1", null)), mapOf("n1" to asked(1.0, 0.0))))
  }

  @Test
  fun aMachineClosedToThePodIsLeftOut() {
    val tainted = node("n2", spec = """{"taints":[{"key":"dedicated","value":"db","effect":"NoSchedule"}]}""")
    val cordoned = node("n3", spec = """{"unschedulable":true}""")
    val full = asked(3.5, 1.0)
    val asked = mapOf("n1" to full, "n2" to full, "n3" to full)
    assertEquals(listOf("n1: cpu: asks 1, 500m left"), rows(pod("1", "1Gi"), listOf(node("n1"), tainted, cordoned), asked))
    val pinned = pod("1", "1Gi", ""","nodeSelector":{"kubernetes.io/hostname":"n9"}""")
    assertEquals("no machine is open to it: room is not what it waits for", null, rows(pinned, listOf(node("n1")), asked))
  }

  @Test
  fun aMachineWithRoomIsNotToldToLackIt() {
    val nodes = listOf(node("n1"), node("n2"))
    assertEquals("both have room", null, rows(pod("1", "1Gi"), nodes, mapOf("n1" to asked(1.0, 1.0), "n2" to asked(1.0, 1.0))))
    assertEquals("not read", null, rows(pod("1", "1Gi"), nodes, emptyMap()))
    assertEquals(listOf("n2: no pod slot left"), rows(pod("1", "1Gi"), nodes, mapOf("n1" to asked(1.0, 1.0), "n2" to asked(1.0, 1.0, pods = 110))))
  }

  @Test
  fun pastTenMachinesNoneIsRead() {
    val pod = pod("1", "1Gi")
    fun read(count: Int) = PodRooms.toRead(pod, PodRooms.open(pod, (1..count).map { node("n$it") }, emptyList())).size
    assertEquals(10, read(10))
    assertEquals(0, read(11))
  }

  @Test
  fun onlyAPodThatWaitsForRoomIsLookedAt() {
    fun waits(message: String, nominated: String? = null) =
      PodRooms.lacksRoom(KubePod(status = PodStatus(phase = "Pending", conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", message)), nominatedNodeName = nominated)))
    assertTrue(waits("0/3 nodes are available: 3 Insufficient cpu."))
    assertTrue(waits("0/3 nodes are available: 1 Too many pods, 2 node(s) were unschedulable."))
    assertFalse(waits("0/3 nodes are available: 3 node(s) didn't match Pod's node affinity/selector."))
    assertFalse("pods leave a machine for it", waits("0/3 nodes are available: 3 Insufficient cpu.", nominated = "n1"))
  }

  private companion object {
    const val GI = 1024.0 * 1024 * 1024
    const val GPU = "example.com/gpu"
  }
}
