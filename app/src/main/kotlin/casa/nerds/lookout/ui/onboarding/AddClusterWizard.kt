package casa.nerds.lookout.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.navigation.LargeScreen
import casa.nerds.lookout.navigation.NavPlace
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.settings.AddConfigRow
import casa.nerds.lookout.ui.settings.ClusterPickRow
import casa.nerds.lookout.ui.settings.ImportNotice
import casa.nerds.lookout.ui.settings.rememberConfigImports
import casa.nerds.lookout.ui.settings.rememberUpdatesToggle
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.update.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The steps of each flow, in order, for the progress at the top; the guided flow's sign-in counts with its last step. */
private fun stepsOf(flow: String): List<Step> = if (flow == "B") listOf(Step.SOURCE, Step.LOOK, Step.SAFETY, Step.READY) else listOf(Step.SOURCE, Step.SETUP, Step.READY)

/**
 * Takes the kubeconfig picked, pasted, scanned or shared while the wizard is on its source step,
 * in place of the import sheet, and moves on to the step after it. Another kind of config is left
 * to the import sheet.
 */
@Composable
private fun TakeConfig(state: WizardState, next: Step) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val pending by app.intake.pending.collectAsStateWithLifecycle()
  val taking = state.step == Step.SOURCE
  DisposableEffect(taking) {
    OnboardingDesign.taking.value = taking
    onDispose { OnboardingDesign.taking.value = false }
  }
  LaunchedEffect(pending, taking) {
    val incoming = pending ?: return@LaunchedEffect
    val text = incoming.text ?: return@LaunchedEffect
    if (!taking || PastedConfig.of(text) != PastedConfig.KUBECONFIG) return@LaunchedEffect
    val preview = withContext(Dispatchers.Default) { ConfigPreview.of(text) }
    app.intake.pending.compareAndSet(incoming, null)
    if (preview is ConfigPreview.Kube) {
      state.load(preview)
      state.step = next
    }
  }
}

/**
 * The add-cluster wizard on a screen of its own (flows A and B): a progress line at the top, the
 * step, and its one main action at the foot. [onDemo] offers the demo among the sources;
 * [onClose] leaves from the first step.
 */
@Composable
fun FullScreenWizard(mode: WizardMode, flow: String, onDemo: (() -> Unit)?, onClose: () -> Unit, onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val state = remember { WizardState() }
  val scope = rememberCoroutineScope()
  val steps = stepsOf(flow)
  CoversApp()
  TakeConfig(state, if (flow == "B") Step.LOOK else Step.SETUP)
  val back: () -> Unit = {
    when (state.step) {
      Step.SOURCE -> onClose()
      Step.SETUP -> state.reset()
      Step.LOOK -> if (state.page > 0) state.page-- else state.reset()
      Step.SAFETY -> state.step = Step.LOOK
      Step.SIGN_IN, Step.READY -> Unit
    }
  }
  BackHandler(enabled = state.step != Step.SIGN_IN && state.step != Step.READY) { back() }

  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { LargeScreen.of(it.width.toDp(), it.height.toDp()) } }
  val width = if (window.nav == NavPlace.PHONE) Modifier.fillMaxWidth() else Modifier.widthIn(max = WIDTH)
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
      Column(width.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          if (state.step != Step.SIGN_IN && state.step != Step.READY) {
            IconButton(onClick = back) {
              val closes = state.step == Step.SOURCE && mode == WizardMode.SWITCHER
              Icon(painterResource(if (closes) R.drawable.ic_close else R.drawable.ic_back), contentDescription = stringResource(if (closes) R.string.drain_close else R.string.back))
            }
          } else Spacer(Modifier.size(48.dp))
          Progress(steps.indexOf(if (state.step == Step.SIGN_IN) Step.READY else state.step), steps.size, Modifier.weight(1f).padding(horizontal = 12.dp))
          Spacer(Modifier.size(48.dp))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          when (state.step) {
            Step.SOURCE -> SourceStep(state, onDemo)
            Step.SETUP -> SetupStep(state)
            Step.LOOK -> LookStep(state)
            Step.SAFETY -> SafetyStep(state)
            Step.SIGN_IN -> SignInStep(state)
            Step.READY -> ReadyStep(state, mode)
          }
        }
        val count = state.drafts.size
        val action: Pair<String, () -> Unit>? =
          when (state.step) {
            Step.SOURCE -> null
            Step.SETUP, Step.SAFETY ->
              pluralStringResource(R.plurals.aw_add, count, count) to {
                scope.launch {
                  state.add(app)
                  if (state.failure == null) state.step = if (flow == "B" && signInsOf(app, state).isNotEmpty()) Step.SIGN_IN else Step.READY
                }
                Unit
              }
            Step.LOOK -> stringResource(if (state.page < count - 1) R.string.aw_next_cluster else R.string.onboarding_next) to { if (state.page < count - 1) state.page++ else state.step = Step.SAFETY }
            Step.SIGN_IN -> stringResource(R.string.onboarding_next) to { state.step = Step.READY }
            Step.READY -> stringResource(if (mode == WizardMode.FIRST_RUN) R.string.onboarding_open else R.string.aw_done) to onDone
          }
        if (action != null) {
          Hairline()
          Button(onClick = action.second, enabled = !state.busy, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 56.dp)) { Text(action.first) }
        }
      }
    }
  }
}

/** The width of the wizard on a large screen: a sheet's. */
private val WIDTH = 560.dp

/** How far along the wizard is: one segment a step, the done ones filled. */
@Composable
private fun Progress(at: Int, of: Int, modifier: Modifier = Modifier) {
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    repeat(of) { i ->
      Box(Modifier.weight(1f).height(4.dp).background(if (i <= at) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, Corners.pill))
    }
  }
}

@Composable
private fun StepHead(title: String, text: String?) {
  Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, style = MaterialTheme.typography.headlineMedium)
    if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** Where the config comes from: a file, the clipboard, QR codes, or the demo. */
@Composable
private fun ColumnScope.SourceStep(state: WizardState, onDemo: (() -> Unit)?) {
  val imports = rememberConfigImports { state.notice = it }
  StepHead(stringResource(R.string.settings_add_cluster), stringResource(R.string.aw_source_text))
  SourceTile(R.drawable.ic_file, stringResource(R.string.aw_source_file), stringResource(R.string.aw_source_file_text), imports.pickKubeconfig)
  SourceTile(R.drawable.ic_paste, stringResource(R.string.fleet_paste), stringResource(R.string.aw_source_paste_text)) { imports.paste(null) }
  SourceTile(R.drawable.ic_scan, stringResource(R.string.aw_source_scan), stringResource(R.string.aw_source_scan_text)) { imports.scan(null) }
  if (onDemo != null) SourceTile(R.drawable.ic_explore, stringResource(R.string.demo_offer_title), stringResource(R.string.aw_source_demo_text), onDemo)
  state.notice?.let { ImportNotice(it) }
  Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    Text(stringResource(R.string.aw_source_sign_in), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** Flow A: every context of the config on one page, each a card with its name, color, read-only switch and sign-in. */
@Composable
private fun SetupStep(state: WizardState) {
  val count = state.drafts.size
  StepHead(pluralStringResource(R.plurals.aw_setup_title, count, count), stringResource(R.string.aw_setup_text))
  state.drafts.forEach { SetupCard(it, foldable = count > 1) }
  state.failure?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
}

/** Flow B: one context at a time, its color and name, with what the color does shown live. */
@Composable
private fun LookStep(state: WizardState) {
  val d = state.drafts.getOrNull(state.page) ?: return
  val count = state.drafts.size
  StepHead(stringResource(R.string.aw_look_title), stringResource(R.string.aw_look_text))
  if (count > 1) Text(stringResource(R.string.onboarding_progress, state.page + 1, count), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
  LivePreview(d)
  Spacer(Modifier.height(4.dp))
  ColorChoice(d.color, { d.color = it }, large = true)
  WizardField(d.name, { d.name = it }, stringResource(R.string.cluster_rename_name), supporting = if (d.name != d.line.name) stringResource(R.string.aw_context, d.line.name) else stringResource(R.string.aw_name_text))
  DraftProblem(d)
}

/** Flow B: the read-only switch of each context, "Act as" folded, and what will ask for a sign-in. */
@Composable
private fun SafetyStep(state: WizardState) {
  StepHead(stringResource(R.string.aw_safety_title), stringResource(R.string.aw_safety_text))
  Column {
    FlatRows(state.drafts) { d ->
      SwitchRow(d.name.ifBlank { d.line.name }, d.readOnly, { d.readOnly = it }, supporting = stringResource(if (d.readOnly) R.string.aw_read_only_short else R.string.aw_changes_short), titleStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = Mono), inset = false)
    }
  }
  state.drafts.firstOrNull()?.let { ActAsFold(it) }
  val signing = state.drafts.filter { it.signsIn }
  if (signing.isNotEmpty()) {
    Text(stringResource(R.string.aw_safety_sign_in, signing.joinToString { it.name.ifBlank { it.line.name } }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  state.failure?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
}

/** The clusters just added that sign in at an issuer or a cloud. */
private fun signInsOf(app: LookoutApplication, state: WizardState) = app.clusters.clusters.value.filter { it.key in state.added && (it.cloud != null || it.oidcIssuer != null) }

/** Flow B: the clusters just added that need a sign-in, each with its button. */
@Composable
private fun SignInStep(state: WizardState) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  StepHead(stringResource(R.string.oidc_sign_in), stringResource(R.string.aw_sign_in_text))
  Column { FlatRows(clusters.filter { it.key in state.added && (it.cloud != null || it.oidcIssuer != null) }) { c -> ClusterPickRow(c, false, radio = false) {} } }
}

/**
 * The end: what was added (the one to open first when there is a choice, a sign-in where one is
 * needed), the talosconfig, and on the first run the device's own choices: the lock and updates.
 */
@Composable
private fun ReadyStep(state: WizardState, mode: WizardMode) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val added = clusters.filter { it.key in state.added }
  val imports = rememberConfigImports { state.notice = it }
  Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.primaryContainer, Corners.pill), contentAlignment = Alignment.Center) {
    Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
  }
  StepHead(pluralStringResource(R.plurals.aw_ready_title, added.size, added.size), stringResource(if (added.size > 1) R.string.aw_ready_pick else R.string.aw_ready_text))
  val choice = added.count { it.problem == null } > 1
  Column { FlatRows(added) { c -> ClusterPickRow(c, c == selected, radio = choice) { app.clusters.select(c) } } }
  Hairline()
  AddConfigRow(stringResource(R.string.config_talos), stringResource(R.string.aw_talos_text), onFile = { imports.pickTalosconfig(null) }, onPaste = { imports.paste(null) }, onScan = { imports.scan(null) })
  state.notice?.let { ImportNotice(it) }
  if (mode == WizardMode.FIRST_RUN) {
    SectionTitle(stringResource(R.string.aw_this_device))
    LockSettings()
    val channel = app.updates.installed.channel.takeIf { app.updates.available }
    if (channel != null) {
      val enabled by app.updates.enabled.collectAsStateWithLifecycle()
      SwitchRow(stringResource(R.string.updates_setting), enabled, rememberUpdatesToggle(), supporting = stringResource(if (channel == Channel.EDGE) R.string.onboarding_updates_edge else R.string.onboarding_updates_stable))
    }
  }
}

/**
 * Flow C: the same wizard in sheets over the app, from the switcher or the demo's welcome: where
 * the config comes from, then its clusters on cards, then Add. The sign-ins ask after, in the
 * sheets that already ask after an import. Hidden while a scan is open, which it gives way to.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SheetWizard(onClose: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val state = remember { WizardState() }
  val scope = rememberCoroutineScope()
  val scanning = app.intake.scan.collectAsStateWithLifecycle().value != null
  TakeConfig(state, Step.SETUP)
  if (scanning) return
  Sheet(onDismissRequest = onClose, sheetState = rememberSheetState()) {
    androidx.compose.runtime.CompositionLocalProvider(LocalOnSheet provides true) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.step == Step.SOURCE) SourceStep(state, null) else SetupStep(state)
      }
      if (state.step == Step.SETUP) {
        val count = state.drafts.size
        Button(
          onClick = {
            scope.launch {
              state.add(app, askNow = true)
              if (state.failure == null) onClose()
            }
          },
          enabled = !state.busy,
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text(pluralStringResource(R.plurals.aw_add, count, count)) }
        TextButton(onClick = { state.reset() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.back)) }
      }
    }
    }
  }
}
