package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * CPU and memory over a chosen window (1 h by default) for [cpuQuery] and [memoryQuery], from the metrics integration.
 * One status line comes first, from the first frame: reading, or why metrics cannot be reached,
 * so a slow or overloaded backend never shows as a spinner in the middle of a page.
 */
@Composable
fun MetricsPanel(key: String, cpuQuery: String, memoryQuery: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val source = app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS)
  var window by rememberSaveable { mutableStateOf(MetricWindow.HOUR) }
  val metrics =
    rememberRead("metrics|$key|${window.name}|$cpuQuery|$memoryQuery") {
      val client = kube()
      app.integrations.ready(client)
      val active = app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS) ?: error("No metrics found, or they are turned off")
      val prom = Prom(client, active)
      // Both queries at once, each with a panel's patience.
      coroutineScope {
        val cpu = async { prom.range(window.stretch(cpuQuery), window.duration, timeoutMs = PANEL_TIMEOUT).firstOrNull()?.points.orEmpty() }
        val memory = async { prom.range(window.stretch(memoryQuery), window.duration, timeoutMs = PANEL_TIMEOUT).firstOrNull()?.points.orEmpty() }
        cpu.await() to memory.await()
      }
    }
  val loaded = metrics?.state?.collectAsStateWithLifecycle()?.value
  val name = source?.kind?.title ?: "metrics"
  Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // The window is a choice about the charts, so it stays with them.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      MetricWindow.entries.forEach { w -> FilterChip(selected = w == window, onClick = { window = w }, label = { Text(w.label) }) }
    }
    val value = loaded?.value
    val error = loaded?.error ?: if (metrics == null) stringResource(R.string.load_no_cluster) else null
    when {
      value == null && error != null -> MetricsStatus(stringResource(R.string.metrics_unreachable, error), problem = true)
      value == null -> MetricsStatus(stringResource(R.string.metrics_reading, name), problem = false)
      else -> {
        MetricChart("CPU", value.first, window.label, ::cores)
        MetricChart("Memory", value.second, window.label, ::bytes)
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
