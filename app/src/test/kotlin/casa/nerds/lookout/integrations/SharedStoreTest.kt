package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.text.raw
import java.time.Duration
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedStoreTest {

  private val prod = StoreCluster("cluster", "prod")
  private fun asked(query: String) = SharedStore.within(query, prod.matcher)

  @Test
  fun everySeriesOfAQueryIsOfOneCluster() {
    assertEquals("""sum(a_b{cluster="prod",pod=~"x{1}|y"})""", asked("""sum(a_b{pod=~"x{1}|y"})"""))
    assertEquals("""count(up{cluster="prod"})""", asked("count(up)"))
    assertEquals("""count(up{cluster="prod"})""", asked("count(up{})"))
    assertEquals(Prom.VOLUMES.replace("({", """({cluster="prod","""), asked(Prom.VOLUMES))
    assertEquals("""{cluster="prod",__name__=~"ceph_osd_up|ceph_osd_in"}""", asked("""{__name__=~"ceph_osd_up|ceph_osd_in"}"""))
    assertEquals(
      """100 * sum by (node) (rate(a:b{cluster="prod"}[5m]) * on(instance) group_left(nodename) node_uname_info{cluster="prod"}) == 1""",
      asked("100 * sum by (node) (rate(a:b[5m]) * on(instance) group_left(nodename) node_uname_info) == 1"),
    )
    assertEquals("""label_replace(x{cluster="prod"}, "node", "${'$'}1", "nodename", "(.*)") or y{cluster="prod"} offset 5m""", asked("""label_replace(x, "node", "${'$'}1", "nodename", "(.*)") or y offset 5m"""))
  }

  /** Each query Lookout sends names its series by these prefixes: each one must come out with the matcher. */
  @Test
  fun noQueryOfLookoutIsLeftOut() {
    val pods = Prom.podMatcher(listOf("a", "b.c"))
    val claims = Prom.claimMatcher(listOf("data"))
    val exporter = Prom.NodeExporter
    val queries =
      listOf(
        Prom.cpu("ns", pods), Prom.cpuHeld("ns", pods), Prom.memory("ns", pods), Prom.networkReceive("ns", pods), Prom.networkTransmit("ns", pods), Prom.restarts("ns", pods), Prom.RESTARTS_KNOWN,
        Prom.diskWaits("ns", pods), Prom.memoryWaits("ns", pods),
        Prom.volumeUsed("ns", claims), Prom.volumeCapacity("ns", claims), Prom.nodeCpu("n"), Prom.nodeMemory("n"), NodeUsageParse.Queries.CPU, NodeUsageParse.Queries.MEMORY,
        exporter.iowait("n"), exporter.load("n"), exporter.cache("n"), exporter.memoryPressure("n"), exporter.ioPressure("n"), exporter.diskRead("n"), exporter.diskWritten("n"),
        exporter.networkReceive("n"), exporter.networkTransmit("n"), exporter.filesystems("n"), exporter.temperature("n"), exporter.pods("n"), exporter.MEMORY_PRESSURE_BY_NODE, exporter.FULLEST_BY_NODE,
      )
    val week = listOf("cpu", "memory").mapNotNull { WeekUse.queries(it, "ns", WeekUse.podsOf("Deployment", "web")!!, "app") }.flatMap { listOf(it.average, it.most) }
    val series = Regex("""\b(container|kube|kubelet|node)_[a-z0-9_A-Z]+""")
    for (q in queries + week) {
      val named = series.findAll(q.replace(Regex(""""[^"]*""""), "")).count()
      assertTrue(q, named > 0)
      val out = asked(q)
      assertEquals(out, named, Regex("""\w\{cluster="prod"[,}]""").findAll(out).count())
      // Nothing else of it changed.
      assertEquals(q, out.replace("""{cluster="prod"}""", "").replace("""cluster="prod",""", ""))
    }
  }

  private fun series(vararg labels: Pair<String, String>) = Series(mapOf(*labels), emptyList())

  @Test
  fun theClustersOfAStoreAreToldByTheLabelThatTellsThemApart() {
    val all = listOf(series("cluster" to "prod"), series("cluster" to "lab"), series())
    assertEquals(listOf(StoreCluster("cluster", ""), StoreCluster("cluster", "lab", own = true), StoreCluster("cluster", "prod")), SharedStore.of(all, listOf(series("cluster" to "lab"))))
    val other = listOf(series("cluster" to "x", "k8s_cluster" to "a"), series("cluster" to "x", "k8s_cluster" to "b"))
    assertEquals(listOf("a", "b"), SharedStore.of(other, emptyList()).map { it.value })
    assertEquals("one cluster, labelled or not", emptyList<StoreCluster>(), SharedStore.of(listOf(series("cluster" to "prod")), emptyList()))
    assertEquals(emptyList<StoreCluster>(), SharedStore.of(emptyList(), emptyList()))
    assertEquals("""cluster="a\"b"""", StoreCluster("cluster", "a\"b").matcher)
  }

  @Test
  fun aClusterIsPickedByItsNodesOnlyWhenTheyAreItsAlone() {
    val lab = StoreCluster("cluster", "lab", own = true)
    val twin = StoreCluster("cluster", "twin", own = true)
    assertEquals(lab, SharedStore.pick(listOf(lab, prod), null))
    assertNull("two clusters have a node of that name", SharedStore.pick(listOf(lab, twin, prod), null))
    assertNull(SharedStore.pick(listOf(prod), null))
    // What a person chose wins, the whole store included; a choice the store no longer has does not.
    assertEquals(prod, SharedStore.pick(listOf(lab, prod), prod.matcher))
    assertNull(SharedStore.pick(listOf(lab, prod), SharedStore.EVERY))
    assertEquals(lab, SharedStore.pick(listOf(lab, prod), "cluster=\"gone\""))
  }

  @Test
  fun aStoreSeveralClustersWriteToIsNoneOfThemsUntilOneIsPicked() {
    val store = Integration(IntegrationKind.MIMIR, raw("found"), ServiceRef("metrics", "mimir", 80))
    val staging = StoreCluster("cluster", "staging")
    fun held(vararg clusters: StoreCluster) = StoreClusters(store.id, clusters.toList())
    assertEquals(store, SharedStore.own(store, held()))
    assertEquals(store, SharedStore.own(store, held(prod)))
    assertNull(SharedStore.own(store, held(prod, staging)))
    assertNull("not asked yet", SharedStore.own(store, null))
    assertNull("asked of another store", SharedStore.own(store, StoreClusters("OTHER", listOf(prod))))
    val picked = store.copy(within = prod)
    assertEquals(picked, SharedStore.own(picked, held(prod, staging)))
    assertNull(SharedStore.own(null, held(prod)))
  }

  @Test
  fun aStoreIsAskedForTheOneClusterItIsReadWithin() {
    val server = MockWebServer()
    server.start()
    try {
      repeat(2) { server.enqueue(MockResponse(body = """{"status":"success","data":{"result":[]}}""")) }
      val kube = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())
      val store = Integration(IntegrationKind.VICTORIA_METRICS, raw(""), ServiceRef("m", "vmsingle", 8428))
      runBlocking {
        Prom(kube, store.copy(within = prod)).range("count(up)", Duration.ofMinutes(5))
        Prom(kube, store).range("count(up)", Duration.ofMinutes(5))
      }
      assertEquals("""count(up{cluster="prod"})""", server.takeRequest().url.queryParameter("query"))
      assertEquals("count(up)", server.takeRequest().url.queryParameter("query"))
      assertEquals(false, StoreCircuit.key(store) == StoreCircuit.key(store.copy(within = prod)))
    } finally {
      server.close()
    }
  }
}
