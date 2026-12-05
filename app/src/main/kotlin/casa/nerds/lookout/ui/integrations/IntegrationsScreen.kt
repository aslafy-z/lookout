package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

@Composable
fun IntegrationsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  val problem by app.integrations.problem.collectAsStateWithLifecycle()
  val cluster by app.clusters.selected.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.integrations_title), cluster?.let { stringResource(R.string.integrations_subtitle, it.context) }, onBack) {
      TextButton(onClick = { scope.launch { runCatching { app.currentData()?.call(Priority.USER) { app.integrations.discover(it) } } } }) { Text(stringResource(R.string.integrations_rescan)) }
    }
    problem?.let { Text(stringResource(R.string.integrations_problem, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp)) }
    val list = found
    if (list == null) {
      if (problem != null) return@Column
      CircularProgressIndicator(Modifier.padding(24.dp))
      return@Column
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (list.isEmpty()) item { Text(stringResource(R.string.integrations_none), color = MaterialTheme.colorScheme.onSurfaceVariant) }
      list.groupBy { it.kind.section }.forEach { (section, items) ->
        item(key = "s-$section") { Text(section, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
        items(items, key = { it.id }) { integration ->
          // Only integrations with a screen of their own open; the rest are found and switched only.
          val screen =
            when (integration.kind) {
              IntegrationKind.ALERTMANAGER, IntegrationKind.VMALERT -> AlertsKey
              IntegrationKind.ARGO_CD -> ArgoAppsKey
              IntegrationKind.ROOK_CEPH -> CephKey
              IntegrationKind.TALOS -> TalosKey
              else -> null
            }
          Row1(integration, enabled = integration.id !in disabled, onToggle = { app.integrations.setEnabled(integration, it) }, onOpen = screen?.let { { navigate(it) } })
        }
      }
      item { Text(stringResource(R.string.integrations_generic), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
    }
  }
}

@Composable
private fun Row1(integration: Integration, enabled: Boolean, onToggle: (Boolean) -> Unit, onOpen: (() -> Unit)?) {
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(integration.kind.title, style = MaterialTheme.typography.titleMedium)
        Text(integration.service?.toString() ?: integration.detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      }
      Switch(checked = enabled, onCheckedChange = onToggle)
    }
  }
}
