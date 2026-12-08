package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.Series
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeUsageTest {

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
}
