package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.AlertmanagerModule
import casa.nerds.lookout.integrations.ModuleRead
import casa.nerds.lookout.ui.components.breakableKind
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import casa.nerds.lookout.integrations.AlertState
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.EndedAlerts
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertLinkKey
import casa.nerds.lookout.navigation.SilencesKey
import casa.nerds.lookout.ui.objects.LinkChip
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners

/** The alerts as Now reads them: Now, Machines and the pages that tell of alerts share one read. */
internal val ClusterData.alertsRead: Resource<ModuleRead>
  get() = moduleTrouble.getValue(IntegrationKind.ALERTMANAGER)

/** How many alerts of a group show before it is opened whole. */
private const val SHOWN = 3

/** The alert of a link that Alertmanager lists no more: its name when [link] has it, else its fingerprint, and the object it was about. */
@Composable
private fun GoneAlert(link: AlertLinkKey, navigate: (NavKey) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(link.name?.let { stringResource(R.string.alerts_link_over, it) } ?: stringResource(R.string.alerts_link_gone, link.fingerprint), style = MaterialTheme.typography.bodyMedium)
    link.about?.let { about -> LinkChip(Link(raw(about.kind.lowercase()), about.name, about)) { navigate(about) } }
  }
}

/** Opens on the alerts of the [first] state. With [wanted], what a link names, that alert opens once the list is read again; when it is not listed, a line says so. */
@Composable
fun AlertsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit, wanted: AlertLinkKey? = null, first: AlertState = AlertState.FIRING) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  // What needs the cluster is off on a read-only cluster, offline, or while its API server does not answer.
  val off = rememberActionsOff()
  val readOnly = off != null
  var state by rememberSaveable { mutableStateOf(first) }
  var severities by rememberSaveable { mutableStateOf(listOf<String>()) }
  var open by rememberSaveable { mutableStateOf(listOf<String>()) }
  var silencing by remember { mutableStateOf<AlertGroup?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  var looked by rememberSaveable { mutableStateOf(false) }
  var gone by rememberSaveable { mutableStateOf(false) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.alerts_title), stringResource(R.string.alerts_subtitle), onBack)
    WhenOn(IntegrationKind.ALERTMANAGER) {
      // The list kept from before may be older than the alert a notification just told about.
      LaunchedEffect(wanted) {
        if (wanted == null || looked) return@LaunchedEffect
        data.refresh(data.alertsRead)
        val read = data.alertsRead.state.value
        looked = true
        when {
          read.value?.of(AlertmanagerModule)?.second.orEmpty().any { it.fingerprint == wanted.fingerprint } -> navigate(AlertKey(wanted.fingerprint))
          // A read that failed tells nothing about the alert: the list shows the failure.
          read.error == null && read.value != null -> gone = true
        }
      }
      val list by data.alertsRead.collectOnPage()
      val rules by data.alertRules.collectOnPage()
      val blind = rules.value
      Column(Modifier.fillMaxSize()) {
        if (blind != null && list.value == null) AlertRulesCard(blind, navigate, Modifier.padding(16.dp))
        Box(Modifier.weight(1f)) {
          LoadContent(data.alertsRead, navigate) { read ->
            val (am, alerts) = read.of(AlertmanagerModule)
            val counts = remember(alerts) { AlertGroups.counts(alerts) }
            // Without a store that remembers them, or while it does not answer, the page is as without this read.
            val past by data.endedAlerts.collectOnPage()
            val ended = remember(past.value, alerts) { EndedAlerts.over(past.value.orEmpty(), alerts) }
            val inState = remember(alerts, ended, state) { AlertGroups.filter(alerts + ended, state, emptySet()) }
            val present = remember(inState) { AlertGroups.severities(inState) }
            // A severity no alert carries any more is no filter.
            val chosen = severities.filter { it in present }.toSet()
            val groups = remember(inState, chosen) { AlertGroups.group(AlertGroups.filter(inState, state, chosen)) }
            val now = Instant.now()
            Column {
              Text(am.service.toString(), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
              LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                item { FilterChip(selected = state == AlertState.FIRING, onClick = { state = AlertState.FIRING }, label = { Text(stringResource(R.string.alerts_firing, counts[AlertState.FIRING] ?: 0)) }, modifier = Modifier.heightIn(min = 48.dp)) }
                item { FilterChip(selected = state == AlertState.SILENCED, onClick = { state = AlertState.SILENCED }, label = { Text(stringResource(R.string.alerts_silenced, counts[AlertState.SILENCED] ?: 0)) }, modifier = Modifier.heightIn(min = 48.dp)) }
                if (ended.isNotEmpty() || state == AlertState.ENDED) {
                  item { FilterChip(selected = state == AlertState.ENDED, onClick = { state = AlertState.ENDED }, label = { Text(stringResource(R.string.alerts_ended, ended.size)) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                // Shown while an alert is inhibited, and while chosen, so it can be left.
                val inhibited = counts[AlertState.INHIBITED] ?: 0
                if (inhibited > 0 || state == AlertState.INHIBITED) {
                  item { FilterChip(selected = state == AlertState.INHIBITED, onClick = { state = AlertState.INHIBITED }, label = { Text(stringResource(R.string.alerts_inhibited, inhibited)) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                val byDesign = counts[AlertState.BY_DESIGN] ?: 0
                if (byDesign > 0 || state == AlertState.BY_DESIGN) {
                  item { FilterChip(selected = state == AlertState.BY_DESIGN, onClick = { state = AlertState.BY_DESIGN }, label = { Text(stringResource(R.string.alerts_by_design, byDesign)) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                val elsewhere = counts[AlertState.ELSEWHERE] ?: 0
                if (elsewhere > 0 || state == AlertState.ELSEWHERE) {
                  item { FilterChip(selected = state == AlertState.ELSEWHERE, onClick = { state = AlertState.ELSEWHERE }, label = { Text(stringResource(R.string.alerts_elsewhere, elsewhere)) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                items(present) { severity ->
                  FilterChip(
                    selected = severity in chosen,
                    onClick = { severities = if (severity in chosen) severities - severity else severities + severity },
                    label = { Text("$severity ${inState.count { AlertGroups.severityOf(it) == severity }}") },
                    leadingIcon = severityHealth(severity)?.let { h -> { HealthGlyph(h, size = 10.dp, describe = false) } },
                    modifier = Modifier.heightIn(min = 48.dp),
                  )
                }
              }
              LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (blind != null) item(key = "blind") { AlertRulesCard(blind, navigate) }
                if (gone && wanted != null) item(key = "gone") { GoneAlert(wanted, navigate) }
                if (state == AlertState.ENDED) item(key = "ended") { Text(stringResource(R.string.alerts_ended_what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (state == AlertState.INHIBITED) item(key = "inhibited") { Text(stringResource(R.string.alerts_inhibited_what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (state == AlertState.BY_DESIGN) item(key = "by-design") { Text(stringResource(R.string.alerts_by_design_what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (state == AlertState.ELSEWHERE) item(key = "elsewhere") { Text(stringResource(R.string.alerts_elsewhere_what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (groups.isEmpty() && (blind == null || state != AlertState.FIRING)) item(key = "none") { EmptyNote(stringResource(R.string.alerts_none)) }
                items(groups, key = { it.name }) { group ->
                  GroupCard(
                    group,
                    now,
                    whole = group.name in open,
                    onWhole = { open = if (group.name in open) open - group.name else open + group.name },
                    // A silenced group has its silences on each alert's page; an inhibited one is quiet already.
                    onSilence = if (state == AlertState.FIRING) ({ silencing = group }) else null,
                    canSilence = !readOnly,
                    note = { a -> if (a.ended != null) EndedAlerts.apart(a, group) else a.elsewhere?.let { stringResource(R.string.alerts_of_cluster, it) } ?: inhibitedBy(a, alerts) },
                    onOpen = { navigate(AlertKey(it.fingerprint)) },
                  )
                }
              }
            }
            silencing?.let { group ->
              // Every write goes through the cluster's data layer, which refuses it on a read-only cluster.
              SilenceAlertsSheet(group.alerts, alerts, am.service.toString(), data.silences::write) { message ->
                silencing = null
                if (message != null) {
                  notice = message
                  scope.launch { data.refresh(data.alertsRead, data.silences.all) }
                }
              }
            }
          }
        }
        ActionBar(listOf(PageAction(stringResource(R.string.silences_title), ActionRole.READ) { navigate(SilencesKey) }), reason = off?.reason(), notice = notice?.let { ActionNotices.done(raw(it)) })
      }
    }
  }
}

/** "Inhibited by" and the alerts that hold [alert] back, as far as Alertmanager still lists them; null when it names none. */
@Composable
private fun inhibitedBy(alert: AmAlert, alerts: List<AmAlert>): String? {
  if (!alert.inhibited) return null
  val by = remember(alert, alerts) { AlertGroups.inhibitors(alert, alerts) }
  val first = by.firstOrNull() ?: return null
  val name = listOfNotNull(first.name, first.target).joinToString(" · ")
  return if (by.size == 1) stringResource(R.string.alerts_inhibited_by, name) else stringResource(R.string.alerts_inhibited_by_more, name, by.size - 1)
}

/** The glyph of a severity: critical, page and error fail, a warning warns; the others only inform and have none. */
fun severityHealth(severity: String?): Health? =
  when (AlertGroups.rank(severity ?: AlertGroups.NO_SEVERITY)) {
    0, 1 -> Health.FAIL
    2 -> Health.WARN
    else -> null
  }

@Composable
private fun GroupCard(group: AlertGroup, now: Instant, whole: Boolean, onWhole: () -> Unit, onSilence: (() -> Unit)?, canSilence: Boolean, note: @Composable (AmAlert) -> String?, onOpen: (AmAlert) -> Unit) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(vertical = 12.dp)) {
      Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        severityHealth(group.worst)?.let { HealthGlyph(it, size = 14.dp) }
        Column(Modifier.weight(1f)) {
          Text(breakableKind(group.name), style = MaterialTheme.typography.titleMedium)
          val severities = group.severities.joinToString(", ") { (severity, count) -> if (group.severities.size == 1) severity else "$count $severity" }
          Text(
            // The only alert of a group is the row under it.
            if (group.alerts.size == 1) severities else pluralStringResource(R.plurals.alerts_count, group.alerts.size, group.alerts.size) + " · " + severities,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (onSilence != null) TextButton(onClick = onSilence, enabled = canSilence, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.alerts_silence)) }
      }
      (if (whole) group.alerts else group.alerts.take(SHOWN)).forEach { a ->
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        AlertRow(a, now, note(a)) { onOpen(a) }
      }
      if (group.alerts.size > SHOWN) {
        TextButton(onClick = onWhole, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
          Text(if (whole) stringResource(R.string.alerts_show_fewer) else stringResource(R.string.alerts_show_all, group.alerts.size))
        }
      }
    }
  }
}

/** One alert in a list: what it names, its summary, a [note] about it, and since when it fires; of one that is over, when it fired and since when it does not. */
@Composable
fun AlertRow(a: AmAlert, now: Instant, note: String? = null, onClick: () -> Unit) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      a.target?.let { Text(listOfNotNull(it, a.targetNamespace).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
      Text(EndedAlerts.span(a, now)?.text() ?: a.summary ?: stringResource(R.string.alerts_no_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
      note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
    Text(ago(a.ended?.at ?: a.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
  }
}
