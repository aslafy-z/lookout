package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.Series
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The fill of claims from the kubelets' `stats/summary`. `src/test/resources/volumes/` holds a
 * summary captured from the kind cluster of `dev/` (two local-path claims, a pod without one;
 * its sizes, which were the host's, are round fakes) and the API server's refusal of
 * `nodes/proxy` to a service account that may only list nodes, as kind answered it.
 */
class VolumeStatsTest {

  private fun fixture(name: String) = javaClass.getResource("/volumes/$name")!!.readText()

  private fun summary(json: String) = KubeClient.json.decodeFromString(StatsSummary.serializer(), json)

  private fun claim(namespace: String, name: String, size: String, phase: String = "Bound") = Claim(ClaimMeta(name, namespace), ClaimSpec("fast", "pvc-$name"), ClaimStatus(phase, mapOf("storage" to size)))

  /** A summary of [node] with one pod per entry of [volumes]: the pod, its claim and the used and capacity bytes of its volume. */
  private fun summaryOf(node: String, vararg volumes: Triple<String, String, Pair<Long, Long>>, inodes: Pair<Long, Long>? = null) =
    """{"node":{"nodeName":"$node"},"pods":[""" +
      volumes.joinToString(",") { (pod, claim, sizes) ->
        val inodeFields = inodes?.let { (used, all) -> ""","inodesUsed":$used,"inodes":$all""" }.orEmpty()
        """{"podRef":{"name":"$pod","namespace":"shop"},"volume":[
          {"name":"kube-api-access","usedBytes":12288,"capacityBytes":4000000000},
          {"name":"data","usedBytes":${sizes.first},"capacityBytes":${sizes.second},"availableBytes":${sizes.second - sizes.first}$inodeFields,"pvcRef":{"name":"$claim","namespace":"shop"}}]}"""
      } +
      "]}"

  @Test
  fun readsTheClaimsOfASummaryCapturedFromKind() {
    val claims = listOf(claim("monitoring", "vmsingle-data", "1Gi"), claim("logging", "vlsingle-data", "1Gi"))
    val fills = VolumeStats.fills(listOf(summary(fixture("summary-kind.json"))), claims)
    assertEquals(setOf("monitoring/vmsingle-data", "logging/vlsingle-data"), fills.keys)
    val vm = fills.getValue("monitoring/vmsingle-data")
    assertEquals("lookout-control-plane", vm.node)
    assertEquals("vmsingle-lookout-79bc5869d6-5v7wd", vm.pod)
    assertEquals(listOf("vmsingle-lookout-79bc5869d6-5v7wd"), vm.pods)
    assertEquals(85.0, vm.percent, 0.001)
    assertEquals(2_500_000L * 100.0 / 15_000_000, vm.inodePercent!!, 0.001)
    // local-path puts a 1Gi claim on the node's disk: what the kubelet measures is the disk.
    assertTrue(vm.shared)
  }

  @Test
  fun aVolumeOfItsOwnIsNotShared() {
    val fills = VolumeStats.fills(listOf(summary(summaryOf("n1", Triple("db-0", "data-db-0", 20_000_000_000L to 21_000_000_000L)))), listOf(claim("shop", "data-db-0", "20Gi")))
    val fill = fills.getValue("shop/data-db-0")
    assertFalse(fill.shared)
    assertEquals(95.238, fill.percent, 0.001)
    assertNull("no inode count, no inode share", fill.inodePercent)
  }

  @Test
  fun aClaimSeveralPodsMountIsOneFillNamingEveryPod() {
    val sizes = 5_000_000_000L to 10_000_000_000L
    val fills =
      VolumeStats.fills(
        listOf(summary(summaryOf("n2", Triple("web-b", "shared", sizes))), summary(summaryOf("n1", Triple("web-c", "shared", sizes), Triple("web-a", "shared", sizes)))),
        listOf(claim("shop", "shared", "10Gi")),
      )
    val fill = fills.values.single()
    assertEquals("n1", fill.node)
    assertEquals("web-a", fill.pod)
    assertEquals(listOf("web-a", "web-c", "web-b"), fill.pods)
  }

  /** The series of a claim of `shop` in a metrics store, each with an older point before its last. */
  private fun stored(claim: String, node: String?, vararg values: Pair<String, Long>) =
    values.map { (metric, value) ->
      val labels = mapOf("__name__" to "kubelet_volume_stats_$metric", "namespace" to "shop", "persistentvolumeclaim" to claim) + node?.let { mapOf("node" to it) }.orEmpty()
      Series(labels, listOf(Point(Instant.EPOCH, 1.0), Point(Instant.EPOCH.plusSeconds(60), value.toDouble())))
    }

  @Test
  fun aRefusedKubeletIsMadeUpForByTheMetricsStore() = runBlocking {
    val claims = listOf(claim("shop", "data-db-0", "20Gi"), claim("shop", "local", "1Gi"), claim("shop", "half", "1Gi"))
    val series =
      stored("data-db-0", "n1", "used_bytes" to 20_000_000_000, "capacity_bytes" to 21_000_000_000, "inodes_used" to 10, "inodes" to 1_000) +
        stored("local", null, "used_bytes" to 5_000_000_000, "capacity_bytes" to 100_000_000_000) +
        stored("half", null, "used_bytes" to 5) +
        stored("of-another-cluster", null, "used_bytes" to 9, "capacity_bytes" to 10)
    val use = VolumeStats.completed(VolumeUse(refused = true), claims) { StoredVolumes("Prometheus", series) }
    assertEquals(setOf("shop/data-db-0", "shop/local"), use.fills.keys)
    val fill = use.of("shop", "data-db-0")!!
    assertEquals(95.238, fill.percent, 0.001)
    assertEquals(1.0, fill.inodePercent!!, 0.001)
    assertEquals("Prometheus", fill.store)
    assertEquals("n1", fill.node)
    assertEquals(emptyList<String>(), fill.pods)
    assertFalse(fill.shared)
    assertTrue("a disk far larger than its claim", use.of("shop", "local")!!.shared)
    assertEquals(listOf("data-db-0"), Attention.volumes(use).map { (it as AttentionItem.VolumeFilling).name })
    assertFalse(use.unmeasured)
  }

  @Test
  fun aClaimSeveralNodesMountIsReadOnOneOfThem() = runBlocking {
    val series = stored("shared", "n2", "used_bytes" to 9, "capacity_bytes" to 10) + stored("shared", "n1", "used_bytes" to 4, "capacity_bytes" to 10)
    val fill = VolumeStats.completed(VolumeUse(refused = true), listOf(claim("shop", "shared", "10"))) { StoredVolumes("Mimir", series) }.of("shop", "shared")
    assertEquals("n1", fill?.node)
    assertEquals(40.0, fill!!.percent, 0.001)
  }

  @Test
  fun theStoreIsAskedForWhatNoKubeletToldOnly() = runBlocking {
    val claims = listOf(claim("shop", "a", "10"), claim("shop", "b", "10"))
    val told = VolumeStats.fills(listOf(summary(summaryOf("n1", Triple("web-0", "a", 5L to 10L)))), claims)
    var asked = 0
    val ask: suspend () -> StoredVolumes? = {
      asked++
      StoredVolumes("Prometheus", stored("a", null, "used_bytes" to 9, "capacity_bytes" to 10) + stored("b", null, "used_bytes" to 8, "capacity_bytes" to 10))
    }
    val whole = VolumeUse(told)
    assertEquals(whole, VolumeStats.completed(whole, claims, ask))
    assertEquals("every kubelet answered", 0, asked)
    val use = VolumeStats.completed(VolumeUse(told, unread = listOf("n2")), claims, ask)
    assertEquals(1, asked)
    assertEquals("web-0", use.of("shop", "a")?.pod)
    assertEquals(80.0, use.of("shop", "b")!!.percent, 0.001)
    assertEquals(listOf("n2"), use.unread)
  }

  @Test
  fun aStoreThatFailsOrIsMissingLeavesTheVolumesUnmeasured() = runBlocking {
    val refused = VolumeUse(refused = true)
    val claims = listOf(claim("shop", "a", "10"))
    assertEquals(refused, VolumeStats.completed(refused, claims) { null })
    assertEquals(refused, VolumeStats.completed(refused, claims) { throw IOException("timeout") })
    assertTrue(refused.unmeasured)
    assertFalse("one node did not answer: it is told as such", VolumeUse(unread = listOf("n1")).unmeasured)
    assertFalse(VolumeUse().unmeasured)
  }

  @Test
  fun aVolumeWithoutSizeOrClaimIsLeftOut() {
    val json = """{"node":{"nodeName":"n1"},"pods":[{"podRef":{"name":"nfs-0","namespace":"shop"},"volume":[{"name":"data","pvcRef":{"name":"nfs","namespace":"shop"}},{"name":"scratch","usedBytes":1,"capacityBytes":2}]}]}"""
    assertTrue(VolumeStats.fills(listOf(summary(json)), listOf(claim("shop", "nfs", "1Gi"))).isEmpty())
  }

  @Test
  fun aClaimOfUnknownSizeIsNeverTakenForShared() {
    val fills = VolumeStats.fills(listOf(summary(summaryOf("n1", Triple("db-0", "data-db-0", 1L to 500_000_000_000L)))), emptyList())
    assertFalse(fills.getValue("shop/data-db-0").shared)
  }

  private val server = MockWebServer()

  /** Every path the API server was asked for. */
  private val asked = CopyOnWriteArrayList<String>()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private val kube by lazy { KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) }

  private fun serve(answer: (node: String) -> MockResponse) {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val target = request.target
          asked += target
          return answer(target.removePrefix("/api/v1/nodes/").substringBefore('/'))
        }
      }
  }

  private val claims = listOf(claim("shop", "data-db-0", "20Gi"), claim("shop", "data-db-1", "20Gi"))

  @Test
  fun asksEachNodeThroughTheApiServer() = runBlocking {
    serve { node -> MockResponse(body = summaryOf(node, Triple("db-${node.last()}", "data-db-${node.last()}", 10_000_000_000L to 20_000_000_000L))) }
    val use = VolumeStats.read(kube, listOf("n0", "n1"), claims)
    assertEquals(setOf("/api/v1/nodes/n0/proxy/stats/summary", "/api/v1/nodes/n1/proxy/stats/summary"), asked.toSet())
    assertFalse(use.refused)
    assertEquals(listOf("n0", "n1"), listOf(use.of("shop", "data-db-0")!!.node, use.of("shop", "data-db-1")!!.node))
  }

  @Test
  fun aRefusedProxyIsTheRefusalOfEveryNodeAndAsksNoOther() = runBlocking {
    serve { MockResponse(code = 403, body = fixture("forbidden.json")) }
    val use = VolumeStats.read(kube, listOf("lookout-control-plane", "n1", "n2"), claims)
    assertTrue(use.refused)
    assertTrue(use.fills.isEmpty())
    assertEquals(listOf("/api/v1/nodes/lookout-control-plane/proxy/stats/summary"), asked)
  }

  @Test
  fun noNodeToAskIsARefusal() = runBlocking {
    assertTrue(VolumeStats.read(kube, emptyList(), claims).refused)
  }

  @Test
  fun aNodeThatFailsIsUnreadAndTheOthersStillCount() = runBlocking {
    serve { node ->
      when (node) {
        "gone" -> MockResponse(code = 404, body = fixture("not-found.json"))
        "down" -> MockResponse(code = 503, body = """{"kind":"Status","code":503,"message":"error trying to reach service: dial tcp 10.0.0.9:10250: connect: no route to host"}""")
        else -> MockResponse(body = summaryOf(node, Triple("db-0", "data-db-0", 1L to 20_000_000_000L)))
      }
    }
    val use = VolumeStats.read(kube, listOf("n0", "gone", "down"), claims)
    assertFalse(use.refused)
    assertEquals(listOf("gone", "down"), use.unread)
    assertEquals(setOf("shop/data-db-0"), use.fills.keys)
  }

  @Test
  fun aFirstNodeThatFailsOtherwiseDoesNotStopTheRead() = runBlocking {
    serve { node -> if (node == "n0") MockResponse(code = 500, body = "kubelet error") else MockResponse(body = summaryOf(node, Triple("db-1", "data-db-1", 1L to 20_000_000_000L))) }
    val use = VolumeStats.read(kube, listOf("n0", "n1"), claims)
    assertFalse(use.refused)
    assertEquals(listOf("n0"), use.unread)
    assertEquals(setOf("shop/data-db-1"), use.fills.keys)
  }
}
