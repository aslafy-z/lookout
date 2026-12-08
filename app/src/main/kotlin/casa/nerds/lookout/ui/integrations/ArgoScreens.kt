package casa.nerds.lookout.ui.integrations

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoAppCounts
import casa.nerds.lookout.integrations.ArgoAppFilter
import casa.nerds.lookout.integrations.ArgoAppState
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.IntegrationWrites
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.objects.labelOf
import casa.nerds.lookout.ui.objects.roleOf
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The apps a filter keeps, and what each chip would show. */
private data class ArgoAppsView(val shown: List<ArgoApp>, val counts: ArgoAppCounts, val total: Int, val needLook: Int)

@Composable
fun ArgoAppsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val apps = app.data(cluster).argoApps
  var text by rememberSaveable { mutableStateOf("") }
  var states by rememberSaveable { mutableStateOf(emptySet<ArgoAppState>()) }
  var project by rememberSaveable { mutableStateOf<String?>(null) }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.argo_title), null, onBack)
    WhenOn(IntegrationKind.ARGO_CD) {
      FilterField(text, stringResource(R.string.argo_filter_placeholder)) { text = it }
      Box(Modifier.weight(1f)) {
        LoadContent(apps) { all ->
          val filter = ArgoAppFilter(states, project, text)
          val view by
            produceState<ArgoAppsView?>(null, all, filter) {
              value = withContext(Dispatchers.Default) { ArgoAppsView(Argo.filter(all, filter), Argo.counts(all, filter), all.size, all.count { Argo.rank(it) < 3 }) }
            }
          val v = view ?: return@LoadContent
          Column(Modifier.fillMaxSize()) {
            FilterChips(v.counts, states, project, onState = { states = if (it in states) states - it else states + it }, onProject = { project = if (project == it) null else it })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
              item {
                Text(
                  if (filter.isEmpty) stringResource(R.string.argo_summary, v.total, v.needLook) else stringResource(R.string.argo_summary_filtered, v.shown.size, v.total),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
              }
              if (v.shown.isEmpty()) item { Text(stringResource(R.string.argo_none_match), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
              // One flat list: a hairline between two apps, no card around any.
              itemsIndexed(v.shown, key = { _, a -> a.metadata.namespace + "/" + a.metadata.name }) { i, a ->
                Column {
                  if (i > 0) Hairline()
                  AppRow(a) { navigate(ArgoAppKey(a.metadata.namespace, a.metadata.name)) }
                }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * One app of the list: its name, with the width of the row to itself, its project (unless
 * [project] is false, on the project's own page) and namespace with the first thing Argo CD says
 * is wrong, and under them a pill for each of its two states that is not the good one. An
 * Unknown pill says whose it is, sync or health. [inset] is the room between the row's edge and
 * its text.
 */
@Composable
internal fun AppRow(a: ArgoApp, modifier: Modifier = Modifier, project: Boolean = true, inset: Dp = 4.dp, onClick: () -> Unit) {
  val why = Argo.conditions(a).firstOrNull { Argo.isError(it) }
  val sync = argoSyncLabel(a.sync)
  val health = argoHealthLabel(a.health)
  Column(modifier.fillMaxWidth().clip(Corners.inset).clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = inset, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
    Text(a.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.bodyLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    Text(
      listOfNotNull(why?.type, a.spec.project.takeIf { project && it.isNotEmpty() }, a.metadata.namespace).joinToString(" · "),
      style = MaterialTheme.typography.bodySmall,
      color = if (why != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
    if (sync != null || health != null) {
      Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sync != null) StatusPill(sync, healthOf(a.sync))
        if (health != null) StatusPill(health, healthOf(a.health))
      }
    }
  }
}

/** The sync and health states of an app with nothing to look at, as Argo CD names them. */
private const val SYNCED = "Synced"
private const val HEALTHY = "Healthy"

/** The state Argo CD gives to a sync or a health it cannot tell: the word alone does not say which. */
private const val UNKNOWN = "Unknown"

/** The [sync] state of an app in words when it is not the good one: Argo CD's own, and "Sync Unknown" for Unknown. */
@Composable
fun argoSyncLabel(sync: String): String? =
  when (sync) {
    SYNCED -> null
    UNKNOWN -> stringResource(R.string.argo_sync_unknown)
    else -> sync
  }

/** The [health] of an app in words when it is not the good one: Argo CD's own, and "Health Unknown" for Unknown. */
@Composable
fun argoHealthLabel(health: String): String? =
  when (health) {
    HEALTHY -> null
    UNKNOWN -> stringResource(R.string.argo_health_unknown)
    else -> health
  }

/** A chip per state, then one per project when the apps span several, each with the count it would show. */
@Composable
private fun FilterChips(counts: ArgoAppCounts, states: Set<ArgoAppState>, project: String?, onState: (ArgoAppState) -> Unit, onProject: (String) -> Unit) {
  LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items(ArgoAppState.entries, key = { "s-$it" }) { state ->
      val label =
        when (state) {
          ArgoAppState.OUT_OF_SYNC -> R.string.argo_filter_out_of_sync
          ArgoAppState.DEGRADED -> R.string.argo_filter_degraded
          ArgoAppState.ERROR -> R.string.argo_filter_error
          ArgoAppState.UNKNOWN -> R.string.argo_filter_unknown
          ArgoAppState.PROGRESSING -> R.string.argo_filter_progressing
        }
      Chip(stringResource(label, counts.states[state] ?: 0), state in states) { onState(state) }
    }
    items(counts.projects, key = { "p-${it.first}" }) { (name, count) -> Chip(stringResource(R.string.argo_filter_project, name, count), project == name) { onProject(name) } }
  }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label) },
    leadingIcon = if (selected) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) }) else null,
  )
}

@Composable
fun ArgoAppScreen(key: ArgoAppKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val argoApp =
    rememberRead("argo-app|${key.namespace}/${key.name}") {
      val version = KnownVersions.needed("Application", versionOf(KnownVersions.ARGO, "Application"))
      kube().get(IntegrationWrites.argoPath(version, key.namespace, key.name), ArgoApp.serializer())
    }
  val current = argoApp?.let { it.state.collectAsStateWithLifecycle().value.value }
  // The project lives in Argo CD's namespace, which may not be the app's: it is looked up by name.
  val projectName = current?.spec?.project.orEmpty()
  val projects =
    rememberRead("argo-project|$projectName") { if (projectName.isEmpty()) null else versionOf(ArgoProjects.GROUP, ArgoProjects.KIND)?.let { kube().raw(ArgoProjects.namedPath(it, projectName)) } }
      ?.let { it.state.collectAsStateWithLifecycle().value.value }
  var pending by remember { mutableStateOf<WriteAction?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val readOnly = cluster?.key in app.clusters.readOnly.collectAsStateWithLifecycle().value
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.name, stringResource(R.string.argo_app_subtitle), onBack, titleIsData = true)
    WhenOn(IntegrationKind.ARGO_CD) { Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f)) { ArgoAppContent(argoApp, projects, readOnly, navigate) { entry -> pending = WriteAction.ArgoRollback(key.namespace, key.name, entry.id, Argo.sources(entry).mapNotNull { it.revision }.joinToString(" ") { Argo.short(it) }) } }
    if (current != null) {
      // An app with several sources has a revision per source: Argo CD takes each source's own.
      val revision = if (current.spec.sources.isEmpty()) current.spec.source?.targetRevision else null
      val main = if (current.busy) WriteAction.ArgoTerminate(key.namespace, key.name) else WriteAction.ArgoSync(key.namespace, key.name, revision, current.spec.syncPolicy?.syncOptions.orEmpty())
      val actions =
        listOf(main, WriteAction.ArgoRefresh(key.namespace, key.name, hard = false), WriteAction.ArgoRefresh(key.namespace, key.name, hard = true)).map { action ->
          PageAction(stringResource(labelOf(action)), roleOf(action), primary = action == main, enabled = !readOnly) { pending = action }
        }
      ActionBar(actions, reason = if (readOnly) stringResource(R.string.read_only_reason) else null, notice = notice)
    }
    } }
  }
  val action = pending
  // Every write goes through the cluster's data layer, which refuses it on a read-only cluster.
  val data = cluster?.let { app.data(it) }
  if (action != null && data != null) {
    ConfirmWrite(action, app.clusters.nameOf(cluster), null, data::write) { message ->
      pending = null
      if (message != null) {
        notice = message
        scope.launch { argoApp?.refresh(Priority.USER) }
      }
    }
  }
}
