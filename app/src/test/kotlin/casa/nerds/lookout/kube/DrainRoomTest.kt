package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class DrainRoomTest {
  private val room = mapOf("cpu" to 4.0, "memory" to 100.0, "pods" to 10.0)

  private fun pod(cpu: Double = 0.1, memory: Double = 0.0, nodes: List<String> = listOf("n2", "n3")) = ToPlace(mapOf("cpu" to cpu, "memory" to memory, "pods" to 1.0), nodes)

  private fun plan(vararg toPlace: ToPlace, rooms: Map<String, Map<String, Double>> = mapOf("n2" to room, "n3" to room)) =
    DrainPlan("n1", cordoned = false, emptyList(), toPlace = toPlace.toList(), rooms = rooms)

  private fun asked(cpu: Double = 0.0, memory: Double = 0.0, pods: Int = 0) =
    NodeAsks(mapOf("cpu" to cpu, "memory" to memory), emptyMap(), (1..pods).associate { "ns/p$it" to PodRequests(emptyMap()) })

  @Test
  fun podsThatFitSayNothing() {
    val half = asked(memory = 50.0)
    assertEquals(null, DrainRoom.short(plan(pod(memory = 50.0), pod(memory = 50.0)), mapOf("n2" to half, "n3" to half)))
    assertEquals("the large one takes the only node with room for it", null, DrainRoom.short(plan(pod(memory = 20.0), pod(memory = 60.0)), mapOf("n2" to asked(memory = 40.0), "n3" to asked(memory = 80.0))))
    assertEquals("the one with a single node goes first", null, DrainRoom.short(plan(pod(memory = 60.0), pod(memory = 50.0, nodes = listOf("n2"))), mapOf("n2" to half, "n3" to asked(memory = 40.0))))
    assertEquals("0.1 added ten times is 1", null, DrainRoom.short(plan(*Array(10) { pod(cpu = 0.1, nodes = listOf("n2")) }), mapOf("n2" to asked(cpu = 3.0), "n3" to asked())))
  }

  @Test
  fun podsThatFindNoRoomAreCountedWithWhatTheyAreShortOf() {
    val full = asked(memory = 90.0)
    assertEquals(NoRoom(2, listOf("memory")), DrainRoom.short(plan(pod(memory = 20.0), pod(memory = 30.0), pod(memory = 5.0)), mapOf("n2" to full, "n3" to full)))
    assertEquals("each fits, not both", NoRoom(1, listOf("cpu")), DrainRoom.short(plan(pod(cpu = 3.0, nodes = listOf("n2")), pod(cpu = 3.0, nodes = listOf("n2"))), mapOf("n2" to asked(), "n3" to asked())))
    assertEquals("no slot left", NoRoom(1, listOf("pods")), DrainRoom.short(plan(pod(nodes = listOf("n2"))), mapOf("n2" to asked(pods = 10), "n3" to asked())))
    val gpu = ToPlace(mapOf("nvidia.com/gpu" to 1.0), listOf("n2", "n3"))
    assertEquals("none has it", NoRoom(1, listOf("nvidia.com/gpu")), DrainRoom.short(plan(gpu), mapOf("n2" to asked(), "n3" to asked())))
  }

  @Test
  fun aNodeThatWasNotReadLeavesItUnsaid() {
    assertEquals(null, DrainRoom.short(plan(pod(memory = 200.0)), mapOf("n2" to asked())))
    assertEquals(setOf("n2", "n3"), DrainRoom.toRead(plan(pod())))
    val many = (1..DrainRoom.NODES + 1).associate { "n$it" to room }
    assertEquals("too many nodes to read", emptySet<String>(), DrainRoom.toRead(plan(pod(nodes = many.keys.toList()), rooms = many)))
  }
}
