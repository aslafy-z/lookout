package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeResourcesTest {

  private fun json(s: String) = KubeClient.json.parseToJsonElement(s).jsonObject

  private val room =
    NodeResources.room(
      json(
        """{"status":{"capacity":{"cpu":"16","memory":"64Gi","pods":"110","ephemeral-storage":"500Gi","hugepages-2Mi":"0","gpu.example.com/x100":"4","example.com/none":"0"},
        "allocatable":{"cpu":"15900m","memory":"62Gi","pods":"110","gpu.example.com/x100":"4"}}}"""
      )
    )

  private fun pod(name: String, resources: String, phase: String = "Running") = json("""{"metadata":{"name":"$name"},"spec":{"containers":[{"name":"app","resources":$resources}]},"status":{"phase":"$phase"}}""")

  private val asks =
    NodeResources.asks(
      listOf(
        pod("whisper", """{"requests":{"cpu":"2","memory":"8Gi"},"limits":{"gpu.example.com/x100":"2"}}"""),
        pod("trainer", """{"requests":{"cpu":"1500m"},"limits":{"gpu.example.com/x100":"1"}}"""),
        pod("quiet", "{}"),
        pod("done", """{"requests":{"cpu":"8"}}""", phase = "Succeeded"),
      )
    )

  @Test
  fun aMachineAgainstWhatItHasAndWhatItsPodsAskFor() {
    val lines = NodeResources.lines(room, NodeUsage(2.9, 41.0 * GI), pods = 28, asks)
    assertEquals(listOf("cpu", "memory", "pods", "gpu.example.com/x100"), lines.map { it.resource })
    assertEquals(listOf("2.9 / 16", "41Gi / 64Gi", "28 / 110", "3 / 4"), lines.map { it.short.en() })
    val (cpu, memory, pods, gpu) = lines
    assertEquals("a pod that ended asks for nothing", 3.5f / 16, cpu.mark!!, 0.001f)
    assertEquals("18 % of 16 \u00b7 pods ask for 3.5 of the 15.9 they may have", NodeResources.words(cpu, room, asks)!!.en())
    assertEquals("64 % of 64Gi \u00b7 pods ask for 8Gi of the 62Gi they may have", NodeResources.words(memory, room, asks)!!.en())
    assertEquals("25 % of 110", NodeResources.words(pods, room, asks)!!.en())
    assertEquals("asked for by whisper, trainer", NodeResources.words(gpu, room, asks)!!.en())
    assertTrue(cpu.runsOut)
    assertFalse("a device is there to be held", gpu.runsOut)
  }

  @Test
  fun whatIsNotReadIsLeftOut() {
    val lines = NodeResources.lines(room, use = null, pods = null, asks = null)
    assertEquals(listOf("16", "64Gi", "110", "4"), lines.map { it.short.en() })
    assertTrue(lines.all { it.fill == null && NodeResources.words(it, room, null) == null })
    assertEquals("0 / 4", NodeResources.lines(room, null, null, NodeAsks(emptyMap(), emptyMap())).last().short.en())
  }

  @Test
  fun aMachineWithoutANodeTellsItsOwnSize() {
    val own = NodeRoom(mapOf("cpu" to 4.0, "memory" to 8.0 * GI))
    val lines = NodeResources.lines(own, NodeUsage(1.0, 2.0 * GI), null, null)
    assertEquals(listOf("1 / 4", "2Gi / 8Gi"), lines.map { it.short.en() })
    assertEquals("25 % of 4", NodeResources.words(lines.first(), own, null)!!.en())
  }

  @Test
  fun manyHoldersAreCounted() {
    val many = NodeResources.asks((1..5).map { pod("p$it", """{"limits":{"gpu.example.com/x100":"1"}}""") })
    val gpu = NodeResources.lines(room, null, null, many).last()
    assertEquals("asked for by p1, p2, p3 and 2 more", NodeResources.words(gpu, room, many)!!.en())
    assertNull(many.holders["cpu"])
  }

  private companion object {
    const val GI = 1024.0 * 1024 * 1024
  }


  @Test
  fun devicesThatCannotBeGivenAreNotFree() {
    fun room(given: Int) = NodeResources.room(json("""{"status":{"capacity":{"nvidia.com/gpu":"8"},"allocatable":{"nvidia.com/gpu":"$given"}}}"""))
    val asks = NodeResources.asks(listOf(pod("trainer", """{"limits":{"nvidia.com/gpu":"7"}}""")))
    val one = NodeResources.lines(room(7), null, null, asks).single()
    assertEquals("7 / 7" to true, one.short.en() to one.look)
    assertEquals("1 of 8 cannot be given \u00b7 asked for by trainer", NodeResources.words(one, room(7), asks)!!.en())
    val gone = NodeResources.lines(room(0), null, null, NodeAsks(emptyMap(), emptyMap())).single()
    assertEquals("0 / 0", gone.short.en())
    assertEquals("8 of 8 cannot be given", NodeResources.words(gone, room(0), null)!!.en())
    assertFalse(NodeResources.lines(room(8), null, null, asks).single().look)
  }
}
