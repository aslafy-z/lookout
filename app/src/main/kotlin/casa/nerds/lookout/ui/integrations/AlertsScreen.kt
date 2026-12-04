package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.rememberLoad
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

@Composable
fun AlertsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm =
    rememberLoad("alerts") {
      val (_, client) = app.currentKube() ?: error("No cluster selected")
      app.integrations.ready(client)
      val am = app.integrations.active(IntegrationKind.ALERTMANAGER) ?: error("No Alertmanager found, or it is turned off")
      am to Integrations.alerts(client, am)
    }
  var silenced by rememberSaveable { mutableStateOf(false) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.alerts_title), stringResource(R.string.alerts_subtitle), onBack)
    LoadContent(vm) { (am, alerts) ->
      val firing = alerts.filter { !it.silenced }
      val muted = alerts.filter { it.silenced }
      Column {
        Text(am.service.toString(), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp)) {
          SegmentedButton(selected = !silenced, onClick = { silenced = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.alerts_firing, firing.size)) }
          SegmentedButton(selected = silenced, onClick = { silenced = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.alerts_silenced, muted.size)) }
        }
        val shown = (if (silenced) muted else firing).sortedWith(compareBy<AmAlert> { severityRank(it.severity) }.thenBy { it.name })
        val now = Instant.now()
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (shown.isEmpty()) item { Text(stringResource(R.string.alerts_none), color = MaterialTheme.colorScheme.onSurfaceVariant) }
          items(shown, key = { it.fingerprint + it.name }) { a -> AlertCard(a, now, navigate) }
          item { Text(stringResource(R.string.alerts_never_pages), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
        }
      }
    }
  }
}

private fun severityRank(s: String?) = when (s) { "critical" -> 0; "warning" -> 1; else -> 2 }

@Composable
private fun AlertCard(a: AmAlert, now: Instant, navigate: (NavKey) -> Unit) {
  val pod = a.labels["pod"]
  val ns = a.labels["namespace"]
  val target = if (pod != null && ns != null) ObjectKey("Pod", ns, pod) else a.labels["node"]?.let { ObjectKey("Node", null, it) }
  Surface(
    onClick = { target?.let(navigate) },
    enabled = target != null,
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthGlyph(if (a.severity == "critical") Health.FAIL else Health.WARN, size = 14.dp)
        Text(a.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(ago(a.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
      }
      a.target?.let { Text(listOfNotNull(it, ns).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
      a.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4) }
    }
  }
}
