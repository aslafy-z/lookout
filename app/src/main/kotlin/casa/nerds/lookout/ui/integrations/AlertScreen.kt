package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.AlertmanagerModule
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.rememberLogsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.page.Copies
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.integrations.AlertGroups
import casa.nerds.lookout.integrations.AlertObjects
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmSilence
import casa.nerds.lookout.integrations.EndedAlerts
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.lasted
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.objects.LinkChip
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners

/** One alert: what it says, since when, the objects it names, what its rule measured, its silences, every label and annotation. */
@Composable
fun AlertScreen(key: AlertKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  // What needs the cluster is off on a read-only cluster, offline, or while its API server does not answer.
  val off = rememberActionsOff()
  val readOnly = off != null
  val logsOff = rememberLogsOff()
  val loaded by data.alertsRead.collectOnPage()
  val alerts = loaded.value?.of(AlertmanagerModule)?.second.orEmpty()
  val alertmanager = loaded.value?.of(AlertmanagerModule)?.first?.service?.toString().orEmpty()
  val past = if (EndedAlerts.isOne(key.fingerprint)) data.endedAlerts.collectOnPage().value else null
  val alert = (alerts + past?.value.orEmpty()).firstOrNull { it.fingerprint == key.fingerprint }?.let { rememberWorded(it) }
  var silencing by remember { mutableStateOf(false) }
  var expiring by remember { mutableStateOf<AmSilence?>(null) }
  var extending by remember { mutableStateOf<AmSilence?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val uri = LocalUriHandler.current
  val open: (String) -> Unit = { url ->
    try {
      uri.openUri(url)
    } catch (_: IllegalArgumentException) {
      // No app on this phone opens web addresses: they are in the copy menu of the header.
    }
  }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(alert?.name ?: stringResource(R.string.alert_title), null, onBack, titleIsData = alert != null) {
      if (alert != null) {
        // No Alertmanager knows the page of an alert that is over.
        val link = if (alert.ended == null) Links.text(LinkTarget.Alert(alert.fingerprint, alert.name, AlertObjects.keyOf(alert)?.let { LinkTarget.Object(it.kind, it.namespace, it.name, it.group) }), cluster.context) else null
        val summary = remember(alert, cluster.context) { AlertSummary.of(alert, cluster.context, link) }
        CopyMenu(
          alert.name,
          listOfNotNull(PageCopy(txt(R.string.copy_name), alert.name), link?.let { PageCopy(txt(R.string.copy_link), it) }, PageCopy(txt(R.string.copy_summary), summary.text())) + AlertTargets.addresses(alert),
        )
      }
    }
    WhenOn(IntegrationKind.ALERTMANAGER) {
      Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
          LoadContent(data.alertsRead, navigate) {
            if (alert == null && past != null && past.value == null && past.error == null) {
              Box(Modifier.padding(16.dp)) { Reading(stringResource(R.string.alerts_ended_reading)) }
            } else if (alert == null) {
              // Scrollable so the pull gesture can read again.
              LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) { item { Text(stringResource(R.string.alert_gone), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            } else {
              // Only an alert that names its machine by an address needs the list of nodes.
              val nodes = if (alert.machine != null) data.nodes.collectOnPage().value.value.orEmpty() else emptyList()
              AlertContent(alert, alerts, nodes, readOnly, navigate, open, onLonger = { extending = it }) { expiring = it }
            }
          }
        }
        if (alert != null) {
          val runbook = AlertTargets.runbook(alert)
          val source = AlertTargets.webUrl(alert.generatorURL)
          val pods = if (alert.targetLabel == "pod") data.pods.collectOnPage().value.value else null
          val logs = remember(alert, pods) { AlertTargets.log(alert, pods, Instant.now()) }
          ActionBar(
            listOfNotNull(
              logs?.let { PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = runbook == null, enabled = logsOff(it) == null) { navigate(it) } },
              runbook?.let { PageAction(stringResource(R.string.alert_runbook), ActionRole.READ, primary = true) { open(it) } },
              source?.let { PageAction(stringResource(R.string.alert_source), ActionRole.READ, menu = true) { open(it) } },
              if (alert.ended == null) PageAction(stringResource(R.string.alerts_silence), ActionRole.CHANGE, enabled = !readOnly) { silencing = true } else null,
            ),
            reason = off?.reason(),
            notice = notice?.let { ActionNotices.done(raw(it)) },
          )
        }
      }
    }
  }
  // Every write goes through the cluster's data layer, which refuses it on a read-only cluster.
  val done = { message: String? ->
    silencing = false
    expiring = null
    extending = null
    if (message != null) {
      notice = message
      scope.launch { data.refresh(data.alertsRead, data.silences.all) }
    }
  }
  if (silencing && alert != null) SilenceAlertsSheet(listOf(alert), alerts, alertmanager, data.silences::write, done)
  extending?.let { LongerSilenceSheet(it, alertmanager, data.silences::write, done) }
  expiring?.let { ExpireSilenceSheet(it, alertmanager, data.silences::write, done) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlertContent(alert: AmAlert, alerts: List<AmAlert>, nodes: List<KubeNode>, readOnly: Boolean, navigate: (NavKey) -> Unit, open: (String) -> Unit, onLonger: (AmSilence) -> Unit, onExpire: (AmSilence) -> Unit) {
  val now = Instant.now()
  val objects = remember(alert, nodes) { AlertTargets.objects(alert, nodes) }
  val summary = alert.annotations["summary"]
  val description = AlertTargets.description(alert)
  val labels = remember(alert) { AlertTargets.labels(alert) }
  val annotations = remember(alert) { AlertTargets.annotations(alert) }
  val started = alert.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
  val expr = rememberAlertExpr(alert)
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    item(key = "state") {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusPill(AlertGroups.severityOf(alert), severityHealth(alert.severity))
        // The severity pill carries the glyph; firing is a state, told once in words.
        if (alert.firing) StatusPill(stringResource(R.string.alert_state_firing), null)
        if (alert.ended != null) StatusPill(stringResource(R.string.alert_state_ended), null)
        if (alert.silenced) StatusPill(stringResource(R.string.alert_state_silenced), Health.PENDING)
        alert.elsewhere?.let { StatusPill(stringResource(R.string.alerts_of_cluster, it), null) }
        if (alert.inhibited) StatusPill(stringResource(R.string.alert_state_inhibited), Health.PENDING)
      }
    }
    if (summary != null) item(key = "summary") { Selectable { Text(summary, style = MaterialTheme.typography.titleMedium) } }
    if (description != null) item(key = "description") { Selectable { Text(description, style = MaterialTheme.typography.bodyMedium) } }
    if (started != null) {
      val told = alert.ended
      item(key = "since") { Text(if (told != null) listOfNotNull(EndedAlerts.span(alert, now)?.text(), stringResource(R.string.alert_ended_ago, agoPhrase(told.at, now))).joinToString(" · ") else stringResource(R.string.alert_since, lasted(started, now), clockOf(started, now).text()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (objects.isNotEmpty()) {
      item(key = "objects") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { objects.forEach { link -> LinkChip(link) { navigate(link.target) } } }
      }
    }
    if (expr != null && started != null) item(key = "chart") { AlertChart(alert, expr, started) }
    if (alert.silenced) item(key = "silences") { SilencesOf(alert, now, readOnly, onLonger, onExpire) }
    if (alert.inhibited) item(key = "inhibitors") { InhibitorsOf(alert, alerts, now, navigate) }
    if (labels.isNotEmpty()) item(key = "labels") { Pairs(stringResource(R.string.alert_labels), labels, open) }
    if (annotations.isNotEmpty()) item(key = "annotations") { Pairs(stringResource(R.string.alert_annotations), annotations, open) }
    // A web address has its button; what no browser opens is told.
    alert.generatorURL?.takeIf { it.isNotBlank() && AlertTargets.webUrl(it) == null }?.let { url ->
      item(key = "source") { Pairs(stringResource(R.string.alert_source_title), mapOf(stringResource(R.string.alert_generator) to url), open, namesAreData = false) }
    }
  }
}

/**
 * The alerts that inhibit [alert], each opening its page. Alertmanager names them by
 * fingerprint: one it no longer lists shows as that fingerprint.
 */
@Composable
private fun InhibitorsOf(alert: AmAlert, alerts: List<AmAlert>, now: Instant, navigate: (NavKey) -> Unit) {
  val found = remember(alert, alerts) { AlertGroups.inhibitors(alert, alerts) }
  val gone = alert.status.inhibitedBy.filter { id -> found.none { it.fingerprint == id } }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.alert_inhibited_by), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.alert_inhibited_what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (found.isNotEmpty()) {
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
          found.forEachIndexed { i, by ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
            AlertRow(by, now, listOf(by.name, AlertGroups.severityOf(by)).joinToString(" · ")) { navigate(AlertKey(by.fingerprint)) }
          }
        }
      }
    }
    gone.forEach { id ->
      Row(verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) { Text(stringResource(R.string.alert_inhibitor_gone, id), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        CopyButton(stringResource(R.string.alert_fingerprint)) { id }
      }
    }
  }
}

/** The silences that hold [alert] back, read while they show. */
@Composable
private fun SilencesOf(alert: AmAlert, now: Instant, readOnly: Boolean, onLonger: (AmSilence) -> Unit, onExpire: (AmSilence) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val loaded by app.data(cluster).silences.all.collectOnPage()
  val silences = loaded.value.orEmpty().filter { it.id in alert.status.silencedBy }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.alert_silenced_by), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (silences.isEmpty()) {
      if (loaded.value == null && loaded.error == null) Reading(stringResource(R.string.alert_silences_reading))
      else Text(loaded.error?.line() ?: stringResource(R.string.alert_silences_gone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    silences.forEach { s ->
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
          SilenceFacts(s, now)
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            CopyButton(stringResource(R.string.alert_silence_id)) { s.id }
            OutlinedButton(onClick = { onLonger(s) }, enabled = !readOnly, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.silence_longer)) }
            OutlinedButton(onClick = { onExpire(s) }, enabled = !readOnly, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.silence_expire)) }
          }
        }
      }
    }
  }
}

/** The matchers of [silence], who made it, until when and why, selectable as one block. */
@Composable
fun SilenceFacts(silence: AmSilence, now: Instant, modifier: Modifier = Modifier) {
  val ends = silence.endsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
  Selectable(modifier) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(silence.comment, style = MaterialTheme.typography.bodyMedium)
    Text(
      listOfNotNull(stringResource(R.string.silence_by, silence.createdBy), ends?.let { stringResource(R.string.silence_until_left, clockOf(it, now).text(), lasted(now, it)) }).joinToString(" · "),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(silence.matchers.joinToString("\n") { it.text }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
  } }
}

/**
 * [pairs] under [title], each value with its copies; a web address opens in the browser. With
 * [namesAreData] (labels, annotations) a pair selects as one block; otherwise the name is a field
 * label and the value selects alone.
 */
@Composable
private fun Pairs(title: String, pairs: Map<String, String>, open: (String) -> Unit, namesAreData: Boolean = true) {
  val openLabel = stringResource(R.string.alert_open_link)
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        pairs.entries.forEachIndexed { i, (name, value) ->
          if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(end = 12.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            Selectable(Modifier.weight(1f).padding(vertical = 8.dp), enabled = namesAreData) {
              Column {
                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val url = AlertTargets.webUrl(value)
                Selectable(enabled = !namesAreData) {
                  Text(
                    value,
                    fontFamily = Mono,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (url != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = if (url != null) Modifier.clickable(onClickLabel = openLabel) { open(url) } else Modifier,
                  )
                }
              }
            }
            CopyMenu(
              name,
              Copies.keyValue(name, value),
            )
          }
        }
      }
    }
  }
}
