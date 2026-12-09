package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.NodeUsages
import casa.nerds.lookout.kube.PodMetricsList
import casa.nerds.lookout.kube.PodResources
import casa.nerds.lookout.kube.ResourceLevels
import casa.nerds.lookout.kube.Top
import casa.nerds.lookout.ui.theme.Mono
import androidx.compose.runtime.getValue

/** Where the metrics of a page come from: a metrics store draws charts over time, metrics-server alone gives usage now. */
enum class MetricsSource {
  STORE,
  SERVER,
  NONE,
}

/** The metrics store in use, followed as integrations are found, switched or given another tenant. */
@Composable
internal fun rememberMetricsStore(): Integration? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  return remember(found, disabled) { app.integrations.metricsStore() }
}

/** A metrics store when one is found and on, else metrics-server when the cluster serves it. */
@Composable
fun metricsSource(): MetricsSource {
  val app = LocalContext.current.applicationContext as LookoutApplication
  if (rememberMetricsStore() != null) return MetricsSource.STORE
  return if (hasMetricsServer()) MetricsSource.SERVER else MetricsSource.NONE
}

/** Whether the cluster serves metrics-server, which tells what a node or a pod uses now. */
@Composable
fun hasMetricsServer(): Boolean {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return false
  val catalog by app.data(cluster).catalog.collectOnPage()
  return catalog.value?.kinds?.any { it.type.group == METRICS_GROUP } == true
}

/**
 * What each machine uses now ([casa.nerds.lookout.data.ClusterData.nodeUsage]), the read the
 * Machines list shares: one query for all nodes, never one per node.
 */
@Composable
fun rememberNodeUsage(): Loaded<NodeUsages>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  return app.data(cluster).nodeUsage.collectOnPage().value
}

/** CPU and memory [node] uses now in [usage], against what it can give to pods, and where they were read. */
@Composable
fun NodeTop(node: String, usage: Loaded<NodeUsages>?, modifier: Modifier = PANEL_PADDING) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val nodes = cluster?.let { app.data(it).nodes.collectOnPage().value.value }
  val allocatable = nodes?.firstOrNull { it.metadata.name == node }?.status?.allocatable.orEmpty()
  val read = usage?.value
  val now = read?.byNode?.get(node)
  val source = read?.sourceOf?.get(node) ?: METRICS_SERVER
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (now != null) {
      UsageCard(stringResource(R.string.metrics_cpu), now.cpuCores, allocatable["cpu"]?.let(NodeUsageParse::cores), coresFormat())
      UsageCard(stringResource(R.string.metrics_memory), now.memoryBytes, allocatable["memory"]?.let(NodeUsageParse::bytes), ::bytes)
    }
    val failure = usage?.error
    when {
      failure != null -> FailedPart(failure, other = R.string.metrics_unreachable, onRetry = { app.clusters.selected.value?.let { app.data(it).nodeUsage.refresh(Priority.USER) } })
      usage == null -> FailedPart(stringResource(R.string.metrics_unreachable, stringResource(R.string.load_no_cluster)), tone = FailureTone.FAILING)
      now != null -> SourceLine(stringResource(R.string.top_source, source))
      read == null -> Reading(stringResource(R.string.metrics_reading_now), style = MaterialTheme.typography.labelSmall)
      else -> SourceLine(stringResource(R.string.top_node_unread))
    }
  }
}

/** CPU and memory [pods] of [namespace] use now, together against their requests and limits, then each pod. */
@Composable
internal fun PodsTop(namespace: String, pods: List<KubePod>) {
  val names = pods.map { it.metadata.name }
  val cpuLevels = PodResources.cpu(pods)
  val memoryLevels = PodResources.memory(pods)
  val read = rememberRead("top|pods|$namespace") { kube().get("/apis/metrics.k8s.io/v1beta1/namespaces/$namespace/pods", PodMetricsList.serializer()) }
  TopPanel(read) { list ->
    val each = Top.pods(list, names)
    val cores = coresFormat()
    LevelCard(stringResource(R.string.metrics_cpu), Top.sum(each.map { it.second.cpuCores }), cpuLevels, coresFormat())
    LevelCard(stringResource(R.string.metrics_memory), Top.sum(each.map { it.second.memoryBytes }), memoryLevels, ::bytes)
    if (each.size > 1) {
      ChartCard(stringResource(R.string.top_pods)) {
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          each.forEach { (name, usage) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
              Selectable(Modifier.weight(1f)) { Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
              Selectable { Text(listOfNotNull(usage.cpuCores?.let(cores), usage.memoryBytes?.let(::bytes)).joinToString(" · "), style = MaterialTheme.typography.bodySmall) }
            }
          }
        }
      }
    }
  }
}

/** The cards of [read] once it answered, then where they come from or why they cannot be read. */
@Composable
private fun <T> TopPanel(read: casa.nerds.lookout.data.Resource<T>?, modifier: Modifier = PANEL_PADDING, cards: @Composable (T) -> Unit) {
  val loaded = read?.collectOnPage()?.value
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    loaded?.value?.let { cards(it) }
    val failure = loaded?.error
    when {
      failure != null -> FailedPart(failure, other = R.string.metrics_unreachable, onRetry = { read.refresh(Priority.USER) })
      read == null -> FailedPart(stringResource(R.string.metrics_unreachable, stringResource(R.string.load_no_cluster)), tone = FailureTone.FAILING)
      loaded?.value == null -> Reading(stringResource(R.string.metrics_reading, METRICS_SERVER), style = MaterialTheme.typography.labelSmall)
      else -> SourceLine(stringResource(R.string.top_source, METRICS_SERVER))
    }
  }
}

/** Where the numbers above come from, or why they cannot be read. */
@Composable
private fun SourceLine(text: String) {
  Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** [used] against [of], what the node can give: a bar and how much of it is used. */
@Composable
private fun UsageCard(title: String, used: Double?, of: Double?, format: (Double) -> String) {
  ChartCard(title, used?.let(format)) {
    if (used != null && of != null && of > 0) {
      ProgressBar({ (used / of).toFloat() }, Modifier.padding(top = 8.dp), warnFrom = USAGE_WARN)
      Text(stringResource(R.string.top_of_allocatable, format(of), (used / of * 100).toInt()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
  }
}

/** [used] against the pods' limit (or their request without one): a bar, then the request and the limit. */
@Composable
private fun LevelCard(title: String, used: Double?, levels: ResourceLevels, format: (Double) -> String) {
  ChartCard(title, used?.let(format)) {
    val ceiling = levels.limit ?: levels.request
    if (used != null && ceiling != null && ceiling > 0) ProgressBar({ (used / ceiling).toFloat() }, Modifier.padding(top = 8.dp), warnFrom = USAGE_WARN)
    val request = levels.request?.let { stringResource(R.string.metrics_requests, format(it)) } ?: stringResource(R.string.metrics_no_request)
    val limit =
      when {
        levels.limit != null -> stringResource(R.string.metrics_limit, format(levels.limit))
        levels.unbounded < levels.containers -> stringResource(R.string.metrics_no_limit_some, levels.unbounded, levels.containers)
        else -> stringResource(R.string.metrics_no_limit)
      }
    Text("$request · $limit", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
  }
}

/** The room around a panel that fills a tab; one inside a padded list brings its own modifier. */
private val PANEL_PADDING = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)

private const val METRICS_GROUP = "metrics.k8s.io"
private const val METRICS_SERVER = NodeUsageParse.METRICS_SERVER
