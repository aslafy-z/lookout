package casa.nerds.lookout.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.cloud.rememberSignInStatus
import casa.nerds.lookout.ui.cloud.short
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.ClusterColorChoice
import casa.nerds.lookout.ui.components.ColorDot
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.deviceFixes
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.settings.ClusterAnswer
import casa.nerds.lookout.ui.settings.ClusterIntegrations
import casa.nerds.lookout.ui.settings.ClusterPickRow
import casa.nerds.lookout.ui.settings.ImportNotice
import casa.nerds.lookout.ui.settings.PhoneIdentityLink
import casa.nerds.lookout.ui.settings.rememberConfigImports
import casa.nerds.lookout.ui.settings.rememberUpdatesToggle
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.update.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The first run: a welcome, where the kubeconfig comes from, the clusters found in it, then the
 * clusters added, the first one tried. The demo leaves it at once. Everything it sets is in
 * Settings afterwards. [onDone] opens the app.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm: FirstRunViewModel = viewModel { FirstRunViewModel(app) }
  val scope = rememberCoroutineScope()
  val demo: () -> Unit = {
    scope.launch {
      app.clusters.addDemo()
      onDone()
    }
  }

  TakeKubeconfig(vm)
  BackHandler(enabled = vm.step.back(vm.added.isNotEmpty()) != null) { vm.back() }
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
      // On a window wider than a phone held upright the pages keep a sheet's width, in the middle: no row runs edge to edge.
      Box(Modifier.widthIn(max = PAGE_WIDTH).fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing)) {
        // Each page starts at its top.
        key(vm.step) {
          when (vm.step) {
            FirstRunStep.WELCOME -> Welcome(onAdd = vm::chooseSource, onDemo = demo)
            FirstRunStep.SOURCE -> SourcePage(vm, demo)
            FirstRunStep.FOUND -> FoundPage(vm)
            FirstRunStep.ADDED -> AddedPage(vm, onDone)
          }
        }
      }
    }
  }
}

/** The most width a page takes: a sheet's. */
private val PAGE_WIDTH = 560.dp

/**
 * A kubeconfig picked, pasted, scanned or shared goes to the first run in place of the import
 * sheet, which keeps the other configs and what cannot be read.
 */
@Composable
private fun TakeKubeconfig(vm: FirstRunViewModel) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val pending by app.intake.pending.collectAsStateWithLifecycle()
  LaunchedEffect(pending) {
    val incoming = pending ?: return@LaunchedEffect
    val text = incoming.text ?: return@LaunchedEffect
    val preview = withContext(Dispatchers.Default) { if (PastedConfig.of(text) == PastedConfig.KUBECONFIG) ConfigPreview.of(text) else null }
    if (preview is ConfigPreview.Kube) {
      vm.take(preview)
      app.intake.pending.compareAndSet(incoming, null)
    }
  }
}

/** A page of the first run: [content] scrolls over [foot], which holds its main action. [onBack] adds the arrow. */
@Composable
internal fun Page(onBack: (() -> Unit)? = null, foot: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  Column(Modifier.fillMaxSize()) {
    if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.padding(4.dp)) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), content = content)
    if (foot != null) {
      Hairline()
      Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = foot)
    }
  }
}

@Composable
private fun PageTitle(title: String, text: String?, modifier: Modifier = Modifier) {
  Column(modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** Where the kubeconfig comes from, one way a row. */
@Composable
private fun SourcePage(vm: FirstRunViewModel, onDemo: () -> Unit) {
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }
  Page(onBack = vm::back) {
    PageTitle(stringResource(R.string.settings_add_cluster), stringResource(R.string.first_run_source_text))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SourceCard(R.drawable.ic_file, stringResource(R.string.first_run_file), stringResource(R.string.first_run_file_text), imports.pickKubeconfig)
      SourceCard(R.drawable.ic_paste, stringResource(R.string.fleet_paste), stringResource(R.string.first_run_paste_text)) { imports.paste(null) }
      SourceCard(R.drawable.ic_scan, stringResource(R.string.first_run_scan), stringResource(R.string.first_run_scan_text)) { imports.scan(null) }
      SourceCard(R.drawable.ic_explore, stringResource(R.string.demo_offer_title), stringResource(R.string.first_run_demo_text), onDemo)
    }
    notice?.let { ImportNotice(it) }
    Text(stringResource(R.string.first_run_sign_in_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
  }
}

@Composable
private fun SourceCard(@DrawableRes icon: Int, title: String, text: String, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clip(Corners.card).background(MaterialTheme.colorScheme.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, Corners.pill), contentAlignment = Alignment.Center) {
      Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
  }
}

/** Every cluster of the kubeconfig, ticked: what is unticked is not stored, credentials included. */
@Composable
private fun FoundPage(vm: FirstRunViewModel) {
  var editing by remember { mutableStateOf<FoundCluster?>(null) }
  val ticked = vm.found.count { it.ticked }
  Page(
    onBack = vm::back,
    foot = {
      Button(onClick = vm::add, enabled = ticked > 0 && !vm.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(if (ticked == 0) stringResource(R.string.settings_add_cluster) else pluralStringResource(R.plurals.first_run_add, ticked, ticked))
      }
    },
  ) {
    PageTitle(pluralStringResource(R.plurals.first_run_found, vm.found.size, vm.found.size), stringResource(R.string.settings_add_text))
    vm.note?.let { ImportNotice(it.text()) }
    FlatRows(vm.found) { cluster -> FoundRow(cluster) { editing = cluster } }
    Hairline()
    // The way past an exec plugin Lookout does not know, under the rows it keeps out.
    if (vm.found.any { it.execProgram != null }) PhoneIdentityLink()
    Box(Modifier.padding(vertical = 16.dp).background(MaterialTheme.colorScheme.surfaceContainer, Corners.card).padding(horizontal = 12.dp, vertical = 4.dp)) {
      SwitchRow(stringResource(R.string.first_run_read_only), vm.readOnly, { vm.readOnly = it }, supporting = stringResource(R.string.first_run_read_only_text))
    }
    vm.failure?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 16.dp)) }
  }
  editing?.let { cluster -> EditDialog(cluster) { editing = null } }
}

@Composable
private fun FoundRow(cluster: FoundCluster, onEdit: () -> Unit) {
  val secondary = MaterialTheme.colorScheme.onSurfaceVariant
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(
      Modifier.weight(1f).clip(Corners.inset).toggleable(value = cluster.ticked, enabled = cluster.opens, role = Role.Checkbox) { cluster.ticked = it }.heightIn(min = 56.dp).padding(vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(checked = cluster.ticked, onCheckedChange = null, enabled = cluster.opens)
      if (cluster.opens) ColorDot(cluster.color, size = 16.dp)
      Column(Modifier.weight(1f)) {
        Text(cluster.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        val auth = cluster.auth
        when {
          cluster.execProgram != null -> Text(stringResource(R.string.context_unknown_plugin, cluster.execProgram), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
          !cluster.opens -> {
            cluster.line.problem?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            cluster.line.fix?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = secondary) }
          }
          !cluster.ticked -> Text(stringResource(R.string.first_run_not_added), style = MaterialTheme.typography.bodySmall, color = secondary)
          auth is Auth.Cloud -> Text(stringResource(R.string.context_cloud_sign_in, auth.plugin.provider.short()), style = MaterialTheme.typography.bodySmall, color = secondary)
          auth is Auth.Oidc -> Text(stringResource(R.string.context_sign_in), style = MaterialTheme.typography.bodySmall, color = secondary)
          else -> cluster.line.where?.let { Text(it.substringAfter("://"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
        }
        if (cluster.ticked) {
          cluster.line.way?.cautions?.forEach { Caution(it) }
          cluster.line.way?.told?.forEach { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = secondary) }
        }
      }
    }
    if (cluster.opens) {
      IconButton(onClick = onEdit) { Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.cluster_edit, cluster.name), tint = secondary, modifier = Modifier.size(20.dp)) }
    }
  }
}

/** The name and the color [cluster] takes once added. An empty name goes back to the context's. */
@Composable
private fun EditDialog(cluster: FoundCluster, onDismiss: () -> Unit) {
  var name by remember { mutableStateOf(cluster.name) }
  var color by remember { mutableStateOf(cluster.color) }
  val save = {
    cluster.name = name.trim().ifEmpty { cluster.line.name }
    cluster.color = color
    onDismiss()
  }
  PaneDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.first_run_edit_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text(stringResource(R.string.cluster_rename_name)) },
          placeholder = { Text(cluster.line.name) },
          supportingText = if (name.trim() == cluster.line.name) null else ({ Text(stringResource(R.string.first_run_context, cluster.line.name)) }),
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
          keyboardActions = KeyboardActions(onDone = { save() }),
          modifier = Modifier.fillMaxWidth(),
        )
        ClusterColorChoice(color) { color = it }
      }
    },
    confirmButton = { TextButton(onClick = save) { Text(stringResource(R.string.cluster_pool_label_save)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.write_cancel)) } },
  )
}

/** The clusters added, the one in use tried, and what can be set now or never. */
@Composable
private fun AddedPage(vm: FirstRunViewModel, onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val added = clusters.filter { it.key in vm.added }
  val inUse = added.firstOrNull { it == selected }
  val tried = inUse?.let { rememberTry(it) }
  Page(
    foot = {
      Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(inUse?.let { stringResource(R.string.first_run_open, clusterName(it)) } ?: stringResource(R.string.onboarding_open), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
      }
      if (tried?.failure != null) TextButton(onClick = vm::chooseSource, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.config_add_kube)) }
    }
  ) {
    PageTitle(pluralStringResource(R.plurals.first_run_added, added.size, added.size), if (added.size > 1) stringResource(R.string.first_run_pick) else null, Modifier.padding(top = 24.dp))
    FlatRows(added) { cluster ->
      val mine = tried.takeIf { cluster == inUse }
      Column {
        ClusterPickRow(cluster, cluster == selected, radio = added.size > 1, answer = mine?.answer) { app.clusters.select(cluster) }
        if (mine?.failure != null) NoticeView(mine.failure.toNotice(Scope.SECTION), Modifier.padding(bottom = 8.dp), fixes = deviceFixes(LocalContext.current) + (Fix.RETRY to mine.retry))
      }
    }
    Hairline()
    SectionTitle(stringResource(R.string.config_optional), Modifier.padding(top = 16.dp))
    // Nothing is known of a cluster that waits for a sign-in, Talos included.
    if (inUse != null && tried != null) TalosRow(inUse)
    LockSettings()
    Hairline()
    UpdatesRow()
  }
}

/** A cluster that is tried: what it says ([answer], null once it failed), why it does not answer ([failure]) and how to [retry]. */
private class Try(val answer: ClusterAnswer?, val failure: ReadFailure?, val retry: () -> Unit)

/** What [cluster] says when it is tried: its version and how many nodes, or why it does not answer. Null while it waits for a sign-in. */
@Composable
private fun rememberTry(cluster: StoredCluster): Try? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val signIn = rememberSignInStatus(cluster)
  if (signIn?.needsSignIn(System.currentTimeMillis() / 1000) == true) return null
  return key(cluster.key) {
    val data = app.data(cluster)
    val version by data.version.collectOnPage()
    val nodes by data.nodes.collectOnPage()
    val scope = rememberCoroutineScope()
    val answered = version.value
    val failed = version.error
    Try(
      answer =
        when {
          answered != null -> ClusterAnswer.Answers(listOfNotNull(stringResource(R.string.first_run_answers, answered), nodes.value?.let { pluralStringResource(R.plurals.kp_nodes, it.size, it.size) }).joinToString(" · "))
          failed == null || version.refreshing -> ClusterAnswer.Trying
          else -> null
        },
      failure = failed.takeIf { answered == null },
      retry = { scope.launch { data.refresh(data.version, data.nodes) } },
    )
  }
}

/**
 * The talosconfig of [cluster], offered once it may run Talos (a node reports it, or the nodes
 * cannot be read), or the context paired with it.
 */
@Composable
private fun TalosRow(cluster: StoredCluster) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val configs by app.talos.configs.collectAsStateWithLifecycle()
  val known by app.integrations.known.collectAsStateWithLifecycle()
  val paired = configs.firstOrNull { it.key == pairs[cluster.key] }
  if (paired == null && !ClusterIntegrations.of(cluster.key, cluster.key, known).mayRunTalos) return
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.first_run_talos, clusterName(cluster)), style = MaterialTheme.typography.titleMedium)
      Text(if (paired != null) stringResource(R.string.fleet_talos_paired, paired.context) else stringResource(R.string.first_run_talos_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (paired == null) {
      Box {
        var open by remember { mutableStateOf(false) }
        fun choose(way: () -> Unit) {
          open = false
          way()
        }
        FilledTonalButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.import_add)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
          DropdownMenuItem(text = { Text(stringResource(R.string.config_file)) }, onClick = { choose { imports.pickTalosconfig(cluster.key) } })
          DropdownMenuItem(text = { Text(stringResource(R.string.fleet_paste)) }, onClick = { choose { imports.paste(cluster.key) } })
          DropdownMenuItem(text = { Text(stringResource(R.string.import_scan)) }, onClick = { choose { imports.scan(cluster.key) } })
        }
      }
    }
  }
  notice?.let { ImportNotice(it) }
  Hairline()
}

/** Automatic updates, on a build installed outside an app store, which has a release channel to follow. */
@Composable
private fun UpdatesRow() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val channel = app.updates.installed.channel.takeIf { app.updates.available } ?: return
  val enabled by app.updates.enabled.collectAsStateWithLifecycle()
  SwitchRow(stringResource(R.string.updates_setting), enabled, rememberUpdatesToggle(), supporting = stringResource(if (channel == Channel.EDGE) R.string.onboarding_updates_edge else R.string.onboarding_updates_stable))
  Hairline()
}
