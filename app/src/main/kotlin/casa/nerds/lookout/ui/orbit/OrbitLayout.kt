package casa.nerds.lookout.ui.orbit

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class DotState {
  OK,
  WARN,
  FAIL,
  PENDING,
}

data class OrbitNode(val name: String, val controlPlane: Boolean, val ready: Boolean, val zone: String?, val pods: List<DotState>)

data class PlacedNode(val node: OrbitNode, val x: Float, val y: Float, val radius: Float, val dots: List<Pair<Float, Float>>)

data class OrbitLayoutResult(val nodes: List<PlacedNode>, val orbitRadius: Float, val drifting: List<Pair<Float, Float>>)

/**
 * Places control planes at the center and workers on one orbit, each machine with its pods
 * as dots in rings around it. Pods with no machine drift outside the orbit. Pure geometry so
 * it can be tested and hit-tested without drawing.
 */
object OrbitLayout {

  /**
   * [maxDot] is the largest pod dot to use; the layout shrinks it until the busiest machine
   * fits between its neighbours on the orbit (a machine's radius grows linearly with the dot).
   */
  fun layout(nodes: List<OrbitNode>, unscheduled: Int, width: Float, height: Float, maxDot: Float): OrbitLayoutResult {
    val cx = width / 2
    val cy = height / 2
    val size = min(width, height)
    val planes = nodes.filter { it.controlPlane }
    val workers = nodes.filterNot { it.controlPlane }
    val orbit = if (workers.isEmpty()) 0f else size * 0.34f
    val workerRoom = if (workers.size > 1) min(orbit * sin(PI / workers.size).toFloat() * 0.92f, orbit * 0.5f) else size * 0.14f
    val planeRoom = if (workers.isEmpty()) size * 0.38f else orbit * 0.42f
    val unitWorker = workers.maxOfOrNull { place(it, 0f, 0f, 1f, 2.8f).radius } ?: 0f
    val unitPlane = planes.maxOfOrNull { place(it, 0f, 0f, 1f, 2.8f).radius }?.let { if (planes.size > 1) it + size * 0.07f else it } ?: 0f
    val dot = listOfNotNull(maxDot, unitWorker.takeIf { it > 0 }?.let { workerRoom / it }, unitPlane.takeIf { it > 0 }?.let { planeRoom / it }).min()
    val ringGap = dot * 2.8f
    val placed = mutableListOf<PlacedNode>()

    planes.forEachIndexed { i, n ->
      val (x, y) =
        if (planes.size == 1) cx to cy
        else angle(i, planes.size, -PI / 2).let { a -> cx + size * 0.07f * cos(a).toFloat() to cy + size * 0.07f * sin(a).toFloat() }
      placed += place(n, x, y, dot, ringGap)
    }
    workers.forEachIndexed { i, n ->
      val a = angle(i, workers.size, -PI / 2)
      placed += place(n, cx + orbit * cos(a).toFloat(), cy + orbit * sin(a).toFloat(), dot, ringGap)
    }
    val outer = size * 0.48f
    val drifting = (0 until unscheduled).map { i ->
      val a = angle(i, unscheduled.coerceAtLeast(1), -PI / 4)
      cx + outer * cos(a).toFloat() to cy + outer * sin(a).toFloat()
    }
    return OrbitLayoutResult(placed, orbit, drifting)
  }

  /** The machine under a tap, within its pods' outer ring. */
  fun hit(layout: OrbitLayoutResult, x: Float, y: Float): PlacedNode? =
    layout.nodes.minByOrNull { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) }?.takeIf { n ->
      val dx = n.x - x
      val dy = n.y - y
      dx * dx + dy * dy <= (n.radius * 1.2f) * (n.radius * 1.2f)
    }

  private fun place(n: OrbitNode, x: Float, y: Float, dot: Float, ringGap: Float): PlacedNode {
    val core = dot * 4
    val dots = mutableListOf<Pair<Float, Float>>()
    var ring = 0
    var left = n.pods.size
    while (left > 0) {
      val r = core + ringGap * (ring + 1)
      val capacity = ((2 * PI * r) / (dot * 2.6f)).toInt().coerceAtLeast(6)
      val count = min(capacity, left)
      repeat(count) { i ->
        val a = angle(i, count, ring * 0.35)
        dots += (x + r * cos(a).toFloat()) to (y + r * sin(a).toFloat())
      }
      left -= count
      ring++
    }
    return PlacedNode(n, x, y, core + ringGap * (ring + 0.5f), dots)
  }

  private fun angle(i: Int, of: Int, offset: Double) = offset + 2 * PI * i / of
}
