package casa.nerds.lookout.ui.orbit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbitLayoutTest {

  private fun node(name: String, cp: Boolean, pods: Int) = OrbitNode(name, cp, ready = true, zone = null, pods = List(pods) { DotState.OK })

  @Test
  fun singleControlPlaneSitsAtTheCenter() {
    val l = OrbitLayout.layout(listOf(node("polaris", true, 10), node("jupiter", false, 40)), 0, 400f, 400f, 4f)
    val cp = l.nodes.first { it.node.name == "polaris" }
    assertEquals(200f, cp.x, 0.01f)
    assertEquals(200f, cp.y, 0.01f)
  }

  @Test
  fun everyPodGetsADot() {
    val l = OrbitLayout.layout(listOf(node("a", false, 91), node("b", false, 3)), 0, 600f, 600f, 3f)
    assertEquals(91, l.nodes.first { it.node.name == "a" }.dots.size)
    assertEquals(3, l.nodes.first { it.node.name == "b" }.dots.size)
  }

  @Test
  fun busierMachinesGrowWider() {
    val l = OrbitLayout.layout(listOf(node("a", false, 91), node("b", false, 3)), 0, 600f, 600f, 3f)
    assertTrue(l.nodes.first { it.node.name == "a" }.radius > l.nodes.first { it.node.name == "b" }.radius)
  }

  @Test
  fun busyMachinesDoNotOverlapTheirNeighbours() {
    val nodes = listOf(node("cp", true, 53)) + listOf(91, 70, 14, 11, 2).mapIndexed { i, p -> node("w$i", false, p) }
    val l = OrbitLayout.layout(nodes, 0, 1000f, 1000f, 20f)
    val workers = l.nodes.filterNot { it.node.controlPlane }
    for (a in workers) for (b in workers) if (a !== b) {
      val d = Math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
      assertTrue("${a.node.name} overlaps ${b.node.name}", d >= a.radius + b.radius - 1)
    }
  }

  @Test
  fun hitFindsTheTappedMachineOnly() {
    val l = OrbitLayout.layout(listOf(node("cp", true, 5), node("w", false, 5)), 2, 400f, 400f, 4f)
    val w = l.nodes.first { it.node.name == "w" }
    assertEquals("w", OrbitLayout.hit(l, w.x + 2, w.y - 2)?.node?.name)
    assertNull(OrbitLayout.hit(l, 2f, 398f))
    assertEquals(2, l.drifting.size)
  }
}
