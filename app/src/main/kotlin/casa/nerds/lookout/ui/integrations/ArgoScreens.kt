package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.ModuleRead
import casa.nerds.lookout.ui.components.EmptyNote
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.IntegrationWrites
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.rowLine
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.objects.labelOf
import casa.nerds.lookout.ui.objects.roleOf
import casa.nerds.lookout.ui.theme.Mono
import androidx.compose.foundation.clickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Argo CD Applications as Now reads them: Now and the pages of Argo CD share one read. */
internal val ClusterData.argoRead: Resource<ModuleRead>
  get() = moduleTrouble.getValue(IntegrationKind.ARGO_CD)

/** The apps a filter keeps, and what each chip would show. */
private data class ArgoAppsView(val shown: List<ArgoApp>, val counts: ArgoAppCounts, val total: Int, val needLook: Int)

@Composable
fun ArgoAppsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val data = app.data(cluster)
  val apps = data.argoRead
  // The apps under way as their own watches tell them: a row follows its sync live.
  val live by data.moduleLive.getValue(IntegrationKind.ARGO_CD).collectAsStateWithLifecycle()
  var text by rememberSaveable { mutableStateOf("") }
  var states by rememberSaveable { mutableStateOf(emptySet<ArgoAppState>()) }
  var project by rememberSaveable { mutableStateOf<String?>(null) }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.argo_title), null, onBack)
    WhenOn(IntegrationKind.ARGO_CD) {
      FilterField(text, stringResource(R.string.argo_filter_placeholder)) { text = it }
      Box(Modifier.weight(1f)) {
        LoadContent(apps, navigate) { listed ->
          val all = (live.value ?: listed).of(ArgoModule).apps
          val filter = ArgoAppFilter(states, project, text)
          val view by
            produceState<ArgoAppsView?>(null, all, filter) {
              value = withContext(Dispatchers.Default) { ArgoAppsView(Argo.filter(all, filter), Argo.counts(all, filter), all.size, all.count { Argo.rank(it) < Argo.UNDER_WAY }) }
            }
          val v = view ?: return@LoadContent
          Column(Modifier.fillMaxSize()) {
            FilterChips(v.counts, states, project, onState = { states = if (it in states) states - it else states + it }, onProject = { project = if (project == it) null else it })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
              // No app at all: the note says it, a count of none would say it twice.
              if (v.total > 0) item {
                Text(
                  if (filter.isEmpty) stringResource(R.string.argo_summary, v.total, v.needLook) else stringResource(R.string.argo_summary_filtered, v.shown.size, v.total),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
              }
              if (v.shown.isEmpty()) {
                item {
                  if (filter.isEmpty) EmptyNote(stringResource(R.string.argo_none))
                  else
                    EmptyNote(stringResource(R.string.argo_none_match), action = stringResource(R.string.clear_filters)) {
                      text = ""
                      states = emptySet()
                      project = null
                    }
                }
              }
              // One flat list: a hairline between two apps, no card around any.
              itemsIndexed(v.shown, key = { _, a -> a.metadata.namespace + "/" + a.metadata.name }) { i, a ->
                Column {
                  if (i > 0) Hairline()
                  AppRow(a) { navigate(argoAppKey(a)) }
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
 * its text, [edge] how far the list's edges are past the row ([rowLine]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppRow(a: ArgoApp, modifier: Modifier = Modifier, project: Boolean = true, inset: Dp = 4.dp, edge: Dp = 16.dp, onClick: () -> Unit) {
  val why = Argo.conditions(a).firstOrNull { Argo.isError(it) }
  val sync = argoSyncLabel(a.sync)
  // While a sync runs, the line under the name tells it; Progressing there needs no pill too.
  val underWay = Argo.rank(a) == Argo.UNDER_WAY
  val health = argoHealthLabel(a.health)?.takeUnless { underWay && a.health == "Progressing" && !a.busy }
  Column(modifier.fillMaxWidth().rowLine(edge, Modifier.clickable(onClick = onClick)).heightIn(min = 56.dp).padding(horizontal = inset, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
    Text(a.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.bodyLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    Text(
      listOfNotNull(why?.type, a.spec.project.takeIf { project && it.isNotEmpty() }, a.metadata.namespace).joinToString(" · "),
      style = MaterialTheme.typography.bodySmall,
      color = if (why != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
    UnderWay(a)
    if (sync != null || health != null) {
      // Pills wrap whole at a large font, never cut mid-word.
      FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // What a sync under way is changing is as expected: its pills stay gray.
        if (sync != null) StatusPill(sync, if (underWay) Health.PENDING else healthOf(a.sync))
        if (health != null) StatusPill(health, if (underWay) Health.PENDING else healthOf(a.health))
      }
    }
  }
}

/**
 * What is under way on [a], in the first text color under its name, the time moving each
 * second: its sync while one is asked or runs ("Syncing · 4 of 15 · wave 1 · 23 s"), else for
 * how long it is Progressing. Nothing when the app is at rest.
 */
@Composable
private fun UnderWay(a: ArgoApp) {
  val sync = remember(a) { a.takeIf { it.busy }?.let(ArgoProgress::sync)?.takeIf { it.stage.running } }
  val progressing = sync == null && a.health == "Progressing"
  if (sync == null && !progressing) return
  val now = argoClock(running = true)
  val line =
    if (sync != null) argoUnderWayLine(sync.stage, sync.synced, sync.total, sync.step, sync.wave, sync.startedAt, now)
    else argoUnderWayLine(null, 0, 0, null, null, remember(a) { Argo.progressingSince(a) }, now)
  Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

/** The page of the app [a]. */
internal fun argoAppKey(a: ArgoApp): ObjectKey = ObjectKey("Application", a.metadata.namespace, a.metadata.name, KnownVersions.ARGO)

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
          ArgoAppState.IN_PROGRESS -> R.string.argo_filter_in_progress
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
