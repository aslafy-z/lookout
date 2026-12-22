package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeUsageTest {

  @Test
  fun theStoreAddsPressureAndTheFullestFilesystemToTheMachinesItRead() {
    fun series(node: String, v: Double) = casa.nerds.lookout.integrations.Series(mapOf("node" to node), listOf(casa.nerds.lookout.integrations.Point(java.time.Instant.EPOCH, v)))
    val usage = NodeUsageParse.fromSeries(listOf(series("a", 1.0)), listOf(series("a", 2.0)), listOf(series("a", 12.0), series("b", 3.0)), listOf(series("a", 91.0)))
    assertEquals(NodeUsage(1.0, 2.0, 12.0, 91.0), usage["a"])
    // A machine the store has no CPU or memory of is not one of its machines.
    assertEquals(setOf("a"), usage.keys)
  }

  @Test
  fun aFilesystemWarnsWhereAUsageBarTurnsAmber() {
    assertEquals(casa.nerds.lookout.ui.components.USAGE_WARN * 100.0, NodeUsage.FULL_WARN, 1e-3)
  }

  @Test
  fun `cpu quantities in every suffix`() {
    assertEquals(2.0, NodeUsageParse.cores("2")!!, 1e-9)
    assertEquals(0.25, NodeUsageParse.cores("250m")!!, 1e-9)
    assertEquals(0.0015, NodeUsageParse.cores("1500u")!!, 1e-9)
    assertEquals(0.123456789, NodeUsageParse.cores("123456789n")!!, 1e-9)
    assertNull(NodeUsageParse.cores("lots"))
  }

  @Test
  fun `memory quantities binary and decimal`() {
    assertEquals(2048.0 * 1024, NodeUsageParse.bytes("2048Ki")!!, 0.1)
    assertEquals(1.5 * 1024 * 1024 * 1024, NodeUsageParse.bytes("1.5Gi")!!, 0.1)
    assertEquals(3e6, NodeUsageParse.bytes("3M")!!, 0.1)
    assertEquals(512.0, NodeUsageParse.bytes("512")!!, 0.1)
  }

  @Test
  fun `metrics-server list by node`() {
    val list = NodeMetricsList(listOf(NodeMetrics(ObjectMeta(name = "a"), mapOf("cpu" to "500000000n", "memory" to "1024Ki"))))
    val usage = NodeUsageParse.fromMetricsServer(list).getValue("a")
    assertEquals(0.5, usage.cpuCores!!, 1e-9)
    assertEquals(1024.0 * 1024, usage.memoryBytes!!, 0.1)
  }

  @Test
  fun `series take the last point per node, a node missing from one query keeps the other`() {
    val t0 = Instant.parse("2026-12-05T12:00:00Z")
    val cpu = listOf(Series(mapOf("node" to "a"), listOf(Point(t0, 1.0), Point(t0.plusSeconds(15), 2.0))), Series(mapOf("node" to "b"), listOf(Point(t0, 0.5))))
    val memory = listOf(Series(mapOf("node" to "a"), listOf(Point(t0, 100.0))))
    val usage = NodeUsageParse.fromSeries(cpu, memory)
    assertEquals(NodeUsage(2.0, 100.0), usage["a"])
    assertEquals(NodeUsage(0.5, null), usage["b"])
  }

  @Test
  fun `percent needs both numbers`() {
    assertEquals(25, NodeUsageParse.percent(4.0, 16.0))
    assertNull(NodeUsageParse.percent(null, 16.0))
    assertNull(NodeUsageParse.percent(1.0, 0.0))
  }

  @Test
  fun `machines without a root cgroup are read from node-exporter, by node`() {
    assertEquals(
      "sum by (node) (container_memory_working_set_bytes{id=\"/\"}) or " +
        "sum by (node) (label_replace((node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes) * on(instance) group_left(nodename) node_uname_info, \"node\", \"\$1\", \"nodename\", \"(.*)\"))",
      NodeUsageParse.Queries.MEMORY,
    )
    assertEquals(true, NodeUsageParse.Queries.CPU.startsWith("sum by (node) (rate(container_cpu_usage_seconds_total{id=\"/\"}[5m])) or sum by (node) (label_replace(rate(node_cpu_seconds_total"))
  }

  private val full = NodeUsage(1.0, 100.0)
  private val server = NodeUsage(0.9, 90.0)

  @Test
  fun `the store answers for every node, metrics-server is not asked`() {
    assertEquals(false, NodeUsageParse.needsServer(mapOf("a" to full, "b" to full), listOf("a", "b")))
    // Before the node list was read, a whole answer stands.
    assertEquals(false, NodeUsageParse.needsServer(mapOf("a" to full), null))
  }

  @Test
  fun `metrics-server is asked without a store answer, for a node left out, or a number left out`() {
    assertEquals(true, NodeUsageParse.needsServer(null, listOf("a")))
    assertEquals(true, NodeUsageParse.needsServer(emptyMap(), null))
    assertEquals(true, NodeUsageParse.needsServer(mapOf("a" to full), listOf("a", "b")))
    assertEquals(true, NodeUsageParse.needsServer(mapOf("a" to NodeUsage(1.0, null)), listOf("a")))
  }

  @Test
  fun `the store comes first, metrics-server fills each node it left out`() {
    val usage = NodeUsageParse.choose("VictoriaMetrics", mapOf("a" to full), mapOf("a" to server, "b" to server))
    assertEquals(mapOf("a" to full, "b" to server), usage.byNode)
    assertEquals(mapOf("a" to "VictoriaMetrics", "b" to NodeUsageParse.METRICS_SERVER), usage.sourceOf)
  }

  @Test
  fun `a node the store read in part takes metrics-server, else keeps the part`() {
    val part = NodeUsage(1.0, null)
    assertEquals(NodeUsageParse.METRICS_SERVER, NodeUsageParse.choose("Prometheus", mapOf("a" to part), mapOf("a" to server)).sourceOf["a"])
    val alone = NodeUsageParse.choose("Prometheus", mapOf("a" to part), null)
    assertEquals(part, alone.byNode["a"])
    assertEquals("Prometheus", alone.sourceOf["a"])
  }

  @Test
  fun `without a store, metrics-server alone`() {
    val usage = NodeUsageParse.choose(null, null, mapOf("a" to server))
    assertEquals(listOf(NodeUsageParse.METRICS_SERVER), usage.sources)
    assertEquals(server, usage.byNode["a"])
  }

  @Test
  fun `sources list the one of most nodes first`() {
    val usage = NodeUsageParse.choose("Mimir", mapOf("a" to full, "b" to full), mapOf("c" to server))
    assertEquals(listOf("Mimir", NodeUsageParse.METRICS_SERVER), usage.sources)
  }

  private val vm = "VictoriaMetrics"
  private val ms = NodeUsageParse.METRICS_SERVER

  /** Runs [NodeUsageParse.progressive] with the store answering after [storeAfter] ms and metrics-server after [serverAfter]; what it showed on the way, then what it ended on. */
  private fun progress(
    storeAfter: Long,
    store: () -> StoredUsage?,
    serverAfter: Long,
    server: () -> Map<String, NodeUsage>?,
    shown: NodeUsages? = null,
    nodes: List<String>? = listOf("a", "b"),
  ): Pair<List<NodeUsages>, Result<NodeUsages>> {
    val shows = mutableListOf<NodeUsages>()
    val results = mutableListOf<Result<NodeUsages>>()
    runTest {
      results +=
        runCatching {
          NodeUsageParse.progressive(
            shown,
            { nodes },
            { shows += it },
            {
              delay(storeAfter)
              store()
            },
            {
              delay(serverAfter)
              server()
            },
          )
        }
    }
    return shows to results.single()
  }

  @Test
  fun `metrics-server first shows at once, then the store replaces it`() {
    val (shows, result) = progress(500, { StoredUsage(vm, mapOf("a" to full, "b" to full)) }, 20, { mapOf("a" to server, "b" to server) })
    assertEquals(listOf(mapOf("a" to server, "b" to server)), shows.map { it.byNode })
    assertEquals(listOf(ms), shows.single().sources)
    assertEquals(mapOf("a" to full, "b" to full), result.getOrThrow().byNode)
    assertEquals(listOf(vm), result.getOrThrow().sources)
  }

  @Test
  fun `the store first ends the read, metrics-server is not waited for`() {
    var cancelled = false
    val shows = mutableListOf<NodeUsages>()
    val usages = mutableListOf<NodeUsages>()
    runTest {
      usages +=
        NodeUsageParse.progressive(
          null,
          { listOf("a", "b") },
          { shows += it },
          {
            delay(20)
            StoredUsage(vm, mapOf("a" to full, "b" to full))
          },
          {
            try {
              delay(500)
              mapOf("a" to server, "b" to server)
            } catch (e: CancellationException) {
              cancelled = true
              throw e
            }
          },
        )
    }
    assertEquals(emptyList<NodeUsages>(), shows)
    assertTrue(cancelled)
    assertEquals(mapOf("a" to vm, "b" to vm), usages.single().sourceOf)
  }

  @Test
  fun `the store first without a node shows its part, then metrics-server fills the node`() {
    val (shows, result) = progress(20, { StoredUsage(vm, mapOf("a" to full)) }, 500, { mapOf("a" to server, "b" to server) })
    assertEquals(listOf(mapOf("a" to vm)), shows.map { it.sourceOf })
    assertEquals(mapOf("a" to full, "b" to server), result.getOrThrow().byNode)
    assertEquals(mapOf("a" to vm, "b" to ms), result.getOrThrow().sourceOf)
  }

  @Test
  fun `metrics-server first, then a store without a node keeps metrics-server for it`() {
    val (shows, result) = progress(500, { StoredUsage(vm, mapOf("a" to full)) }, 20, { mapOf("a" to server, "b" to server) })
    assertEquals(listOf(mapOf("a" to ms, "b" to ms)), shows.map { it.sourceOf })
    assertEquals(mapOf("a" to vm, "b" to ms), result.getOrThrow().sourceOf)
  }

  @Test
  fun `a failing store leaves metrics-server's numbers`() {
    val (shows, result) = progress(500, { throw IOException("store down") }, 20, { mapOf("a" to server, "b" to server) })
    assertEquals(1, shows.size)
    assertEquals(mapOf("a" to ms, "b" to ms), result.getOrThrow().sourceOf)
    assertEquals(mapOf("a" to server, "b" to server), result.getOrThrow().byNode)
  }

  @Test
  fun `a failing store without metrics-server tells the store's failure`() {
    val (shows, result) = progress(20, { throw IOException("store down") }, 10, { null })
    assertEquals(emptyList<NodeUsages>(), shows)
    // Coroutines may copy an exception on its way out (stack trace recovery): its message tells it.
    assertEquals("store down", result.exceptionOrNull()?.message)
  }

  @Test
  fun `without metrics-server the store alone, nothing shown on the way`() {
    val (shows, result) = progress(500, { StoredUsage(vm, mapOf("a" to full, "b" to full)) }, 20, { null })
    assertEquals(emptyList<NodeUsages>(), shows)
    assertEquals(listOf(vm), result.getOrThrow().sources)
  }

  @Test
  fun `with neither, metrics-server's failure, else that none is there`() {
    val refused = progress(20, { null }, 10, { throw KubeApiException(500, "boom") }).second.exceptionOrNull()
    assertEquals(500, (refused as KubeApiException).code)
    val none = progress(20, { null }, 10, { null }).second.exceptionOrNull()
    assertEquals(txt(R.string.metrics_no_source), (none as TxtException).txt)
  }

  @Test
  fun `a refresh keeps the store's last numbers while metrics-server answers first`() {
    val before = NodeUsages(mapOf("a" to full, "b" to server), mapOf("a" to vm, "b" to ms))
    val newer = NodeUsage(0.8, 80.0)
    val (shows, result) = progress(500, { StoredUsage(vm, mapOf("a" to newer)) }, 20, { mapOf("a" to server, "b" to newer, "c" to server) }, shown = before)
    // a stays the store's until it answers; b and c take metrics-server's new numbers.
    assertEquals(mapOf("a" to full, "b" to newer, "c" to server), shows.single().byNode)
    assertEquals(mapOf("a" to vm, "b" to ms, "c" to ms), shows.single().sourceOf)
    assertEquals(mapOf("a" to newer, "b" to newer, "c" to server), result.getOrThrow().byNode)
  }

  @Test
  fun `interim takes a new store answer over everything shown`() {
    val before = NodeUsages(mapOf("a" to server), mapOf("a" to ms))
    val usage = NodeUsageParse.interim(before, vm, mapOf("a" to full), null)
    assertEquals(mapOf("a" to full), usage.byNode)
    assertEquals(mapOf("a" to vm), usage.sourceOf)
  }

  @Test
  fun aFractionOfABinaryUnitComesBackInMilliUnits() {
    // What the API server makes of a limit of 1.6Gi, which is no whole number of bytes.
    assertEquals(1.6 * 1024 * 1024 * 1024, NodeUsageParse.bytes("1717986918400m")!!, 1.0)
    assertNull(NodeUsageParse.bytes("much"))
  }
}
