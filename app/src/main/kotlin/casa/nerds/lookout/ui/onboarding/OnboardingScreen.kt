package casa.nerds.lookout.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import casa.nerds.lookout.navigation.NavPlace
import casa.nerds.lookout.navigation.LargeScreen
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Mark
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.settings.AddConfigRow
import casa.nerds.lookout.ui.settings.ClusterIntegrations
import casa.nerds.lookout.ui.settings.ClusterPickRow
import casa.nerds.lookout.ui.settings.DemoOfferRow
import casa.nerds.lookout.ui.settings.PhoneIdentityLink
import casa.nerds.lookout.ui.settings.ImportNotice
import casa.nerds.lookout.ui.settings.rememberConfigImports
import casa.nerds.lookout.ui.settings.rememberUpdatesToggle
import casa.nerds.lookout.update.Channel
import kotlinx.coroutines.launch

private const val STEPS = 2

/**
 * The first run of the flow picked for design study AW1 ([OnboardingDesign]): "A" and "B" a
 * welcome, then the add-cluster wizard on its own screen; "C" the demo opened at once, with a
 * welcome sheet over it; "0" the introduction of main.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
  val option by OnboardingDesign.option.collectAsStateWithLifecycle()
  when (option) {
    "A", "B" -> WelcomeThenWizard(option, onDone)
    "C" -> DemoFirst(onDone)
    else -> MainOnboarding(onDone)
  }
}

@Composable
private fun WelcomeThenWizard(flow: String, onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  var welcome by rememberSaveable { mutableStateOf(true) }
  val demo: () -> Unit = {
    scope.launch {
      app.clusters.addDemo()
      onDone()
    }
  }
  if (welcome) {
    if (flow == "B") WelcomeB(onAdd = { welcome = false }, onDemo = demo) else WelcomeA(onAdd = { welcome = false }, onDemo = demo)
  } else FullScreenWizard(WizardMode.FIRST_RUN, flow, onDemo = demo, onClose = { welcome = true }, onDone = onDone)
}

/** Flow C: the demo opens behind the welcome; adding a cluster opens the wizard's sheets over it. */
@Composable
private fun DemoFirst(onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  LaunchedEffect(Unit) { app.clusters.addDemo() }
  WelcomeSheetC(
    onAdd = {
      onDone()
      OnboardingDesign.wizard.value = true
    },
    onLook = onDone,
  )
}

/**
 * The introduction: what stands between an install and a cluster, in two steps. The first adds
 * a kubeconfig and, for a Talos cluster, its talosconfig; the second holds the two choices that
 * are a person's to make before the first use, the app lock and automatic updates. Both can be
 * left as they are, and everything here is in Settings afterwards. [onDone] runs after the
 * second step.
 */
@Composable
private fun MainOnboarding(onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  var step by rememberSaveable { mutableIntStateOf(0) }
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()

  BackHandler(enabled = step > 0) { step-- }
  // On a window larger than a phone the steps keep a sheet's width, in the middle: no row runs edge to edge.
  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { LargeScreen.of(it.width.toDp(), it.height.toDp()) } }
  val width = if (window.nav == NavPlace.PHONE) Modifier.fillMaxWidth() else Modifier.widthIn(max = STEPS_WIDTH)
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
      Column(width.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing)) {
        // The rows keep 4 dp of their own, as in Settings, so their text sits on the 16 dp gutter.
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 24.dp, bottom = 16.dp)) {
          if (step == 0) ClusterStep() else PhoneStep()
        }
        Hairline()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          if (step == 0) Text(stringResource(R.string.onboarding_progress, step + 1, STEPS), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          else TextButton(onClick = { step-- }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.back)) }
          Spacer(Modifier.weight(1f))
          when {
            step > 0 -> Button(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.onboarding_open)) }
            // Without a cluster the step still offers one: the button that moves on steps back, so File stays the main action.
            clusters.isEmpty() -> FilledTonalButton(onClick = { step++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.onboarding_skip)) }
            else -> Button(onClick = { step++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.onboarding_next)) }
          }
        }
      }
    }
  }
}

/** The width of the steps on a large screen: a sheet's. */
private val STEPS_WIDTH = 560.dp

@Composable
private fun StepTitle(title: String, text: String? = null) {
  Column(Modifier.padding(horizontal = 4.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, style = MaterialTheme.typography.headlineMedium)
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A kubeconfig, the cluster to open first once there is a choice, then the talosconfig of that cluster when it may run Talos. */
@Composable
private fun ColumnScope.ClusterStep() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val talosConfigs by app.talos.configs.collectAsStateWithLifecycle()
  val known by app.integrations.known.collectAsStateWithLifecycle()
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }
  val paired = talosConfigs.firstOrNull { it.key == pairs[selected?.key] }
  val scope = rememberCoroutineScope()

  Mark(32.dp, Modifier.padding(start = 4.dp, bottom = 16.dp))
  StepTitle(stringResource(R.string.settings_add_cluster), stringResource(R.string.settings_add_text))
  if (clusters.isNotEmpty()) {
    // A choice only when there is one: with a single cluster that opens, the list just tells.
    val choice = clusters.count { it.problem == null } > 1
    SectionTitle(stringResource(if (choice) R.string.onboarding_pick else R.string.settings_clusters), Modifier.padding(horizontal = 4.dp))
    if (choice) Text(stringResource(R.string.onboarding_pick_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
    FlatRows(clusters) { c -> ClusterPickRow(c, c == selected, radio = choice) { app.clusters.select(c) } }
    // Its rows open no page here: the way past an exec plugin Lookout does not know shows under them.
    if (clusters.any { it.execPlugin }) PhoneIdentityLink()
    Hairline()
  }
  notice?.let { ImportNotice(it) }
  AddConfigRow(
    stringResource(R.string.config_kube),
    "",
    onFile = imports.pickKubeconfig,
    onPaste = { imports.paste(null) },
    onScan = { imports.scan(null) },
    primary = clusters.isEmpty(),
  )
  Hairline()
  // A talosconfig is paired with the cluster in use, and offered once that cluster may run Talos
  // (a node reports it, or the nodes cannot be read) or has one already. The demo reaches no
  // machine: it never takes one.
  val talos = selected?.let { c -> !c.demo && (paired != null || ClusterIntegrations.of(c.key, c.key, known).mayRunTalos) } == true
  if (talos) {
    AddConfigRow(
      stringResource(R.string.config_talos),
      if (paired != null) stringResource(R.string.fleet_talos_paired, paired.context) else stringResource(R.string.config_optional),
      onFile = { imports.pickTalosconfig(null) },
      onPaste = { imports.paste(null) },
      onScan = { imports.scan(null) },
    )
    Hairline()
  }
  if (clusters.none { it.demo }) {
    DemoOfferRow { scope.launch { app.clusters.addDemo() } }
    Hairline()
  }
}

/** The app lock, and automatic updates on a build installed outside an app store, which has a release channel to follow. */
@Composable
private fun ColumnScope.PhoneStep() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val channel = app.updates.installed.channel.takeIf { app.updates.available }
  StepTitle(stringResource(if (channel != null) R.string.onboarding_phone_title else R.string.lock_section))
  LockSettings()
  Hairline()
  if (channel != null) {
    val enabled by app.updates.enabled.collectAsStateWithLifecycle()
    val toggle = rememberUpdatesToggle()
    SwitchRow(stringResource(R.string.updates_setting), enabled, toggle, supporting = stringResource(if (channel == Channel.EDGE) R.string.onboarding_updates_edge else R.string.onboarding_updates_stable))
    Hairline()
  }
}
