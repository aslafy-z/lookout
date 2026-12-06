package casa.nerds.lookout.ui.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsScreen(onOpenSettings: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val viewModel: EventsViewModel = viewModel { EventsViewModel(app) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val filters by viewModel.filters.collectAsStateWithLifecycle()
  val pulling by viewModel.pulling.collectAsStateWithLifecycle()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
      Text(stringResource(R.string.tab_events), style = MaterialTheme.typography.headlineMedium)
      Text(subtitle(state), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Toggle(filters.warningsOnly, viewModel::toggleWarnings, R.string.events_warnings)
      Toggle(filters.foldRepeats, viewModel::toggleFold, R.string.events_fold)
    }
    when (val s = state) {
      EventsUiState.NoCluster -> Message(stringResource(R.string.events_no_cluster), stringResource(R.string.events_open_fleet), onOpenSettings)
      is EventsUiState.Loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { CircularProgressIndicator() }
      is EventsUiState.Failed -> Message(stringResource(R.string.events_failed, s.message), null, null)
      is EventsUiState.Live ->
        PullToRefreshBox(isRefreshing = pulling, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize()) {
          if (s.rows.isEmpty()) Message(stringResource(if (filters.warningsOnly) R.string.events_none_warning else R.string.events_none), null, null)
          else EventList(s, navigate)
        }
    }
  }
}

@Composable
private fun Toggle(selected: Boolean, onClick: () -> Unit, label: Int) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(stringResource(label)) },
    leadingIcon = if (selected) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
  )
}

@Composable
private fun subtitle(state: EventsUiState): String =
  when (state) {
    EventsUiState.NoCluster -> stringResource(R.string.events_state_no_cluster)
    is EventsUiState.Loading -> stringResource(R.string.events_state_loading, state.cluster)
    is EventsUiState.Failed -> stringResource(R.string.events_state_failed, state.cluster)
    is EventsUiState.Live ->
      stringResource(
        R.string.events_state_live,
        state.cluster,
        pluralStringResource(R.plurals.events_count, state.total, state.total),
        when {
          // Saved events carry their time, so they cannot pass for the current ones.
          state.stale && state.asOf != null ->
            stringResource(R.string.events_as_of, java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(state.asOf).atZone(java.time.ZoneId.systemDefault())))
          state.stale -> stringResource(R.string.events_updating)
          state.connected -> stringResource(R.string.events_live)
          else -> stringResource(R.string.events_reconnecting)
        },
      )
  }

@Composable
private fun EventList(state: EventsUiState.Live, navigate: (NavKey) -> Unit) {
  val now = Instant.now()
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    if (state.problem != null) {
      item { Text(state.problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp)) }
    }
    items(state.rows, key = { it.key }) { row -> EventCard(row, now, navigate) }
  }
}

@Composable
private fun EventCard(row: EventRow, now: Instant, navigate: (NavKey) -> Unit) {
  // The object the event is about opens on tap; Nodes and Namespaces have no namespace.
  val target =
    row.objectName?.let { name ->
      val kind = row.objectKind ?: return@let null
      ObjectKey(kind, row.namespace.takeUnless { kind in CLUSTER_SCOPED }, name)
    }
  Surface(
    onClick = { target?.let(navigate) },
    enabled = target != null,
    color = if (row.isWarning) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      if (row.isWarning) HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp), size = 14.dp) else Spacer(Modifier.width(14.dp))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(row.reason, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
          Text(ago(row.lastSeen, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
        }
        if (row.objectName != null) {
          Text(
            "${row.objectKind?.lowercase() ?: "object"}/${row.objectName}",
            fontFamily = Mono,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
          )
        }
        if (row.message.isNotEmpty()) {
          Text(row.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          if (row.occurrences > 1) {
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
              Text("×${row.occurrences}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
          }
          row.namespace?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = LookoutTheme.colors.textTertiary) }
        }
      }
    }
  }
}

private val CLUSTER_SCOPED = setOf("Node", "Namespace", "PersistentVolume", "StorageClass", "ClusterRole", "ClusterRoleBinding", "CustomResourceDefinition")

@Composable
private fun Message(text: String, action: String?, onAction: (() -> Unit)?) {
  Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
  }
}
