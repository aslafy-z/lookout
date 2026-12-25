package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import casa.nerds.lookout.data.ReadFailure
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.MetricShapes
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.integrations.Mimir
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.RestartHistory
import casa.nerds.lookout.integrations.StoreCircuit
import casa.nerds.lookout.integrations.VolumeFill
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.PodResources
import casa.nerds.lookout.kube.ResourceLevels
import casa.nerds.lookout.ui.settings.discoverAgain
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.Series
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.place
import casa.nerds.lookout.data.Source
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Report
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Cause
import androidx.compose.runtime.mutableStateMapOf
import casa.nerds.lookout.data.problem
import androidx.navigation3.runtime.NavKey

/**
 * The metrics of a machine over time, from the metrics store: the root cgroup of its node,
 * whole, read against what the machine has (its Node's capacity, else what it offers pods), as
 * the Overview reads it.
 */
@Composable
fun NodeMetrics(node: String, navigate: ((NavKey) -> Unit)? = null) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val status = cluster?.let { app.data(it).nodes.collectOnPage().value.value }?.firstOrNull { it.metadata.name == node }?.status
  val has = { key: String -> status?.capacity?.get(key) ?: status?.allocatable?.get(key) }
  val cores = coresFormat()
  val resources = LocalContext.current.resources
  // A machine's cores are a whole number: "8 cores", not "8.00 cores".
  val whole = { v: Double -> if (v >= 1 && v == Math.floor(v)) resources.getQuantityString(R.plurals.metrics_cores_whole, v.toInt(), v.toInt()) else cores(v) }
  val cpu = has("cpu")?.let(NodeUsageParse::cores)?.let { listOf(ChartLevel(stringResource(R.string.metrics_capacity, whole(it)), it, dashed = false, reference = true)) }.orEmpty()
  val memory = has("memory")?.let(NodeUsageParse::bytes)?.let { listOf(ChartLevel(stringResource(R.string.metrics_capacity, bytes(it)), it, dashed = false, reference = true)) }.orEmpty()
  val pods = has("pods")?.toDoubleOrNull()?.let { listOf(ChartLevel(stringResource(R.string.metrics_max_pods, it.toLong()), it, dashed = false, reference = true)) }.orEmpty()
  val count = has("cpu")?.let(NodeUsageParse::cores)
  val loadLevels = count?.let { listOf(ChartLevel(pluralStringResource(R.plurals.metrics_load_cpus, it.toInt(), it.toInt()), it, dashed = true, reference = true)) }.orEmpty()
  val ne = Prom.NodeExporter
  val used = stringResource(R.string.metrics_used)
  MetricsPanel(navigate) { window ->
    // CPU and memory always; the rest only where node-exporter (or kube-state-metrics) answers for the machine.
    LinesChart("node-$node|cpu", stringResource(R.string.metrics_cpu), listOf(Prom.nodeCpu(node) to used, ne.iowait(node) to stringResource(R.string.metrics_iowait)), window, cores, ChartUnit.CORES, cpu, always = true)
    LinesChart("node-$node|load", stringResource(R.string.metrics_load), listOf(ne.load(node) to null), window, { "%.2f".format(java.util.Locale.ROOT, it) }, ChartUnit.LOAD, loadLevels)
    LinesChart("node-$node|memory", stringResource(R.string.metrics_memory), listOf(Prom.nodeMemory(node) to used, ne.cache(node) to stringResource(R.string.metrics_cache)), window, ::bytes, ChartUnit.BYTES, memory, always = true)
    WaitsChart("node-$node|pressure", ne.ioPressure(node), ne.memoryPressure(node), window)
    LinesChart("node-$node|disk", stringResource(R.string.metrics_disk_io), listOf(ne.diskRead(node) to stringResource(R.string.metrics_read), ne.diskWritten(node) to stringResource(R.string.metrics_written)), window, ::bytesPerSecond, ChartUnit.BYTES_PER_SECOND)
    FilesystemCharts(node, window)
    LinesChart("node-$node|network", stringResource(R.string.metrics_network), listOf(ne.networkReceive(node) to stringResource(R.string.metrics_receive), ne.networkTransmit(node) to stringResource(R.string.metrics_transmit)), window, ::bytesPerSecond, ChartUnit.BYTES_PER_SECOND)
    LinesChart("node-$node|pods", stringResource(R.string.metrics_pods), listOf(ne.pods(node) to null), window, { "%.0f".format(java.util.Locale.ROOT, it) }, ChartUnit.COUNT, pods)
    LinesChart("node-$node|temperature", stringResource(R.string.metrics_temperature), listOf(ne.temperature(node) to null), window, ::celsius, ChartUnit.CELSIUS)
  }
}

/** The share of the time some process waited for its [disk], and for [memory], as Resources tells it of the last five minutes. */
@Composable
private fun WaitsChart(key: String, disk: String, memory: String, window: MetricWindow) =
  LinesChart(key, stringResource(R.string.res_waits), listOf(disk to stringResource(R.string.metrics_waits_disk), memory to stringResource(R.string.metrics_waits_memory)), window, ::percent, ChartUnit.PERCENT)

/**
 * One or two lines over [window] in one chart, [lines] each a query and its name in
 * the legend (the second in the softer gray). The card's value is the first line's. Unless it is
 * [always] there (CPU and memory, which cAdvisor answers), the chart is one a store may not have
 * the series of ([optionalCard]): a store without node-exporter shows only what it has.
 */
@Composable
private fun LinesChart(key: String, title: String, lines: List<Pair<String, String?>>, window: MetricWindow, format: (Double) -> String, unit: ChartUnit, levels: List<ChartLevel> = emptyList(), always: Boolean = false) {
  val queries = lines.map { window.stretch(it.first) }
  MetricRead(
    "$key|${window.key}|${queries.first()}",
    title,
    fetch = { prom -> readLines(queries.map { q -> { prom.range(q, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end).firstOrNull()?.points.orEmpty() } }) },
    value = { all, readAt -> all.first().latest(window, readAt)?.let { format(it.value) } ?: "–" },
    valueAt = { all, at -> all.first().filter { !it.value.isNaN() }.nearest(at, window.reach())?.let { format(it.value) } },
    optional = key.takeIf { !always },
    empty = { all -> all.all { it.isEmpty() } },
  ) { all ->
    LineChart(title, all.mapIndexed { i, points -> ChartLine(points, if (i == 0) LookoutTheme.colors.usage else LookoutTheme.colors.usageSoft, lines[i].second.takeIf { lines.size > 1 }) }, window, format, unit, levels)
  }
}

/**
 * The lines of one chart, read at once. The first must answer, or the read fails; a later one
 * (iowait beside CPU, the cache beside memory) that fails reads as no points, so a query the
 * store refuses or a node-exporter that times out leaves the chart drawn with its first line.
 */
internal suspend fun readLines(reads: List<suspend () -> List<Point>>): List<List<Point>> =
  coroutineScope {
    reads
      .mapIndexed { i, read ->
        async {
          if (i == 0) {
            read()
          } else {
            try {
              read()
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              emptyList()
            }
          }
        }
      }
      .awaitAll()
  }

/**
 * How full each filesystem of the machine that holds data is over [window], as a percent, a card
 * per mount point, fullest first ([fullestMounts]), flagged from [USAGE_WARN]. A chart a store
 * may not have the series of, as [LinesChart]; drawn, its cards follow the panel's rules as
 * [MetricRead] does: they stay as last read while the panel tells a failure, and the first one
 * says why a refresh failed.
 */
@Composable
private fun FilesystemCharts(node: String, window: MetricWindow) {
  val query = Prom.NodeExporter.filesystems(node)
  val seen = rememberSeriesKey("fs|$node")
  val known = seriesMemory.state(seen)
  val key = "fs|$node|${window.key}"
  val read = rememberMetric(key, seen) { prom -> fullestMounts(prom.range(query, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end)) }
  val covered = toldByPanel(key, read.notice)
  val mounts = read.answer
  val none = mounts?.isEmpty()
  LaunchedEffect(seen, none, read.readAt) { if (none != null) seriesMemory.saw(seen, present = !none, read.readAt) }
  if (optionalCard(known, mounts != null, none == true, read.failed) == OptionalCard.HIDE) return
  if (mounts == null) {
    // Nothing drawn yet: why, unless the panel tells it.
    if (!read.hidden && !covered) ChartCard(stringResource(R.string.metrics_filesystems)) { read.Status() }
    return
  }
  val at = panelCursor()
  mounts.forEachIndexed { i, (mount, points) ->
    val title = stringResource(R.string.metrics_filesystem, mount)
    val shown = (if (at != null) points.nearest(at, window.reach()) else points.latest(window, read.readTime))?.value?.let(::percent) ?: "–"
    val full = points.last().value >= USAGE_WARN * 100
    ChartCard(title, shown, warn = full) {
      CompositionLocalProvider(LocalChartReadAt provides read.readTime) {
        LineChart(title, listOf(ChartLine(points, if (full) LookoutTheme.colors.glyphWarn else LookoutTheme.colors.usage)), window, ::percent, ChartUnit.PERCENT, ceiling = 100.0)
      }
      // One read for every mount: its notice is told once, under the first.
      read.Status(covered || i > 0)
    }
  }
}

/** The [MAX_FILESYSTEMS] fullest of [series] by the latest fill each read, by mount point; a mount with no number read is left out. */
internal fun fullestMounts(series: List<Series>): List<Pair<String, List<Point>>> =
  series
    .map { it.labels["mountpoint"].orEmpty() to it.points.filter { p -> !p.value.isNaN() } }
    .filter { it.second.isNotEmpty() }
    .sortedByDescending { it.second.last().value }
    .take(MAX_FILESYSTEMS)

/** The filesystems a machine's Metrics tab draws at most: the fullest ones. */
private const val MAX_FILESYSTEMS = 4

/**
 * What the panels learnt this session of the series each store has, by chart (true when it has
 * them): a chart of a machine whose series the store does not have is read every
 * [ClusterData.SLOW_POLL] rather than with the charts ([seriesPoll]), and takes no room
 * ([optionalCard]). A Retry asks again at once, and only an answer read after it counts.
 */
internal class SeriesMemory {
  private val known = mutableStateMapOf<String, Boolean>()

  /** When the absent ones were last forgotten: an answer read before says nothing new. */
  @Volatile private var forgotAt = 0L

  fun state(key: String): Boolean? = known[key]

  /** What an answer read at [readAt] tells of the series under [key]. */
  fun saw(key: String, present: Boolean, readAt: Long) {
    if (readAt < forgotAt) return
    if (known[key] != present) known[key] = present
  }

  fun forgetAbsent(now: Long = System.currentTimeMillis()) {
    forgotAt = now
    known.filterValues { !it }.keys.forEach { known.remove(it) }
  }
}

/** How often a chart is read, as of what is [known] of its series: one the store does not have every [ClusterData.SLOW_POLL] at most. */
internal fun seriesPoll(known: Boolean?, poll: Long): Long = if (known == false) maxOf(poll, ClusterData.SLOW_POLL) else poll

private val seriesMemory = SeriesMemory()

/** A chart of [store] under [key] on [cluster]: another cluster, store or tenant is another chart. */
internal fun seriesKey(cluster: String?, store: Integration?, key: String) = "$cluster|${store?.id}|${store?.headers?.values?.joinToString()}|$key"

/** [seriesKey] for the selected cluster and the metrics store in use. */
@Composable
private fun rememberSeriesKey(key: String): String {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  return seriesKey(cluster, rememberMetricsStore(), key)
}

/** Whether a chart a store may not have the series of takes room in its panel. */
internal enum class OptionalCard {
  SHOW,
  HIDE,
}

/**
 * Whether a chart whose series a store may not have shows, from what is [known] of them (null on
 * the first read) and its read: [answered], [empty], [failed]. A chart not yet known takes no
 * room until it has something to draw, so a store without node-exporter shows no card that comes
 * and goes; one known to exist keeps its card while another window is read; a failure is told.
 */
internal fun optionalCard(known: Boolean?, answered: Boolean, empty: Boolean, failed: Boolean): OptionalCard =
  when {
    answered -> if (empty) OptionalCard.HIDE else OptionalCard.SHOW
    known == true || failed -> OptionalCard.SHOW
    else -> OptionalCard.HIDE
  }

/**
 * The metrics of [pods] of [namespace] taken together: one pod, or the pods of a workload. CPU
 * and memory are drawn against what the pods ask for and may use, summed from their specs, and
 * each claim they mount gets its fill.
 */
@Composable
fun PodMetrics(namespace: String, pods: List<KubePod>, navigate: ((NavKey) -> Unit)? = null) {
  if (metricsSource() != MetricsSource.STORE) return PodsTop(namespace, pods)
  val matcher = remember(pods) { Prom.podMatcher(pods.map { it.metadata.name }) }
  val cores = remember(pods) { PodResources.cpu(pods) }
  val cpu = levels(cores, coresFormat())
  val memory = levels(remember(pods) { PodResources.memory(pods) }, ::bytes)
  val claims = remember(pods) { pods.flatMap { pod -> pod.spec.volumes.mapNotNull { it.persistentVolumeClaim?.claimName } }.distinct() }
  MetricsPanel(navigate) { window ->
    UsageChart("pods|cpu", stringResource(R.string.metrics_cpu), Prom.cpu(namespace, matcher), window, coresFormat(), ChartUnit.CORES, cpu) {
      if (cores.limited) CpuHeldLine(namespace, matcher, window)
    }
    UsageChart("pods|memory", stringResource(R.string.metrics_memory), Prom.memory(namespace, matcher), window, ::bytes, ChartUnit.BYTES, memory)
    WaitsChart("pods|waits|$namespace|$matcher", Prom.diskWaits(namespace, matcher), Prom.memoryWaits(namespace, matcher), window)
    RestartsChart(namespace, matcher, pods.sumOf { it.restarts }, window)
    NetworkChart(namespace, matcher, window)
    if (claims.isNotEmpty()) VolumeCharts(namespace, claims, window)
  }
}

/**
 * That a CPU limit held a container of the pods back over [window]: their use, averaged over minutes, stays under a
 * limit that stops them many times a second. Nothing while it is not read, and nothing when it fails: the chart above says why.
 */
@Composable
private fun CpuHeldLine(namespace: String, matcher: String, window: MetricWindow) {
  val query = window.stretch(Prom.cpuHeld(namespace, matcher))
  val read = rememberMetric("cpu-held|${window.key}|$query") { prom -> prom.range(query, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end) }
  read.answer?.let(MetricShapes::cpuHeld)?.let { Caution(it.said) }
}

/** The request as a dashed level and the limit as a solid one, each saying so when there is none; the limit, else the request, is what the peak is told against. */
@Composable
private fun levels(of: ResourceLevels, format: (Double) -> String): List<ChartLevel> =
  listOf(
    ChartLevel(of.request?.let { stringResource(R.string.metrics_requests, format(it)) } ?: stringResource(R.string.metrics_no_request), of.request, dashed = true, reference = of.limit == null),
    ChartLevel(
      when {
        of.limit != null -> stringResource(R.string.metrics_limit, format(of.limit))
        of.limited -> stringResource(R.string.metrics_no_limit_some, of.unbounded, of.containers)
        else -> stringResource(R.string.metrics_no_limit)
      },
      of.limit,
      dashed = false,
      reference = true,
    ),
  )

/** How full a PersistentVolumeClaim is. */
@Composable
fun ClaimMetrics(namespace: String, claim: String, navigate: ((NavKey) -> Unit)? = null) {
  val claims = remember(claim) { listOf(claim) }
  MetricsPanel(navigate) { window -> VolumeCharts(namespace, claims, window) }
}

/** The reads of the charts of one panel, for its Retry, and the notice each chart has, by its key. */
private class PanelReads {
  val reads = mutableSetOf<Resource<*>>()
  val notices = mutableStateMapOf<String, Notice>()
}

/**
 * The notices of the charts of a panel, by chart, told once: a problem two charts or more share
 * (one store, one failure) is [shared], said once by the panel, and the charts it speaks for
 * are [covered]; a chart alone with its problem keeps it.
 */
internal data class PanelNotices(val shared: List<Notice>, val covered: Set<String>)

internal fun panelNotices(byChart: Map<String, Notice>): PanelNotices {
  val placed = place(byChart.map { (key, notice) -> Report(listOf(PANEL, key), notice) })
  val shared = placed.filter { it.covered.isNotEmpty() }
  // Told by the panel, a part of the page: inline, whatever the depth it was placed at.
  return PanelNotices(shared.map { it.notice.copy(scope = Scope.SECTION) }, shared.flatMap { p -> p.covered.map { it.last() } }.toSet())
}

private const val PANEL = "panel"


private val LocalPanelReads = compositionLocalOf<PanelReads?> { null }

/** What the panel can do for a failure, beyond a chart's own Retry. */
private val LocalPanelFixes = compositionLocalOf { emptyMap<Fix, () -> Unit>() }

/** Whether the panel around a chart already says that the store does not answer. */
private val LocalStoreDown = compositionLocalOf { false }

/** How often the reads of the window shown are asked again: a window with an end once ([MetricWindow.poll]). */
private val LocalWindowPoll = compositionLocalOf { Resource.POLL }

/** The window the panel shows, which the cursor ([LocalChartCursor]) must fall in to be read. */
private val LocalChartWindow = compositionLocalOf<MetricWindow?> { null }

/** The instant a finger stands on over a chart of the panel, when it falls in the window shown; else null. */
@Composable
private fun panelCursor(): Instant? {
  val at = LocalChartCursor.current?.value ?: return null
  return at.takeIf { LocalChartWindow.current?.holds(it) == true }
}

/** One chart that stands in no panel, over a [window] of its own: its value follows a finger on it as it does in a panel. */
@Composable
internal fun LoneChart(window: MetricWindow, chart: @Composable () -> Unit) {
  val cursor = remember(window) { mutableStateOf<Instant?>(null) }
  CompositionLocalProvider(LocalChartCursor provides cursor, LocalChartWindow provides window, content = chart)
}

/** Whether a person picked the window shown: the reads of a window picked are waited for by the page. */
private val LocalWindowPicked = compositionLocalOf { false }

/**
 * The window to look back over (1 h at first, [RangeBar]), [charts] for it, then where the
 * numbers come from. The window is a choice about the charts, so it stays with them; a span
 * dragged across a chart shows every chart over it, with the way back to the window before. When the store does not
 * answer, the panel says so once, as a notice with Retry: the charts with nothing to draw leave,
 * and the ones already drawn stay as they were last read. What several charts share (one store,
 * one failure) the panel tells once too, above them ([panelNotices]).
 */
@Composable
private fun MetricsPanel(navigate: ((NavKey) -> Unit)?, charts: @Composable (MetricWindow) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val source = rememberMetricsStore()
  val circuit = app.integrations.metricsCircuit
  val down = circuit.down.collectAsStateWithLifecycle().value?.takeIf { it.store == source?.let(StoreCircuit::key) }
  val panel = remember { PanelReads() }
  var window by rememberSaveable(stateSaver = WindowSaver) { mutableStateOf(MetricWindow.HOUR) }
  // The last window up to now that was shown: where a zoom or a pick goes back to.
  var back by rememberSaveable(stateSaver = WindowSaver) { mutableStateOf(MetricWindow.HOUR) }
  var picked by remember { mutableStateOf(false) }
  // The instant a finger stands on over any chart of the panel: every chart reads it.
  val cursor = remember { mutableStateOf<Instant?>(null) }
  val pick = { w: MetricWindow ->
    picked = picked || w != window
    if (window.last && !w.last) back = window
    window = w
    // An instant of the window before is not one of this window's.
    cursor.value = null
  }
  Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    RangeBar(window, pick, back)
    // A window that ended less than two minutes ago is polled until the store settles, then read once: the poll is in each read's key.
    var poll by remember(window) { mutableLongStateOf(window.poll()) }
    LaunchedEffect(window) {
      window.untilSettled()?.let { delay(it.toMillis()) }
      poll = window.poll()
    }
    val retry = {
      circuit.retry()
      seriesMemory.forgetAbsent()
      panel.reads.forEach { it.refresh(Priority.USER) }
    }
    val name = source?.kind?.title ?: stringResource(R.string.metrics_source_generic)
    if (down != null) {
      // A store that does not answer may answer again: told once for the panel, its charts with nothing to draw gone.
      NoticeView(Notice(Cause.DISCONNECTED, txt(R.string.metrics_store_down, name), down.message, scope = Scope.SECTION, freshness = Freshness.Missing, fixes = listOf(Fix.RETRY)), fixes = mapOf(Fix.RETRY to retry))
    }
    // What several charts share is told here once.
    val told = panelNotices(panel.notices)
    // Its own fixes, as a page offers them: Retry, and where the credentials or the access are mended.
    val fixes = clusterFixes(navigate, retry)
    told.shared.forEach { NoticeView(it, fixes = fixes, now = rememberNow()) }
    // Several clusters in one store, or it is not known, and nothing that tells which is this one: every figure adds them up.
    val held = app.integrations.storeClusters.collectAsStateWithLifecycle().value
    val choice = app.integrations.storeChoice.collectAsStateWithLifecycle().value
    val untold = app.integrations.storeUntold.collectAsStateWithLifecycle().value
    // Its Retry asks the store again which clusters it holds, which a discovery does.
    val again = {
      app.discoverAgain()
      retry()
    }
    storeNotice(source, held, choice, untold && down == null)?.let { NoticeView(it, fixes = fixes + (Fix.RETRY to again)) }
    CompositionLocalProvider(LocalPanelReads provides panel, LocalStoreDown provides (down != null), LocalWindowPicked provides picked, LocalPanelFixes provides fixes, LocalChartZoom provides { a, b -> pick(MetricWindow.between(a, b)) }, LocalWindowPoll provides poll, LocalChartCursor provides cursor, LocalChartWindow provides window) { charts(window) }
    source?.service?.let { service ->
      // A Mimir answers for one tenant: an empty chart may only mean another one holds the data.
      val tenant = source.headers[Mimir.TENANT_HEADER]
      val asked = if (tenant == null) service.toString() else stringResource(R.string.metrics_tenant, service.toString(), tenant)
      Text(listOfNotNull(asked, source.within?.matcher).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** [query] as one line over [window], read against [levels], with what is said of it [below]; its rate covers the step on long windows. */
@Composable
private fun UsageChart(key: String, title: String, query: String, window: MetricWindow, format: (Double) -> String, unit: ChartUnit, levels: List<ChartLevel> = emptyList(), below: @Composable () -> Unit = {}) {
  MetricRead(
    "$key|${window.key}|$query",
    title,
    fetch = { it.range(window.stretch(query), window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end).firstOrNull()?.points.orEmpty() },
    value = { points, readAt -> points.latest(window, readAt)?.let { format(it.value) } ?: "–" },
    valueAt = { points, at -> points.filter { !it.value.isNaN() }.nearest(at, window.reach())?.let { format(it.value) } },
  ) { points ->
    LineChart(title, listOf(ChartLine(points, LookoutTheme.colors.usage)), window, format, unit, levels)
    below()
  }
}

/** Bytes per second into and out of the pods of [matcher] over [window], both in one chart. */
@Composable
private fun NetworkChart(namespace: String, matcher: String, window: MetricWindow) {
  val title = stringResource(R.string.metrics_network)
  val receive = window.stretch(Prom.networkReceive(namespace, matcher))
  val transmit = window.stretch(Prom.networkTransmit(namespace, matcher))
  MetricRead(
    "network|${window.key}|$receive",
    title,
    fetch = { prom ->
      coroutineScope {
        val received = async { prom.range(receive, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end).firstOrNull()?.points.orEmpty() }
        val transmitted = async { prom.range(transmit, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end).firstOrNull()?.points.orEmpty() }
        received.await() to transmitted.await()
      }
    },
    value = { _, _ -> null },
  ) { (received, transmitted) ->
    LineChart(
      title,
      listOf(
        ChartLine(received, LookoutTheme.colors.usage, stringResource(R.string.metrics_receive)),
        ChartLine(transmitted, LookoutTheme.colors.usageSoft, stringResource(R.string.metrics_transmit)),
      ),
      window,
      ::bytesPerSecond,
      ChartUnit.BYTES_PER_SECOND,
    )
  }
}

/**
 * Container restarts of the pods of [matcher] as bars over [window], from kube-state-metrics.
 * Without it there is no history, only [sinceStart], the count the pods carry in their status.
 */
@Composable
private fun RestartsChart(namespace: String, matcher: String, sinceStart: Int, window: MetricWindow) {
  val bars = window.bars
  val query = window.stretch(Prom.restarts(namespace, matcher), bars)
  MetricRead(
    "restarts|${window.key}|$query",
    stringResource(R.string.metrics_restarts),
    fetch = { prom ->
      val end = window.endAt()
      val points = prom.range(query, window.duration, bars, PANEL_TIMEOUT, end).firstOrNull()?.points
      when {
        points != null -> RestartHistory(MetricShapes.restartBars(points, bars, window.step(bars), end))
        // No series for these pods: either nothing counts restarts, or it does not know them yet.
        prom.range(Prom.RESTARTS_KNOWN, Duration.ofMinutes(5), 1, PANEL_TIMEOUT).isEmpty() -> RestartHistory(null)
        else -> RestartHistory(emptyList())
      }
    },
    value = { history, _ -> history.bars?.takeIf { it.isNotEmpty() }?.let { "${history.total}" } },
  ) { history ->
    val counts = history.bars
    when {
      counts == null -> MetricsStatus(stringResource(R.string.metrics_restarts_unknown, sinceStart))
      counts.isEmpty() -> MetricsStatus(stringResource(R.string.metrics_no_data, windowPhrase(window)))
      history.total == 0 -> MetricsStatus(stringResource(R.string.metrics_restarts_none, windowPhrase(window)))
      else -> {
        Text(stringResource(R.string.metrics_restarts_scale, span(window.step(bars)), window.label), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
        BarChart(counts, stringResource(R.string.metrics_restarts_described, history.total, windowPhrase(window)))
      }
    }
  }
}

/**
 * How full each of [claims] is, as a percent of its capacity over [window]: a card per claim
 * from one read, flagged from [VolumeFill.WARN_PERCENT] on.
 */
@Composable
private fun VolumeCharts(namespace: String, claims: List<String>, window: MetricWindow) {
  val matcher = Prom.claimMatcher(claims)
  val used = Prom.volumeUsed(namespace, matcher)
  val capacity = Prom.volumeCapacity(namespace, matcher)
  val key = "volumes|${window.key}|$used"
  val read =
    rememberMetric(key) { prom ->
      coroutineScope {
        val usedSeries = async { prom.range(used, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end) }
        val capacitySeries = async { prom.range(capacity, window.duration, timeoutMs = PANEL_TIMEOUT, endAt = window.end) }
        MetricShapes.volumeFills(claims, usedSeries.await(), capacitySeries.await())
      }
    }
  val covered = toldByPanel(key, read.notice)
  val fills = read.answer
  if (fills == null) {
    if (!read.hidden && !covered) ChartCard(stringResource(R.string.metrics_volumes)) { read.Status() }
    return
  }
  val cursor = panelCursor()
  fills.forEachIndexed { i, fill ->
    val title = stringResource(R.string.metrics_volume, fill.claim)
    val now = fill.now
    // At the cursor, the fill there, or "–" where the series has no point near it.
    val shown = cursor?.let { fill.percent.filter { p -> !p.value.isNaN() }.nearest(it, window.reach())?.value?.let(::percent) ?: "–" } ?: now?.let { fill.percent.latest(window, read.readTime)?.value?.let(::percent) ?: "–" }
    ChartCard(title, shown, warn = fill.warn) {
      if (now == null) {
        MetricsStatus(stringResource(R.string.metrics_volume_none, windowPhrase(window)))
      } else {
        val sizes = stringResource(R.string.metrics_volume_sizes, bytes(fill.used ?: 0.0), bytes(fill.capacity ?: 0.0))
        val trend = fill.trend?.let { stringResource(R.string.metrics_volume_trend, "%+.1f".format(it), window.label) }
        CompositionLocalProvider(LocalChartReadAt provides read.readTime) {
          LineChart(
            title,
            listOf(ChartLine(fill.percent, if (fill.warn) LookoutTheme.colors.glyphWarn else LookoutTheme.colors.usage)),
            window,
            ::percent,
            ChartUnit.PERCENT,
            levels = listOf(ChartLevel(stringResource(R.string.metrics_volume_warn, percent(VolumeFill.WARN_PERCENT)), VolumeFill.WARN_PERCENT, dashed = false)),
            summary = listOfNotNull(sizes, trend).joinToString(" · "),
            ceiling = 100.0,
          )
        }
      }
      // One read for every claim: its notice is told once, under the first.
      read.Status(covered || i > 0)
    }
  }
}

/** What a chart says under it about its read. */
internal enum class MetricLine {
  /** Nothing: the chart is current, or the panel already says the store is down. */
  NONE,
  NO_CLUSTER,

  /** The first read failed: why, in place of the chart. */
  FAILED,

  /** The first read is on its way: [ChartReading] in place of the chart. */
  READING,

  /** A refresh failed under a chart already drawn: it may be old. */
  STALE,
}

/**
 * The line of a chart: while the store is [down] the panel tells it once for every chart; a
 * retry of a failed first read reads again, so it shows as reading.
 */
internal fun metricLine(answered: Boolean, failed: Boolean, noCluster: Boolean, refreshing: Boolean, down: Boolean): MetricLine =
  when {
    down -> MetricLine.NONE
    !answered && noCluster -> MetricLine.NO_CLUSTER
    !answered && failed && !refreshing -> MetricLine.FAILED
    !answered -> MetricLine.READING
    failed -> MetricLine.STALE
    else -> MetricLine.NONE
  }

/**
 * Why a chart whose [line] is that is not current, from the read's [error]: the failure in place
 * of a chart never drawn, dated by [readAt] over one drawn before; none while it reads, is
 * current, or the panel tells a store that is down. [store] names where the failure comes from.
 */
internal fun chartNotice(line: MetricLine, error: ReadFailure?, readAt: Long, store: Source?): Notice? =
  when (line) {
    MetricLine.FAILED -> error?.toNotice(Scope.SECTION, txt(R.string.metrics_not_read), store)
    MetricLine.STALE -> error?.toNotice(Scope.SECTION, txt(R.string.metrics_not_read), store)?.stale(Instant.ofEpochMilli(readAt))
    else -> null
  }

/** What one read of the metrics last answered, and the one line that tells its state ([metricLine]). */
private class MetricState<T : Any>(
  val answer: T?,
  private val error: ReadFailure?,
  val readAt: Long,
  private val noCluster: Boolean,
  private val refreshing: Boolean,
  private val down: Boolean,
  private val source: String,
  private val store: Source?,
  private val retry: () -> Unit,
) {
  /** When what is drawn was read; null before the first answer. */
  val readTime: Instant?
    get() = readAt.takeIf { it > 0 }?.let(Instant::ofEpochMilli)

  /** Whether the last read failed. */
  val failed: Boolean
    get() = error != null

  /** A chart with nothing to draw while the panel already says why. */
  val hidden: Boolean
    get() = answer == null && down

  private val line: MetricLine
    get() = metricLine(answer != null, error != null, noCluster, refreshing, down)

  /** Why the chart is not current: in place of its chart, or over it when it was drawn before. */
  val notice: Notice?
    get() = chartNotice(line, error, readAt, store)

  /** Reading, or why the metrics cannot be reached; once [answer] is there, only that it may be old. [covered]: the panel tells why. */
  @Composable
  fun Status(covered: Boolean = false) {
    val notice = notice
    when {
      line == MetricLine.READING -> ChartReading(stringResource(R.string.metrics_reading, source))
      line == MetricLine.NO_CLUSTER -> NoticeView(Notice(Cause.INFO, txt(R.string.load_no_cluster), scope = Scope.ROW), CHART_LINE)
      notice == null -> Unit
      // Drawn, and the panel's notice dates it: nothing more here. A chart with nothing to draw leaves when covered.
      covered -> Unit
      // A chart's own Retry reads it again; the rest are the panel's (where the credentials or the access are mended).
      else -> NoticeView(notice, CHART_LINE, fixes = LocalPanelFixes.current + (Fix.RETRY to retry), now = rememberNow())
    }
  }
}

/**
 * [fetch] kept as a read of its own under [key], asked of the metrics store in use. The store
 * and what it is asked with are part of the key: another store, tenant or cluster is another read. Every
 * read of a store goes through its [StoreCircuit], so one that finds the store down spares the
 * others their wait.
 */
@Composable
private fun <T : Any> rememberMetric(key: String, seen: String? = null, fetch: suspend (Prom) -> T): MetricState<T> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val store = rememberMetricsStore()
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  val name = store?.kind?.title ?: stringResource(R.string.metrics_source_generic)
  val noMetrics = stringResource(R.string.metrics_none)
  val poll = LocalWindowPoll.current
  val read =
    // A chart whose series the store was found not to have keeps its read, polled slowly ([seriesPoll]).
    rememberRead("metrics|${store?.let(StoreCircuit::key)}|$key|$poll", { seriesPoll(seen?.let(seriesMemory::state), poll) }) {
      val client = kube()
      val active = cluster?.let { app.integrations.of(it, client) }?.metricsStore() ?: error(noMetrics)
      app.integrations.metricsCircuit.call(StoreCircuit.key(active)) { fetch(Prom(client, active)) }
    }
  // A window a person picked is read now if it is not current, and the page waits for it.
  val picked = LocalWindowPicked.current
  LaunchedEffect(read) { if (picked) read?.ask() }
  val panel = LocalPanelReads.current
  if (panel != null && read != null) {
    DisposableEffect(panel, read) {
      panel.reads += read
      onDispose { panel.reads -= read }
    }
  }
  val loaded = read?.collectOnPage()?.value
  return MetricState(loaded?.value, loaded?.error, loaded?.fetchedAt ?: 0, read == null, loaded?.refreshing == true, LocalStoreDown.current, name, store?.let { Source(StoreCircuit.key(it), raw(name)) }) { read?.refresh(Priority.USER) }
}

/**
 * One chart of a panel, on a read of its own: a chart that fails or lags holds no other back.
 * Its card is there from the first frame, the room of its chart holding what it reads with a
 * small spinner ([ChartReading]) or why its query failed, so a slow backend shows as a chart
 * on its way rather than a blank page. [chart] draws what [fetch] answered; a
 * refresh that fails later leaves it drawn and says it may be old. A store that does not
 * answer at all is told once by the panel, and the card leaves until it does.
 */
@Composable
internal fun <T : Any> MetricRead(
  key: String,
  title: String,
  fetch: suspend (Prom) -> T,
  value: (T, Instant?) -> String?,
  valueAt: ((T, Instant) -> String?)? = null,
  optional: String? = null,
  empty: (T) -> Boolean = { false },
  chart: @Composable ColumnScope.(T) -> Unit,
) {
  val seen = optional?.let { rememberSeriesKey(it) }
  val known = seen?.let(seriesMemory::state)
  val read = rememberMetric(key, seen, fetch)
  val covered = toldByPanel(key, read.notice)
  if (seen != null) {
    val none = read.answer?.let(empty)
    LaunchedEffect(seen, none, read.readAt) { if (none != null) seriesMemory.saw(seen, present = !none, read.readAt) }
    if (optionalCard(known, read.answer != null, none == true, read.failed) == OptionalCard.HIDE) return
  }
  // Nothing to draw and the panel says why: the card leaves, as it does while the store is down.
  if (read.hidden || (covered && read.answer == null)) return
  // While a finger stands on a chart of the panel, the value is the one at that instant: "–" where the chart has no point near it.
  val at = panelCursor()
  ChartCard(title, read.answer?.let { answer -> if (at != null && valueAt != null) valueAt(answer, at) ?: "–" else value(answer, read.readTime) }) {
    read.answer?.let { CompositionLocalProvider(LocalChartReadAt provides read.readTime) { chart(it) } }
    read.Status(covered)
  }
}

/**
 * Gives the panel the [notice] of the chart [key], so a problem its charts share is told once,
 * and says whether the panel tells it for this chart: another chart has the same problem. That
 * is known here at once, before the panel draws its notice on the next frame.
 */
@Composable
private fun toldByPanel(key: String, notice: Notice?): Boolean {
  val panel = LocalPanelReads.current ?: return false
  DisposableEffect(panel, key, notice) {
    if (notice != null) panel.notices[key] = notice else panel.notices.remove(key)
    onDispose { panel.notices.remove(key) }
  }
  val problem = notice?.problem ?: return false
  return panel.notices.any { (k, n) -> k != key && n.problem == problem }
}

@Composable
private fun MetricsStatus(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 3,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(top = 8.dp),
  )
}

/** Where a chart's failure sits under its title. */
private val CHART_LINE = Modifier.padding(top = 8.dp)

/** A panel is one part of a page: it gives up sooner than a screen of its own would. */
internal const val PANEL_TIMEOUT = 8_000L

/** Whether a metrics store or metrics-server answers, so screens can offer their metrics tab. */
@Composable
fun hasMetrics(): Boolean = metricsSource() != MetricsSource.NONE
