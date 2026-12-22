package casa.nerds.lookout.scale

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.ArgoAppList
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventIndex
import casa.nerds.lookout.kube.EventList
import casa.nerds.lookout.kube.EventQuery
import casa.nerds.lookout.demo.DemoFleet
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetLayout
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodePools
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.PodTable
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.Snooze
import casa.nerds.lookout.kube.Snoozes
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.ui.logs.LogLine
import casa.nerds.lookout.ui.logs.LogReader
import casa.nerds.lookout.ui.now.NowUiState
import casa.nerds.lookout.ui.objects.ObjectLists
import casa.nerds.lookout.ui.search.CustomList
import casa.nerds.lookout.ui.search.searchUiState
import java.io.File
import java.time.Duration
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Times what the app derives on a refresh or a keystroke, over a made-up cluster of the size
 * real ones have (see [ScaleSize.LARGE]). `mise run bench:scale` runs it and prints the table;
 * `docs/development.md` ("Measuring performance") tells how to read it.
 */
class ScaleBenchmark {

  /** One derivation: what a person does that runs it, and how long it may take on the JVM. */
  private class Case(val name: String, val budgetMs: Double, val run: () -> Any?)

  private class Row(val case: Case, val median: Double, val worst: Double, val allocatedKib: Long)

  /**
   * Bytes the calling thread allocated so far. Asked through reflection: the JVM that runs the
   * tests has the counter, the Android classes the tests compile against do not name it.
   */
  private val allocatedBytes: () -> Long =
    runCatching {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val read = Class.forName("com.sun.management.ThreadMXBean").getMethod("getCurrentThreadAllocatedBytes")
        val counter: () -> Long = { read.invoke(bean) as Long }
        counter().let { counter }
      }
      .getOrDefault { 0L }

  /** Every derivation runs once over a small cluster in the normal test run, so none goes stale. */
  @Test
  fun everyDerivationRunsOnASmallCluster() {
    val cluster = ScaleCluster(ScaleSize.SMALL)
    val cases = cases(cluster)
    cases.forEach { assertTrue(it.name, it.run() != null) }
    assertEquals(ScaleSize.SMALL.pods, PodTable.parse(cluster.podTableJson).size)
  }

  @Test
  fun largeCluster() {
    assumeTrue("set -Pscale to run the scale benchmark", System.getProperty("lookout.scale") == "true")
    val size = ScaleSize.LARGE
    val cluster = ScaleCluster(size)
    val cases = cases(cluster)
    val rows =
      cases.map { case ->
        // Until the JIT has compiled it: at least 30 runs and half a second.
        val warmUntil = System.nanoTime() + 500_000_000
        var warm = 0
        while (warm < 30 || System.nanoTime() < warmUntil) {
          sink = case.run()
          warm++
        }
        val times = List(RUNS) { val t = System.nanoTime(); sink = case.run(); (System.nanoTime() - t) / 1e6 }.sorted()
        val before = allocatedBytes()
        repeat(RUNS) { sink = case.run() }
        Row(case, times[RUNS / 2], times.last(), (allocatedBytes() - before) / RUNS / 1024)
      }
    val table = buildString {
      appendLine("Scale benchmark: ${size.pods} pods, ${size.nodes} nodes, ${size.namespaces} namespaces, ${size.deployments} Deployments, ${size.events} events, ${size.crdKinds} CRD kinds, ${size.customObjects} objects of one, ${size.logLines} log lines")
      appendLine("JVM ${System.getProperty("java.version")}, median and worst of $RUNS runs after warm-up in ms, memory allocated by a run in KiB")
      appendLine()
      appendLine("| Derivation | Median ms | Worst ms | Budget ms | Allocated KiB |")
      appendLine("| --- | --- | --- | --- | --- |")
      rows.forEach { r -> appendLine("| ${r.case.name} | ${"%.2f".format(r.median)} | ${"%.2f".format(r.worst)} | ${"%.0f".format(r.case.budgetMs)}${if (r.median > r.case.budgetMs) " OVER" else ""} | ${r.allocatedKib} |") }
    }
    println(table)
    System.getProperty("lookout.scale.out")?.let { File(it).apply { parentFile?.mkdirs() }.writeText(table) }
  }

  @OptIn(ExperimentalSerializationApi::class)
  private fun cases(cluster: ScaleCluster): List<Case> {
    val pods = PodTable.parse(cluster.podTableJson)
    val index = Search.index(pods, cluster.others, cluster.nodeAddresses)
    val custom = CustomList(cluster.customKind, cluster.customObjects, null)
    fun key(name: String, q: String, customList: CustomList? = null) =
      Case("Search: key `$name`", KEY) { searchUiState("scale", index, null, q, 50, cluster.catalog, customList, talos = true) }

    val light = pods.map { it.asPod() }
    // The pods of a DaemonSet on a big cluster, as an object page lists them.
    val many = light.take(PAGE_PODS)
    val deploy = cluster.others.first { it.kind == "Deployment" }
    val seeAll = ObjectLists.podsQuery(ObjectKey("Deployment", deploy.namespace, deploy.name))
    val items = Attention.items(light, cluster.nodes, cluster.now, cluster.cronJobs)
    val nowMs = cluster.now.toEpochMilli()
    // 200 alerts firing, a quarter of them critical; every other critical one names a failing pod.
    val failingPods = items.filterIsInstance<AttentionItem.FailingWorkload>().flatMap { it.pods }
    val alerts =
      List(200) { i ->
        val pod = failingPods.getOrNull(i / 8).takeIf { i % 8 == 0 }
        val labels = mapOf("alertname" to "Alert${i % 40}", "severity" to if (i % 4 == 0) "critical" else "warning", "instance" to "10.0.0.$i")
        AmAlert(labels + (pod?.let { mapOf("namespace" to it.metadata.namespace.orEmpty(), "pod" to it.metadata.name) } ?: emptyMap()), fingerprint = "f$i", startsAt = "2026-12-04T10:00:00Z")
      }
    val critical = Attention.alerts(alerts)
    val snoozes = items.filterIndexed { i, _ -> i % 5 == 0 }.associate { it.id.key to Snooze(until = nowMs + 3_600_000) }

    val machines = cluster.nodes.map { Fleet.machine(it, cluster.now) }
    val counted = Fleet.withPods(machines, pods)
    // The Machines tab of a cluster of hundreds of nodes, as the demo makes them up.
    val snapshots = Json { ignoreUnknownKeys = true }
    val fleet = DemoFleet.nodes(FLEET, cluster.now).map { snapshots.decodeFromJsonElement(KubeNode.serializer(), it) }
    val fleetNames = fleet.map { it.metadata.name }
    val fleetMachines = Fleet.machines(fleet, cluster.now)
    val eventRows = EventFold.rows(cluster.events, warningsOnly = false, foldRepeats = false)
    val eventIndex = EventIndex(eventRows)
    val eventNamespace = eventIndex.chips.namespaces.first().value
    val eventList = snapshots.encodeToString(EventList.serializer(), EventList(items = cluster.events))

    val raw = cluster.logLines
    val lines = raw.map { LogLine.parse(it) }
    // A followed log: each run drops the oldest lines and brings as many new ones.
    val followed = LogReader().also { it.view(lines, "", raw = false, errorsOnly = false) }
    var window = lines
    var next = 0
    val typed = LogReader().also { it.view(lines, "", raw = false, errorsOnly = false) }

    val podTable = cluster.podTableJson.toByteArray()
    val argo = cluster.argoAppsJson.toByteArray()

    return listOf(
      Case("Pods: Table JSON of ${pods.size} rows read, held as text (${podTable.size / 1024} KiB)", REFRESH) { PodTable.parse(podTable.decodeToString()) },
      Case("Pods: the same, as it arrives", REFRESH) { PodTable.read(podTable.inputStream()) },
      Case("Argo CD: ${cluster.argoApps} apps read whole, held as text (${argo.size / 1024} KiB)", REFRESH) { KubeClient.json.decodeFromString(ArgoAppList.serializer(), argo.decodeToString()) },
      Case("Argo CD: the same, as it arrives", REFRESH) { KubeClient.json.decodeFromStream(ArgoAppList.serializer(), argo.inputStream()) },
      Case("Search: index of ${index.size} objects built", REFRESH) { Search.index(pods, cluster.others, cluster.nodeAddresses) },
      key("", ""),
      key("k", "k"),
      key("ku", "ku"),
      key("kube-api", "kube-api"),
      key("kind:pod ns:media", "kind:pod ns:media"),
      key("10.42.3.1", "10.42.3.1"),
      key("ns:te", "ns:te"),
      key("kind:c", "kind:c"),
      key("is:failing", "is:failing"),
      key("certificate api (${cluster.customObjects.size} custom objects)", "certificate api", custom),
      key(seeAll.trim(), seeAll),
      Case("Object page: ${many.size} pods of a workload ordered worst first", REFRESH) { ObjectLists.pods(many) },
      Case("Now: pod lines as pods", REFRESH) { pods.map { it.asPod() } },
      Case("Now: items from pods and nodes (${items.size} items)", REFRESH) { Attention.items(light, cluster.nodes, cluster.now, cluster.cronJobs) },
      Case("Now: critical alerts of ${alerts.size} as items (${critical.size} items)", REFRESH) { Attention.alerts(alerts) },
      Case("Now: items sorted, snoozed and grouped", REFRESH) {
        // What NowViewModel.state does with each state gathered.
        val all = Attention.foldAlerts(NowUiState.Ready("scale", null, core = items, alerts = critical).items!!).items
        val live = Snoozes.live(snoozes, all, nowMs)
        Snoozes.arrange(all, live, nowMs)
      },
      Case("Now: warnings of the last hour, counted", REFRESH) { EventFold.warningsSince(cluster.events, cluster.now.minus(Duration.ofHours(1))).size },
      Case("Machines: ${machines.size} rows from nodes", REFRESH) { cluster.nodes.map { Fleet.machine(it, cluster.now) } },
      Case("Machines: pods counted on each machine", REFRESH) { Fleet.withPods(machines, pods) },
      Case("Machines: summary line and sites, per composition", FRAME) { Fleet.summary(counted) to Fleet.sites(counted) },
      Case("Machines: ${fleet.size} nodes as machines with their pools, by label", REFRESH) { Fleet.machines(fleet, cluster.now) },
      Case("Machines: ${fleet.size} nodes given their pools by name", REFRESH) { NodePools.prefixes(fleetNames) },
      Case("Machines: ${fleetMachines.size} machines grouped by pool and folded, per change of the list", FRAME) { Fleet.groups(fleetMachines, FleetGrouping.POOL).map { FleetLayout.fold(it, fleetMachines.size) } },
      Case("Events: list of ${cluster.events.size} read from JSON (${eventList.length / 1024} KiB)", REFRESH) { snapshots.decodeFromString(EventList.serializer(), eventList) },
      Case("Events: ${cluster.events.size} folded, warnings only", REFRESH) { EventFold.rows(cluster.events, warningsOnly = true, foldRepeats = true) },
      Case("Events: all folded", REFRESH) { EventFold.rows(cluster.events, warningsOnly = false, foldRepeats = true) },
      Case("Events: all, one row each", REFRESH) { EventFold.rows(cluster.events, warningsOnly = false, foldRepeats = false) },
      // Events that were never folded, as a list brings them: copies, made within the run.
      Case("Events: all folded, the first time after a list", REFRESH) { EventFold.rows(cluster.events.map { it.copy() }, warningsOnly = false, foldRepeats = true) },
      Case("Events: ${eventRows.size} rows made ready to narrow, with their chips", REFRESH) { EventIndex(eventRows) },
      Case("Events: key `backoff po` in the filter over ${eventRows.size} rows", KEY) { eventIndex.filter(EventQuery(text = "backoff po")) },
      Case("Events: key `zz`, which no row holds", KEY) { eventIndex.filter(EventQuery(text = "zz")) },
      Case("Events: a namespace chip, a reason chip and a text", KEY) { eventIndex.filter(EventQuery(namespaces = setOf(eventNamespace), reasons = setOf("BackOff"), text = "attempt 3")) },
      Case("Events: snapshot of all written as JSON", REFRESH) { snapshots.encodeToString(EventsSnapshot.serializer(), EventsSnapshot(cluster.events, 0)) },
      Case("Logs: ${raw.size} lines split from their timestamps", REFRESH) { raw.map { LogLine.parse(it) } },
      Case("Logs: ${lines.size} lines read apart, first view", REFRESH) { LogReader().view(lines, "", raw = false, errorsOnly = false) },
      Case("Logs: a batch of $BATCH new lines while following", KEY) {
        window = window.subList(BATCH, window.size) + List(BATCH) { LogLine.parse(raw[next++ % raw.size]) }
        followed.view(window, "", raw = false, errorsOnly = false)
      },
      Case("Logs: key `error` in the filter", KEY) { typed.view(lines, "error", raw = false, errorsOnly = false) },
      Case("Logs: ${PodLogs.MAX_FOLLOWED} of ${many.size} pods of a workload picked to follow, and their containers", REFRESH) { PodLogs.followed(many) to PodLogs.containers(many) },
    )
  }

  private companion object {
    const val RUNS = 15
    const val BATCH = 50
    const val PAGE_PODS = 500

    /** The nodes of the cluster the Machines tab is timed over. */
    const val FLEET = 500

    /** Milliseconds of derivation a keystroke may cost, and a refresh, on the JVM. */
    const val KEY = 16.0
    const val REFRESH = 100.0

    /** What runs in composition shares the 16 ms of a frame with layout and drawing. */
    const val FRAME = 2.0

    /** Keeps the JIT from dropping a derivation whose result nothing reads. */
    @Volatile var sink: Any? = null
  }
}
