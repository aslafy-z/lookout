package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.ui.theme.Mono

/**
 * CPU and memory over the last hour for [cpuQuery] and [memoryQuery], from the metrics integration.
 * One status line comes first, from the first frame: reading, or why metrics cannot be reached,
 * so a slow or overloaded backend never shows as a spinner in the middle of a page.
 */
@Composable
fun MetricsPanel(key: String, cpuQuery: String, memoryQuery: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val source = app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS)
  val metrics =
    rememberRead("metrics|$key|$cpuQuery|$memoryQuery") {
      val client = kube()
      app.integrations.ready(client)
      val active = app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS) ?: error("No metrics found, or they are turned off")
      val prom = Prom(client, active)
      // Both queries at once, each with a panel's patience.
      coroutineScope {
        val cpu = async { prom.range(cpuQuery, timeoutMs = PANEL_TIMEOUT).firstOrNull()?.points.orEmpty() }
        val memory = async { prom.range(memoryQuery, timeoutMs = PANEL_TIMEOUT).firstOrNull()?.points.orEmpty() }
        cpu.await() to memory.await()
      }
    }
  val loaded = metrics?.state?.collectAsStateWithLifecycle()?.value
  val name = source?.kind?.title ?: "metrics"
  Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val value = loaded?.value
    val error = loaded?.error ?: if (metrics == null) stringResource(R.string.load_no_cluster) else null
    when {
      value == null && error != null -> MetricsStatus(stringResource(R.string.metrics_unreachable, error), problem = true)
      value == null -> MetricsStatus(stringResource(R.string.metrics_reading, name), problem = false)
      else -> {
        MetricChart("CPU", value.first, ::cores)
        MetricChart("Memory", value.second, ::bytes)
        // A failed refresh keeps the charts and says why they may be old.
        if (error != null) MetricsStatus(stringResource(R.string.metrics_stale, error), problem = true)
        source?.service?.let { Text(it.toString(), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
  }
}

@Composable
private fun MetricsStatus(text: String, problem: Boolean) {
  Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = if (problem) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 3,
    overflow = TextOverflow.Ellipsis,
  )
}

/** A panel is one part of a page: it gives up sooner than a screen of its own would. */
private const val PANEL_TIMEOUT = 8_000L

/** Whether a metrics integration is found and on, so screens can offer their metrics tab. */
@Composable
fun hasMetrics(): Boolean {
  val app = LocalContext.current.applicationContext as LookoutApplication
  return app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS) != null
}
