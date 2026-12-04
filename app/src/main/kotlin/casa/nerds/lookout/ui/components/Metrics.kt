package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.ui.theme.Mono

/** CPU and memory over the last hour for [cpuQuery] and [memoryQuery], from the metrics integration. */
@Composable
fun MetricsPanel(key: String, cpuQuery: String, memoryQuery: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm =
    rememberLoad("metrics-$key") {
      val client = (app.currentKube() ?: error("No cluster selected")).second
      app.integrations.ready(client)
      val source = app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS) ?: error("No metrics found, or they are turned off")
      val prom = Prom(client, source)
      Triple(source.service.toString(), prom.range(cpuQuery).firstOrNull()?.points.orEmpty(), prom.range(memoryQuery).firstOrNull()?.points.orEmpty())
    }
  LoadContent(vm) { (source, cpu, memory) ->
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      MetricChart("CPU", cpu, ::cores)
      MetricChart("Memory", memory, ::bytes)
      Text(source, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** Whether a metrics integration is found and on, so screens can offer their metrics tab. */
@Composable
fun hasMetrics(): Boolean {
  val app = LocalContext.current.applicationContext as LookoutApplication
  return app.integrations.active(IntegrationKind.VICTORIA_METRICS, IntegrationKind.PROMETHEUS) != null
}
