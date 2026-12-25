package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.kube.InUse
import casa.nerds.lookout.kube.FateRow
import casa.nerds.lookout.kube.Fate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ColumnScope
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.STACKED_FONT
import casa.nerds.lookout.data.Notice
import androidx.compose.runtime.mutableIntStateOf
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.ui.components.nextIsRecheck
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.ui.components.rememberSheetCluster
import casa.nerds.lookout.ui.components.OnCluster
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.SheetTitle

/**
 * The sheet of a delete of any kind: what goes with it ([scope], read when the sheet opens), the
 * server-side dry run and the exact request, then the screen lock, whose proof the data layer
 * demands. A Namespace or a CRD asks for its name to be typed, and so does an object an
 * integration says takes more with it, which the sheet says first, in red. A force delete of a pod warns that
 * its containers may still run, and names the [finalizers] it leaves in place. The delete cannot
 * be confirmed before what goes with it is read, or could not be ([Deletes.awaited]), unless that takes
 * more than [GOES_WAIT]: the sheet then says in red that it is not known yet. While the request
 * is out the sheet cannot be swiped away. [onDone] gets what the API server answered, in words,
 * or null when cancelled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmDelete(
  action: WriteAction.Delete,
  managed: Notice?,
  finalizers: List<String>,
  scope: suspend () -> DeleteScope,
  write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent,
  /** The cluster [write] goes to; null for the one in use when the sheet opens. */
  cluster: StoredCluster? = null,
  /** What the object goes through at admission, which the sheet tells of the delete. */
  admission: AdmissionView? = null,
  /** What the page does once the object is gone, when it is deleted for that. */
  next: String? = null,
  /** What the page says goes with the object by its shape, until [scope] reads it again. */
  told: ModuleDelete? = null,
  onDone: (String?) -> Unit,
) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val coroutines = rememberCoroutineScope()
  // Counts the checks asked again ("Check again"), each a new dry run.
  var checks by remember { mutableIntStateOf(0) }
  var passed by remember(checks) { mutableStateOf<Boolean?>(null) }
  var checkNotice by remember(checks) { mutableStateOf<Notice?>(null) }
  var request by remember { mutableStateOf<Sent?>(null) }
  var goes by remember { mutableStateOf<DeleteScope?>(null) }
  var goesFailed by remember { mutableStateOf<ReadFailure?>(null) }
  // The read of what goes with the object takes too long to be waited for.
  var late by remember { mutableStateOf(false) }
  var typed by remember { mutableStateOf("") }
  var busy by remember { mutableStateOf(false) }
  // The cluster and the write the sheet opened with: what it names is where its change goes.
  val target = rememberSheetCluster(cluster)
  val send = remember { write }
  var error by remember { mutableStateOf<Notice?>(null) }
  // The last delete got no answer: the next check may find the object gone, deleted by it.
  var unconfirmed by remember { mutableStateOf(false) }
  // An integration may ask for the name too, until the read says that nothing more goes with the object.
  val typing = Deletes.typed(action.kind, action.group) || (goes.let { if (it == null) IntegrationModules.deletes(action.kind, action.group) ?: told else it.module })?.typed == true

  LaunchedEffect(action, checks) {
    runCatching { send(action, true, null) }
      .onSuccess { request = it; passed = true }
      .onFailure {
        // Gone after a delete that got no answer: that delete went through.
        if (unconfirmed && (it as? KubeApiException)?.code == NOT_FOUND) onDone(context.getString(R.string.delete_done, action.name))
        else {
          checkNotice = changeNotice(app, it, dryRun = true, action = action)
          passed = false
        }
      }
  }
  // What goes with the object is still being read, and may have to be said before the delete is confirmed.
  val counting = !action.force && goes == null && goesFailed == null && !late && Deletes.awaited(action.kind, action.group)
  // What the sheet's button does next: read the live state again when that is the way on, else delete.
  val recheck = nextIsRecheck(error, checkNotice)
  val failureScrolls = LocalDensity.current.fontScale >= STACKED_FONT
  // A force delete is of a pod already being deleted: what goes with it went with the first delete.
  LaunchedEffect(action) { if (!action.force) runCatching { scope() }.onSuccess { goes = it }.onFailure { goesFailed = ReadFailure.of(it) } }
  LaunchedEffect(action) {
    delay(GOES_WAIT)
    late = true
  }

  val pinned by rememberUpdatedState(busy)
  val sheet = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned })
  Sheet(onDismissRequest = { if (!pinned) onDone(null) }, sheetState = sheet, marked = target) {
    // The buttons stay in view under the part that scrolls, and the name field over the keyboard.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetTitle(if (action.force) stringResource(R.string.delete_force_title) else stringResource(R.string.delete_title, action.kind))
        OnCluster(target)
        Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(16.dp)) {
            Selectable { Text(action.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
            if (action.namespace.isNotEmpty()) Selectable { Text(action.namespace, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        }
        Text(next ?: stringResource(deleteEffect(action)), style = MaterialTheme.typography.bodyMedium)
        goes?.module?.warning?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (goes?.let { it.volume != null && it.reclaimPolicy == "Delete" } == true) Text(stringResource(R.string.delete_volume_lost), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        goes?.volumes?.lost?.takeIf { it > 0 }?.let { Text(pluralStringResource(R.plurals.delete_volumes_lost, it, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (action.force) {
          Text(stringResource(R.string.delete_force_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
          if (finalizers.isNotEmpty()) FateCard { FateRows(stringResource(R.string.delete_force_finalizers), finalizers.map { FateRow(raw(it)) }) }
        } else if (!counting) {
          Goes(action, goes, goesFailed, late)
        }
        managed?.let { NoticeView(it) }
        Details(listOf(stringResource(R.string.delete_detail)))
        AdmissionThroughBlock(admission, action, request)
        request?.let { sent ->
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
        if (failureScrolls) (error ?: checkNotice)?.let { ScrolledFailure(it) }
      }
      if (error == null && (checkNotice == null || !failureScrolls)) {
        if (counting && passed == true) Reading(stringResource(R.string.delete_counting)) else CheckLine(passed, checkNotice)
      }
      if (typing) {
        OutlinedTextField(
          value = typed,
          onValueChange = { typed = it },
          enabled = !busy,
          singleLine = true,
          label = { Text(stringResource(R.string.delete_type_name, action.name)) },
          keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
          textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
          modifier = Modifier.fillMaxWidth(),
        )
      }
      error?.takeUnless { failureScrolls }?.let { NoticeView(it) }
      Button(
        enabled = !busy && (recheck || (passed == true && !counting && (!typing || typed == action.name))),
        colors = if (recheck) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        onClick = {
          if (recheck) {
            // Reads the object again with a new dry run: a delete goes only from a check that passed.
            error = null
            checks++
            return@Button
          }
          busy = true
          error = null
          coroutines.launch {
            try {
              val unlocked = requireUnlock(context, context.getString(R.string.delete_title, action.kind), "${listOf(action.namespace, action.name).filter { it.isNotEmpty() }.joinToString("/")}", target)
              onDone(deleted(context, action, send(action, false, unlocked)))
            } catch (e: Exception) {
              error = changeNotice(app, e, dryRun = false, action = action).also { unconfirmed = it.cause == Cause.FAILED }
            } finally {
              busy = false
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(if (recheck) R.string.notice_fix_recheck else R.string.write_confirm))
      }
      TextButton(onClick = { onDone(null) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/** What becomes of the things around the object, a group of rows for each [Fate], or that they are being counted, for [late] too long already. */
@Composable
private fun Goes(action: WriteAction.Delete, scope: DeleteScope?, failed: ReadFailure?, late: Boolean) {
  FateCard {
    (scope?.uncounted ?: failed)?.let { Selectable { Text(stringResource(R.string.delete_count_failed, it.sentence.text()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
    if (scope != null) {
      Deletes.fates(action.kind, action.group, scope).forEach { (fate, rows) -> FateRows(stringResource(fate.title), rows) }
      scope.module?.note?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      // Credentials that may not list the pods of the claim's namespace: which pods mount it is not known.
      scope.mountedByRefused?.let { NoticeView(it.toNotice(Scope.SECTION).copy(body = txt(R.string.object_pods_not_allowed, action.namespace))) }
    } else if (failed == null && late) Text(stringResource(R.string.delete_counting_late), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    else if (failed == null) Text(stringResource(R.string.delete_counting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun FateCard(content: @Composable ColumnScope.() -> Unit) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
  }
}

/** [title], then a line a row: the name on the left, what is said of it on the right. With no row, the title has the count, 0. */
@Composable
private fun FateRows(title: String, rows: List<FateRow>) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
      if (rows.isEmpty()) Text("0", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
    }
    rows.forEach { ValueRow(it.name.text(), it.value?.text(), fontFamily = Mono) }
  }
}

/** One line of a sheet: [name] on the left, its [value] in Mono on the right; a screen reader hears both at once. */
@Composable
internal fun ValueRow(name: String, value: String?, fontFamily: FontFamily? = null) {
  Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(name, fontFamily = fontFamily, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    value?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/** What the page says once the API server took the delete: gone, or still there and why. */
private fun deleted(context: Context, action: WriteAction.Delete, sent: Sent): String {
  val stays = sent.stays ?: return context.getString(R.string.delete_done, action.name)
  val pod = action.kind == "Pod" && action.group.isNullOrEmpty()
  val use = InUse.of(stays)
  val also = use?.beside(stays).orEmpty().takeIf { it.isNotEmpty() }?.let { " " + context.getString(R.string.delete_stays_also, it.joinToString()) }.orEmpty()
  return when (use) {
    InUse.CLAIM -> context.getString(R.string.delete_stays_mounted, action.name) + also
    InUse.VOLUME -> context.getString(R.string.delete_stays_claimed, action.name) + also
    null ->
      if (stays.isEmpty()) context.getString(if (pod) R.string.delete_stays else R.string.delete_stays_cleanup, action.name)
      else context.resources.getQuantityString(R.plurals.delete_stays_held, stays.size, action.name, stays.joinToString())
  }
}

/** The title of a delete's sheet, for the screen lock prompt and the sheets that name it. */
@StringRes
internal fun deleteTitle(a: WriteAction.Delete): Int = if (a.force) R.string.delete_force_title else if (a.kind == "Pod" && a.group.isNullOrEmpty()) R.string.write_delete_pod_title else R.string.delete

/** The one line that says what a delete of [a] does. */
@StringRes
internal fun deleteEffect(a: WriteAction.Delete): Int {
  val builtIn = a.group.isNullOrEmpty()
  return when {
    a.force -> R.string.delete_force_effect
    a.kind == "Pod" && builtIn -> a.after.effect
    a.kind == "Namespace" && builtIn -> R.string.delete_effect_namespace
    a.kind == "PersistentVolumeClaim" && builtIn -> R.string.delete_effect_claim
    Deletes.typed(a.kind, a.group) -> R.string.delete_effect_crd
    else -> IntegrationModules.deletes(a.kind, a.group)?.effect ?: R.string.delete_effect
  }
}

private const val NOT_FOUND = 404

/** How long a delete waits for what goes with the object: a kind that hangs must not hold it for minutes. */
private val GOES_WAIT = 20.seconds
