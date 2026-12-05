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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.AlertGroup
import casa.nerds.lookout.integrations.AlertGroups
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Silences
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.launch

/** How many alerts of a group show before it is opened whole. */
private const val SHOWN = 3

@Composable
fun AlertsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  val readOnly = cluster.key in app.clusters.readOnly.collectAsStateWithLifecycle().value
  var silenced by rememberSaveable { mutableStateOf(false) }
  var severities by rememberSaveable { mutableStateOf(listOf<String>()) }
  var open by rememberSaveable { mutableStateOf(listOf<String>()) }
  var silencing by remember { mutableStateOf<AlertGroup?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.alerts_title), stringResource(R.string.alerts_subtitle), onBack)
    WhenOn(IntegrationKind.ALERTMANAGER) {
      LoadContent(data.alerts) { (am, alerts) ->
        val inState = remember(alerts, silenced) { AlertGroups.filter(alerts, silenced, emptySet()) }
        val present = remember(inState) { AlertGroups.severities(inState) }
        // A severity no alert carries any more is no filter.
        val chosen = severities.filter { it in present }.toSet()
        val groups = remember(inState, chosen) { AlertGroups.group(AlertGroups.filter(inState, silenced, chosen)) }
        val now = Instant.now()
        Column {
          Text(am.service.toString(), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
          LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            item { FilterChip(selected = !silenced, onClick = { silenced = false }, label = { Text(stringResource(R.string.alerts_firing, alerts.count { !it.silenced })) }, modifier = Modifier.heightIn(min = 48.dp)) }
            item { FilterChip(selected = silenced, onClick = { silenced = true }, label = { Text(stringResource(R.string.alerts_silenced, alerts.count { it.silenced })) }, modifier = Modifier.heightIn(min = 48.dp)) }
            items(present) { severity ->
              FilterChip(
                selected = severity in chosen,
                onClick = { severities = if (severity in chosen) severities - severity else severities + severity },
                label = { Text("$severity ${inState.count { AlertGroups.severityOf(it) == severity }}") },
                modifier = Modifier.heightIn(min = 48.dp),
              )
            }
          }
          LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            notice?.let { item(key = "notice") { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) } }
            if (groups.isEmpty()) item(key = "none") { Text(stringResource(R.string.alerts_none), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(groups, key = { it.name }) { group ->
              GroupCard(
                group,
                now,
                whole = group.name in open,
                onWhole = { open = if (group.name in open) open - group.name else open + group.name },
                // A silenced group has its silences on each alert's page.
                onSilence = if (silenced) null else ({ silencing = group }),
                canSilence = !readOnly,
                onOpen = { navigate(AlertKey(it.fingerprint)) },
              )
            }
            item(key = "foot") {
              Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (readOnly) Text(stringResource(R.string.read_only_reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.alerts_never_pages), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
        silencing?.let { group ->
          // Every write goes through the cluster's data layer, which refuses it on a read-only cluster.
          SilenceSheet(Silences.commonLabels(group.alerts), alerts, am.service.toString(), cluster.context, data::alertWrite) { message ->
            silencing = null
            if (message != null) {
              notice = message
              scope.launch { data.refresh(data.alerts, data.silences) }
            }
          }
        }
      }
    }
  }
}

/** The glyph of a severity: critical, page and error fail, a warning warns, the others inform. */
fun severityHealth(severity: String?): Health =
  when (AlertGroups.rank(severity ?: AlertGroups.NO_SEVERITY)) {
    0, 1 -> Health.FAIL
    2 -> Health.WARN
    else -> Health.PENDING
  }

@Composable
private fun GroupCard(group: AlertGroup, now: Instant, whole: Boolean, onWhole: () -> Unit, onSilence: (() -> Unit)?, canSilence: Boolean, onOpen: (AmAlert) -> Unit) {
  Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(vertical = 12.dp)) {
      Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthGlyph(severityHealth(group.worst), size = 14.dp)
        Column(Modifier.weight(1f)) {
          Text(group.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            pluralStringResource(R.plurals.alerts_count, group.alerts.size, group.alerts.size) + " · " + group.severities.joinToString(", ") { (severity, count) -> if (group.severities.size == 1) severity else "$count $severity" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (onSilence != null) TextButton(onClick = onSilence, enabled = canSilence, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.alerts_silence)) }
      }
      (if (whole) group.alerts else group.alerts.take(SHOWN)).forEach { a ->
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        AlertRow(a, now) { onOpen(a) }
      }
      if (group.alerts.size > SHOWN) {
        TextButton(onClick = onWhole, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
          Text(if (whole) stringResource(R.string.alerts_show_fewer) else stringResource(R.string.alerts_show_all, group.alerts.size))
        }
      }
    }
  }
}

@Composable
private fun AlertRow(a: AmAlert, now: Instant, onClick: () -> Unit) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      a.target?.let { Text(listOfNotNull(it, a.targetNamespace).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
      Text(a.summary ?: stringResource(R.string.alerts_no_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    Text(ago(a.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
  }
}
