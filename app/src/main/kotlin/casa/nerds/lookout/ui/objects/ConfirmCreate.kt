package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.ColumnScope
import casa.nerds.lookout.ui.components.RequestBlock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.NewObject
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.YamlCreate
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Confirmed
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.ui.oidc.SignInFirst
import casa.nerds.lookout.ui.oidc.rememberSignIn
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.ui.components.rememberSheetCluster
import casa.nerds.lookout.ui.components.OnCluster
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.SheetTitle

/**
 * The confirmation of a creation: every document of the text with its dry run and the exact
 * request, then one screen lock for all, then each request in order with its result. Nothing is
 * sent unless every dry run passed, but for those that wait for a namespace of the text, and the first request that fails stops the rest; what was
 * created stays. Before anything is sent, leaving goes back to the text ([onBack]); after, the
 * sheet closes with its button only ([onDone]), and a created object opens with [onOpen]: both
 * are told whether every document was created.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmCreate(
  objects: List<NewObject>,
  write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent,
  /** Runs the requests of the batch as one operation confirmed by the device unlock: [ClusterData.confirmed]. */
  confirm: suspend (Proof?, suspend (Confirmed) -> Unit) -> Unit,
  /** The cluster [write] and [confirm] go to, which the sheet names. */
  cluster: StoredCluster?,
  onBack: () -> Unit,
  onOpen: (ObjectKey, all: Boolean) -> Unit,
  onDone: (all: Boolean) -> Unit,
) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val batch = remember(objects) { CreateBatch(objects) }
  var busy by remember { mutableStateOf(false) }
  // The cluster and the write the sheet opened with: what it names is where its change goes.
  val target = rememberSheetCluster(cluster)
  val send = remember { write }
  val confirmed = remember { confirm }
  var error by remember { mutableStateOf<Notice?>(null) }
  var checks by remember(batch) { mutableIntStateOf(0) }
  LaunchedEffect(batch, checks) { batch.check { action, dryRun -> send(action, dryRun, null) } }
  // Signed in again over this sheet: the documents are checked again by themselves.
  val signIn = rememberSignIn(target) {
    error = null
    if (!batch.started) checks++
  }
  val count = objects.size
  val title = if (count == 1) stringResource(R.string.create_title, objects[0].type.kind, objects[0].name) else pluralStringResource(R.plurals.create_title_many, count, count)

  // Once something was sent the sheet closes with its button only: a swipe would hide what was created and what was not.
  val pinned by rememberUpdatedState(busy || batch.started)
  val sheet = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned })
  Sheet(onDismissRequest = { if (!pinned) onBack() }, sheetState = sheet, marked = target) {
    // The buttons stay in view under the part that scrolls: a long request never hides them.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Selectable { SheetTitle(title) }
          OnCluster(target, namespace = objects.singleOrNull()?.namespace.orEmpty())
          if (count > 1) Text(stringResource(R.string.create_effect_many), style = MaterialTheme.typography.bodyMedium)
          Details(listOf(stringResource(if (count == 1) R.string.create_detail else R.string.create_detail_many)))
          objects.forEachIndexed { i, o -> DocumentBlock(o, batch.steps[i], batch.said[i], batch.requests[i], batch.created[i], count > 1) { batch.key(i)?.let { onOpen(it, batch.all) } } }
        }
      }
      val status =
        when {
          !batch.started && !batch.checked -> pluralStringResource(R.plurals.create_status_checking, count, count)
          !batch.started && batch.accepted && batch.later > 0 -> pluralStringResource(R.plurals.create_status_later, batch.later, batch.later)
          !batch.started && batch.accepted -> pluralStringResource(R.plurals.create_status_accepted, count, count)
          !batch.started -> batch.steps.count { it == CreateStep.REFUSED }.let { pluralStringResource(R.plurals.create_status_refused, it, it) }
          !batch.done -> stringResource(R.string.create_status_sending)
          batch.unconfirmed != null -> stringResource(R.string.create_status_unconfirmed, batch.createdCount, count, batch.unconfirmed!!)
          batch.failed == null -> pluralStringResource(R.plurals.create_status_done, count, count)
          else -> stringResource(R.string.create_status_partial, batch.createdCount, count, batch.failed!!)
        }
      // Stopped on the way: the text is still there to fix or to send again.
      val stopped = batch.failed != null || batch.unconfirmed != null
      val refused = !batch.started && batch.checked && !batch.accepted
      // An only document created is told with its Open button.
      if ((count > 1 || !batch.all) && (batch.started || signIn == null)) Selectable(enabled = refused || stopped) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (refused || stopped) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (signIn == null) error?.let { NoticeView(it) }
      if (!batch.started) {
        if (signIn != null) SignInFirst(signIn)
        else Button(
          enabled = !busy && batch.accepted,
          onClick = {
            busy = true
            error = null
            scope.launch {
              try {
                confirmed(requireUnlock(context, title, "", target)) { proof -> batch.send { action, dryRun -> send(action, dryRun, proof) } }
              } catch (e: Exception) {
                error = changeNotice(app, e, dryRun = false, recheck = false)
              } finally {
                busy = false
              }
            }
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
          Text(unlockTo(stringResource(R.string.create_kind_title)))
        }
        TextButton(onClick = onBack, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.create_back)) }
      } else if (batch.done) {
        if (stopped) Text(stringResource(R.string.create_text_kept), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { onDone(batch.all) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.drain_close)) }
        // The documents created are in the text too.
        if (stopped) TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.create_back)) }
      }
    }
  }
}

/** One document of several: what it creates and where, how far it is, and the request. An only one is named by the sheet, and tells its result alone. */
@Composable
private fun DocumentBlock(o: NewObject, step: CreateStep, said: String?, request: Sent?, created: String?, several: Boolean, onOpen: () -> Unit) {
  val content: @Composable ColumnScope.() -> Unit = {
    // The line over the button says how an only document goes until it has an answer of its own.
    if (several || step.answered) StepRow(o, step, said, created, several, onOpen)
    request?.caution?.let { CheckCaution(it) }
    // The request as the dry run checked it, else as it will be sent: the same method, path and body.
    RequestBlock(listOf(request ?: Sent("POST", o.path, YamlCreate.shown(o.obj))))
  }
  if (!several) return Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
  }
}

/** Whether the API server answered on this document, or could have. */
private val CreateStep.answered
  get() = this in setOf(CreateStep.REFUSED, CreateStep.CREATED, CreateStep.FAILED, CreateStep.UNCONFIRMED)

@Composable
private fun StepRow(o: NewObject, step: CreateStep, said: String?, created: String?, several: Boolean, onOpen: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(
      when (step) {
        CreateStep.ACCEPTED, CreateStep.CREATED -> Health.OK
        CreateStep.REFUSED, CreateStep.FAILED -> Health.FAIL
        CreateStep.UNCONFIRMED, CreateStep.NOT_SENT -> Health.WARN
        else -> Health.PENDING
      }
    )
    Column(Modifier.weight(1f)) {
      if (several) {
        Selectable { Text(listOfNotNull(o.namespace, o.name).joinToString("/"), fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
        Text("${o.type.kind} · " + stringResource(R.string.create_document, o.document, o.line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      val failing = step == CreateStep.REFUSED || step == CreateStep.FAILED
      Selectable(enabled = failing || step == CreateStep.UNCONFIRMED) {
        Text(
          when (step) {
            CreateStep.CHECKING -> stringResource(R.string.create_step_checking)
            CreateStep.ACCEPTED -> stringResource(R.string.create_step_accepted)
            CreateStep.LATER -> stringResource(R.string.create_step_later)
            CreateStep.REFUSED -> stringResource(R.string.create_step_refused, said.orEmpty())
            CreateStep.WAITING -> stringResource(R.string.create_step_waiting)
            CreateStep.SENDING -> stringResource(R.string.create_step_sending)
            CreateStep.CREATED -> stringResource(R.string.create_step_created, created ?: o.name)
            CreateStep.FAILED -> stringResource(R.string.create_step_failed, said.orEmpty())
            CreateStep.UNCONFIRMED -> stringResource(R.string.create_step_unconfirmed, said.orEmpty())
            CreateStep.NOT_SENT -> stringResource(R.string.create_step_not_sent)
          },
          style = MaterialTheme.typography.bodySmall,
          color = if (failing) MaterialTheme.colorScheme.error else if (step == CreateStep.UNCONFIRMED) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (step == CreateStep.CREATED) FilledTonalButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_open)) }
  }
}
