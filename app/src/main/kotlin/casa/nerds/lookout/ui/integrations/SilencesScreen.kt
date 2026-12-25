package casa.nerds.lookout.ui.integrations

import androidx.annotation.StringRes
import casa.nerds.lookout.integrations.AlertmanagerModule
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.collectOnPage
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.integrations.AlertGroups
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmSilence
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.SilenceState
import casa.nerds.lookout.integrations.Silences
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.SilenceKey
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.lasted
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners

/** The silences Alertmanager keeps: the active ones, those that wait to start, and those that ended lately. */
@Composable
fun SilencesScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  // The alerts are read while the list shows, to count what each silence covers.
  val loadedAlerts by data.alertsRead.collectOnPage()
  val alerts = loadedAlerts.value?.of(AlertmanagerModule)?.second
  var state by rememberSaveable { mutableStateOf(SilenceState.ACTIVE) }
  var older by rememberSaveable { mutableStateOf(false) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.silences_title), loadedAlerts.value?.of(AlertmanagerModule)?.first?.service?.toString() ?: stringResource(R.string.silences_subtitle), onBack)
    WhenOn(IntegrationKind.ALERTMANAGER) {
      LoadContent(data.silences.all, navigate) { silences ->
        val now = Instant.now()
        val all = remember(silences) { SilenceState.entries.associateWith { Silences.listed(silences, it, now, recent = null) } }
        val recent = remember(silences) { Silences.listed(silences, SilenceState.EXPIRED, now) }
        val shown = if (state == SilenceState.EXPIRED && !older) recent else all.getValue(state)
        val hidden = if (state == SilenceState.EXPIRED) all.getValue(state).size - shown.size else 0
        Column {
          LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SilenceState.entries, key = { it.name }) { s ->
              val label =
                when (s) {
                  SilenceState.ACTIVE -> R.string.silences_active
                  SilenceState.PENDING -> R.string.silences_pending
                  SilenceState.EXPIRED -> R.string.silences_expired
                }
              FilterChip(selected = state == s, onClick = { state = s }, label = { Text(stringResource(label, all.getValue(s).size)) }, modifier = Modifier.heightIn(min = 48.dp))
            }
          }
          LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shown.isEmpty()) {
              item(key = "none") {
                val none =
                  when (state) {
                    SilenceState.ACTIVE -> R.string.silences_none_active
                    SilenceState.PENDING -> R.string.silences_none_pending
                    SilenceState.EXPIRED -> if (hidden > 0) R.string.silences_none_expired else R.string.silences_none_expired_at_all
                  }
                // Older silences fill the list: the note shows them.
                if (state == SilenceState.EXPIRED && hidden > 0) EmptyNote(stringResource(none), action = stringResource(R.string.silences_older, hidden), onAction = { older = true })
                else EmptyNote(stringResource(none))
              }
            }
            items(shown, key = { it.id }) { s -> SilenceCard(s, state, alerts, now) { navigate(SilenceKey(s.id)) } }
            if (state == SilenceState.EXPIRED) {
              item(key = "older") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  if (hidden > 0 && shown.isNotEmpty()) TextButton(onClick = { older = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.silences_older, hidden)) }
                  else if (older && recent.size < shown.size) TextButton(onClick = { older = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.silences_recent_only)) }
                  Text(stringResource(R.string.silences_retention), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
              }
            }
          }
        }
      }
    }
  }
}

/** One silence of the list: why, who, from when to when, what it matches and how many alerts it covers. */
@Composable
private fun SilenceCard(silence: AmSilence, state: SilenceState, alerts: List<AmAlert>?, now: Instant, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(silence.comment.ifBlank { stringResource(R.string.silence_no_comment) }, style = MaterialTheme.typography.titleSmall, maxLines = 3)
      Text(silence.matchers.joinToString("\n") { it.text }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
      Text(
        listOfNotNull(silence.createdBy.takeIf { it.isNotBlank() }?.let { stringResource(R.string.silence_by, it) }, span(silence, now), timing(silence, state, now)).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (alerts != null && state != SilenceState.EXPIRED) {
        val covered = remember(silence, alerts) { Silences.covered(silence, alerts, now).size }
        Text(
          pluralStringResource(if (state == SilenceState.ACTIVE) R.plurals.silence_covers else R.plurals.silence_would_cover, covered, covered),
          style = MaterialTheme.typography.labelMedium,
          color = if (covered > 0) MaterialTheme.colorScheme.primary else LookoutTheme.colors.textTertiary,
        )
      }
    }
  }
}

/** From when to when [silence] runs, on the phone's clock; null when Alertmanager gives neither. */
@Composable
private fun span(silence: AmSilence, now: Instant): String? {
  val starts = Silences.instant(silence.startsAt) ?: return null
  val ends = Silences.instant(silence.endsAt) ?: return null
  return stringResource(R.string.silence_span, clockOf(starts, now).text(), clockOf(ends, now).text())
}

/** What is left of [silence], how long until it starts, or how long ago it ended. */
@Composable
private fun timing(silence: AmSilence, state: SilenceState, now: Instant): String? =
  when (state) {
    SilenceState.ACTIVE -> Silences.instant(silence.endsAt)?.let { stringResource(R.string.silence_ends_in, lasted(now, it)) }
    SilenceState.PENDING -> Silences.instant(silence.startsAt)?.let { stringResource(R.string.silence_starts_in, lasted(now, it)) }
    SilenceState.EXPIRED -> Silences.instant(silence.endsAt)?.let { stringResource(R.string.silence_ended, agoPhrase(it, now)) }
  }

/** One silence: its state, comment, author, times and matchers, the alerts it covers; Longer and Expire, or the same again once it is over. */
@Composable
fun SilenceScreen(key: SilenceKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  // What needs the cluster is off on a read-only cluster, offline, or while its API server does not answer.
  val off = rememberActionsOff()
  val readOnly = off != null
  val loadedAlerts by data.alertsRead.collectOnPage()
  val alerts = loadedAlerts.value?.of(AlertmanagerModule)?.second
  val alertmanager = loadedAlerts.value?.of(AlertmanagerModule)?.first?.service?.toString().orEmpty()
  val loaded by data.silences.all.collectOnPage()
  val silence = loaded.value?.firstOrNull { it.id == key.id }
  val now = Instant.now()
  val state = silence?.let { Silences.stateOf(it, now) }
  var asked by remember { mutableStateOf<SilenceAsk?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.silence_page_title), alertmanager.ifEmpty { stringResource(R.string.silences_subtitle) }, onBack)
    WhenOn(IntegrationKind.ALERTMANAGER) {
      Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
          LoadContent(data.silences.all, navigate) {
            if (silence == null || state == null) {
              // Scrollable so the pull gesture can read again.
              LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) { item { Text(stringResource(R.string.silence_gone), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            } else {
              SilenceContent(silence, state, alerts, now, navigate)
            }
          }
        }
        if (silence != null && state != null) {
          val asks = if (state == SilenceState.EXPIRED) listOf(SilenceAsk.AGAIN) else listOf(SilenceAsk.LONGER, SilenceAsk.EXPIRE)
          ActionBar(
            asks.map { ask -> PageAction(stringResource(ask.label), ActionRole.CHANGE, enabled = !readOnly && alertmanager.isNotEmpty()) { asked = ask } },
            reason = off?.reason(),
            notice = notice?.let { ActionNotices.done(raw(it)) },
          )
        }
      }
    }
  }
  if (silence != null) {
    val done = { message: String? ->
      asked = null
      if (message != null) {
        notice = message
        scope.launch { data.refresh(data.alertsRead, data.silences.all) }
      }
    }
    // Every write goes through the cluster's data layer, which refuses it on a read-only cluster.
    when (asked) {
      SilenceAsk.LONGER -> LongerSilenceSheet(silence, alertmanager, data.silences::write, done)
      SilenceAsk.EXPIRE -> ExpireSilenceSheet(silence, alertmanager, data.silences::write, done)
      SilenceAsk.AGAIN -> SilenceSheet(silence.matchers, silence.comment, alerts.orEmpty(), alertmanager, data.silences::write, done)
      null -> {}
    }
  }
}

/** What the bar of a silence's page asks for. */
private enum class SilenceAsk(@StringRes val label: Int) {
  LONGER(R.string.silence_longer),
  EXPIRE(R.string.silence_expire),
  AGAIN(R.string.silence_again),
}

@Composable
private fun SilenceContent(silence: AmSilence, state: SilenceState, alerts: List<AmAlert>?, now: Instant, navigate: (NavKey) -> Unit) {
  val starts = Silences.instant(silence.startsAt)
  val ends = Silences.instant(silence.endsAt)
  val covered = remember(silence, alerts) { alerts?.let { Silences.covered(silence, it, now) } }
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    item(key = "state") {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val (word, health) =
          when (state) {
            SilenceState.ACTIVE -> R.string.silence_state_active to Health.OK
            SilenceState.PENDING -> R.string.silence_state_pending to Health.PENDING
            SilenceState.EXPIRED -> R.string.silence_state_expired to Health.PENDING
          }
        StatusPill(stringResource(word), health)
        timing(silence, state, now)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
    item(key = "facts") {
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
          val facts =
            listOfNotNull(
              stringResource(R.string.silence_comment_title) to silence.comment.ifBlank { stringResource(R.string.silence_no_comment) },
              stringResource(R.string.silence_author) to silence.createdBy,
              starts?.let { stringResource(if (state == SilenceState.PENDING) R.string.silence_starts else R.string.silence_started) to clockOf(it, now).text() },
              ends?.let { stringResource(if (state == SilenceState.EXPIRED) R.string.silence_ended_at else R.string.silence_ends) to clockOf(it, now).text() },
              stringResource(R.string.silence_id) to silence.id,
            )
          facts.forEachIndexed { i, (name, value) ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(end = 12.dp))
            Fact(name, value)
          }
        }
      }
    }
    item(key = "matchers") {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.silence_matchers), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            silence.matchers.forEachIndexed { i, m ->
              if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(end = 12.dp))
              Row(verticalAlignment = Alignment.CenterVertically) {
                Selectable(Modifier.weight(1f).padding(vertical = 8.dp)) { Text(m.text, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
                CopyButton(stringResource(R.string.silence_matcher)) { m.text }
              }
            }
          }
        }
      }
    }
    if (state != SilenceState.EXPIRED && covered != null) {
      item(key = "covered") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(stringResource(if (state == SilenceState.ACTIVE) R.string.silence_covered_title else R.string.silence_would_cover_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
          Text(
            if (covered.isEmpty()) stringResource(R.string.silence_covered_none)
            else pluralStringResource(if (state == SilenceState.ACTIVE) R.plurals.silence_covers else R.plurals.silence_would_cover, covered.size, covered.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (covered.isNotEmpty()) {
            Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(vertical = 4.dp)) {
                covered.forEachIndexed { i, a ->
                  if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                  AlertRow(a, now, listOf(a.name, AlertGroups.severityOf(a)).joinToString(" · ")) { navigate(AlertKey(a.fingerprint)) }
                }
              }
            }
          }
        }
      }
    }
  }
}

/** A named value of a silence, selectable, with its copy button. */
@Composable
private fun Fact(name: String, value: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
      Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Selectable { Text(value, style = MaterialTheme.typography.bodyMedium) }
    }
    CopyButton(name) { value }
  }
}
