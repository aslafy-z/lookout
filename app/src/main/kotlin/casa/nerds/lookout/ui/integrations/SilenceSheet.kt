package casa.nerds.lookout.ui.integrations

import kotlinx.coroutines.CancellationException
import casa.nerds.lookout.ui.components.saidOf
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import casa.nerds.lookout.ui.components.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.AlertWrite
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmMatcher
import casa.nerds.lookout.integrations.AmSilence
import casa.nerds.lookout.integrations.PodScope
import casa.nerds.lookout.integrations.SilenceProblem
import casa.nerds.lookout.integrations.Silences
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.ui.components.rememberFieldText
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.objects.changeNotice
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.ui.components.rememberSheetCluster
import casa.nerds.lookout.ui.components.OnCluster
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.text

/** How the sheets reach the Alertmanager: [casa.nerds.lookout.integrations.AlertSilences.write]. */
typealias AlertSend = suspend (AlertWrite, send: Boolean, Proof?) -> Sent

private val DURATIONS = listOf(R.string.silence_1h to Duration.ofHours(1), R.string.silence_4h to Duration.ofHours(4), R.string.silence_24h to Duration.ofHours(24))

/** A silence of [silenced], alerts of one name: [SilenceSheet] filled with what they share and why it is made. */
@Composable
fun SilenceAlertsSheet(silenced: List<AmAlert>, alerts: List<AmAlert>, alertmanager: String, write: AlertSend, onDone: (String?) -> Unit) {
  val comment = stringResource(R.string.silence_comment_start, silenced.first().name)
  SilenceSheet(remember { Silences.start(silenced) }, comment, alerts, alertmanager, write, onDone, scope = silenced.singleOrNull()?.let { rememberPodScope(it) })
}

/** Whether to silence the one pod [alert] is about or every pod of its workload; null when it is about none, and until the pods are read. */
@Composable
private fun rememberPodScope(alert: AmAlert): PodScope? {
  if (alert.targetLabel != "pod") return null
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val pods = app.data(cluster).pods.collectOnPage().value.value ?: return null
  return remember(alert, pods) { Silences.podScope(alert, pods.filter { it.namespace == alert.targetNamespace }.map { it.asPod() }) }
}

/**
 * Builds a silence from [start] and [why]: matchers can be removed or turned into regular
 * expressions, [scope] chosen, the duration picked, the comment changed. It shows the exact
 * request and how many of the firing [alerts] it covers, then asks for the screen lock before
 * sending it. [onDone] gets a message to show, or null when cancelled.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SilenceSheet(start: List<AmMatcher>, why: String, alerts: List<AmAlert>, alertmanager: String, write: AlertSend, onDone: (String?) -> Unit, scope: PodScope? = null) {
  var matchers by remember { mutableStateOf(start) }
  var preset by remember { mutableStateOf<Duration?>(DURATIONS.first().second) }
  var custom by remember { mutableStateOf("") }
  var comment by remember { mutableStateOf(why) }
  // The silence starts when the sheet opened, so the request shown is the request sent.
  val startsAt = remember { Instant.now().truncatedTo(ChronoUnit.SECONDS) }
  val duration = preset ?: Silences.parseDuration(custom)
  val problem = Silences.problem(matchers, duration, comment)
  val action = remember(matchers, duration, comment, problem) { if (problem == null && duration != null) AlertWrite.Silence(matchers, startsAt, startsAt + duration, comment) else null }
  val firing = remember(alerts) { alerts.filter { it.firing } }
  val covered = remember(matchers, firing) { Silences.coverage(matchers, firing) }
  val hint =
    when (problem) {
      SilenceProblem.NO_MATCHER -> R.string.silence_problem_no_matcher
      SilenceProblem.BAD_REGEX -> R.string.silence_problem_regex
      SilenceProblem.MATCHES_EMPTY -> R.string.silence_problem_empty
      SilenceProblem.BAD_DURATION -> R.string.silence_problem_duration
      SilenceProblem.NO_COMMENT -> R.string.silence_problem_comment
      null -> null
    }
  val until = duration?.let { clockOf(startsAt + it, startsAt).text() }
  AlertWriteSheet(
    title = stringResource(R.string.silence_title),
    unlock = stringResource(R.string.silence_unlock),
    alertmanager = alertmanager,
    action = action,
    hint = hint?.let { stringResource(it) },
    done = stringResource(R.string.silence_done, until.orEmpty()),
    write = write,
    onDone = onDone,
  ) {
    Text(stringResource(R.string.silence_effect), style = MaterialTheme.typography.bodyMedium)
    if (scope != null) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          for ((matcher, label) in listOf(scope.one to stringResource(R.string.silence_one_pod), scope.every to stringResource(R.string.silence_every_pod, scope.workload))) {
            FilterChip(selected = matcher in matchers, onClick = { matchers = Silences.with(matchers, matcher) }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
          }
        }
        if (scope.renamed && scope.one in matchers) Text(stringResource(R.string.silence_one_pod_ends), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Text(stringResource(R.string.silence_matchers), style = MaterialTheme.typography.labelLarge)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      matchers.forEachIndexed { i, m ->
        // A silence made elsewhere may match a label twice.
        key(m.name, matchers.take(i).count { it.name == m.name }) {
          MatcherRow(m, bad = Silences.matches(m, emptyMap()) == null, onChange = { changed -> matchers = matchers.mapIndexed { at, other -> if (at == i) changed else other } }, onRemove = { matchers = matchers.filterIndexed { at, _ -> at != i } })
        }
      }
    }
    Text(
      if (covered == null) stringResource(R.string.silence_coverage_unknown) else stringResource(R.string.silence_coverage, covered, firing.size),
      style = MaterialTheme.typography.bodyMedium,
      color = if (covered == 0 || covered == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
    Text(stringResource(R.string.silence_duration), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      DURATIONS.forEach { (label, d) -> FilterChip(selected = preset == d, onClick = { preset = d }, label = { Text(stringResource(label)) }, modifier = Modifier.heightIn(min = 48.dp)) }
      FilterChip(selected = preset == null, onClick = { preset = null }, label = { Text(stringResource(R.string.silence_custom)) }, modifier = Modifier.heightIn(min = 48.dp))
    }
    if (preset == null) {
      OutlinedTextField(
        value = custom,
        onValueChange = { custom = it },
        label = { Text(stringResource(R.string.silence_custom_label)) },
        singleLine = true,
        isError = custom.isNotEmpty() && duration == null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        modifier = Modifier.fillMaxWidth(),
      )
    }
    until?.let { Text(stringResource(R.string.silence_until, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    OutlinedTextField(value = comment, onValueChange = { comment = it }, label = { Text(stringResource(R.string.silence_comment)) }, modifier = Modifier.fillMaxWidth())
  }
}

/** Moves the end of [silence] further, the rest as it is, after showing the exact request. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LongerSilenceSheet(silence: AmSilence, alertmanager: String, write: AlertSend, onDone: (String?) -> Unit) {
  var more by remember { mutableStateOf(DURATIONS.first().second) }
  val now = remember { Instant.now() }
  val action = remember(silence, more) { Silences.longer(silence, more) }
  val until = action?.let { clockOf(it.endsAt, now).text() }.orEmpty()
  AlertWriteSheet(
    title = stringResource(R.string.silence_longer_title),
    unlock = stringResource(R.string.silence_longer_unlock),
    alertmanager = alertmanager,
    action = action,
    hint = null,
    done = stringResource(R.string.silence_done, until),
    write = write,
    onDone = onDone,
  ) {
    SilenceFacts(silence, now)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      DURATIONS.forEach { (label, d) -> FilterChip(selected = more == d, onClick = { more = d }, label = { Text(stringResource(R.string.silence_more, stringResource(label))) }, modifier = Modifier.heightIn(min = 48.dp)) }
    }
    if (action != null) Text(stringResource(R.string.silence_until, until), style = MaterialTheme.typography.bodyMedium)
  }
}

/** Ends [silence] now, after showing what it holds back and the exact request. */
@Composable
fun ExpireSilenceSheet(silence: AmSilence, alertmanager: String, write: AlertSend, onDone: (String?) -> Unit) {
  AlertWriteSheet(
    title = stringResource(R.string.silence_expire_title),
    unlock = stringResource(R.string.silence_expire_unlock),
    alertmanager = alertmanager,
    action = remember(silence.id) { AlertWrite.Expire(silence.id) },
    hint = null,
    done = stringResource(R.string.silence_expire_done),
    write = write,
    onDone = onDone,
  ) {
    Text(stringResource(R.string.silence_expire_effect), style = MaterialTheme.typography.bodyMedium)
    SilenceFacts(silence, Instant.now())
  }
}

@Composable
private fun MatcherRow(m: AmMatcher, bad: Boolean, onChange: (AmMatcher) -> Unit, onRemove: () -> Unit) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (m.isRegex) {
          // Only a regular expression is worth typing: an exact value comes from the alert.
          val label = stringResource(R.string.silence_regex_of, m.name)
          val fill = MaterialTheme.colorScheme.surface
          val frame = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
          val field = rememberFieldText(m.value) { onChange(m.copy(value = it)) }
          BasicTextField(
            state = field.state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            // The frame is part of the field, so the keyboard opening keeps all of it in view, not only the line of text.
            decorator = { text -> Box(Modifier.background(fill, Corners.inset).border(1.dp, frame, Corners.inset).padding(horizontal = 8.dp, vertical = 12.dp)) { text() } },
          )
        } else {
          Text(m.value, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
        }
      }
      val mode =
        stringResource(
          when {
            m.isEqual -> if (m.isRegex) R.string.silence_mode_regex else R.string.silence_mode_equal
            else -> if (m.isRegex) R.string.silence_mode_not_regex else R.string.silence_mode_not_equal
          },
          m.name,
        )
      FilledTonalButton(onClick = { onChange(Silences.toggleRegex(m)) }, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp).semantics { contentDescription = mode }) {
        Text(m.operator, fontFamily = Mono)
      }
      val remove = stringResource(R.string.silence_remove)
      TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp).saidOf(remove, m.name)) { Text(remove) }
    }
  }
}

/**
 * The frame of a change to the Alertmanager, after [casa.nerds.lookout.ui.objects.ConfirmWrite]:
 * its target, [content], the exact request of [action] (null while it cannot be sent, [hint]
 * saying why), then the screen lock before sending.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertWriteSheet(
  title: String,
  /** What its button says. */
  unlock: String,
  alertmanager: String,
  action: AlertWrite?,
  hint: String?,
  done: String,
  write: AlertSend,
  onDone: (String?) -> Unit,
  content: @Composable ColumnScope.() -> Unit,
) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  var request by remember { mutableStateOf<Pair<AlertWrite, Sent>?>(null) }
  var busy by remember { mutableStateOf(false) }
  // The cluster and the write the sheet opened with: what it names is where its change goes.
  val target = rememberSheetCluster(null)
  val send = remember { write }
  var error by remember { mutableStateOf<Notice?>(null) }
  // The last send got no answer: it may have created the silence, so it is not sent again from this sheet.
  var unconfirmed by remember { mutableStateOf(false) }

  LaunchedEffect(action) {
    // A silence that may have been created keeps saying so: nothing is sent again from this sheet.
    if (!unconfirmed) error = null
    if (action == null) return@LaunchedEffect
    try {
      request = action to send(action, false, null)
    } catch (e: CancellationException) {
      // The silence changed meanwhile: its own request is on its way.
      throw e
    } catch (e: Exception) {
      if (!unconfirmed) error = changeNotice(app, e, dryRun = true, recheck = false)
    }
  }
  // Only the request of the silence as it stands now is shown and can be sent.
  val shown = request?.takeIf { it.first == action }?.second

  // While the request is out the sheet closes with its button only: a swipe would leave the person not knowing whether it landed.
  val pinned by rememberUpdatedState(busy)
  Sheet(onDismissRequest = { if (!pinned) onDone(null) }, sheetState = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned }), marked = target) {
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(title)
      OnCluster(target)
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
          Selectable { Text(alertmanager, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
          Text(stringResource(R.string.silence_target), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      content()
      shown?.let { sent ->
        Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.write_request), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Selectable {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${sent.method} ${sent.path}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                sent.body?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
              }
            }
          }
        }
      }
      Text(stringResource(R.string.silence_no_dry_run), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      error?.let { NoticeView(it) }
      Button(
        enabled = !busy && !unconfirmed && action != null && shown != null,
        onClick = {
          val confirmed = action ?: return@Button
          busy = true
          error = null
          scope.launch {
            try {
              val _ = send(confirmed, true, requireUnlock(context, title, alertmanager, target))
              onDone(done)
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              // Alertmanager has no dry run to read the state again with: a send with no answer stays unsent from here.
              error = changeNotice(app, e, dryRun = false, recheck = false).also { unconfirmed = it.cause == Cause.FAILED }
            } finally {
              busy = false
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(unlock)
      }
      TextButton(onClick = { onDone(null) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}
