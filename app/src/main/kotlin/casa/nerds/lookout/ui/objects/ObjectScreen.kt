package casa.nerds.lookout.ui.objects

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.ClaimGrowth
import casa.nerds.lookout.kube.Command
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.EventBursts
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.ui.events.EventUnder
import casa.nerds.lookout.ui.events.burstObjects
import casa.nerds.lookout.ui.events.entriesOf
import casa.nerds.lookout.ui.events.target
import casa.nerds.lookout.kube.Made
import casa.nerds.lookout.kube.PullLogins
import casa.nerds.lookout.kube.Right
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Changes
import casa.nerds.lookout.ui.components.LocalOpens
import casa.nerds.lookout.ui.components.rememberCreateOff
import casa.nerds.lookout.ui.components.rememberOpens
import casa.nerds.lookout.ui.integrations.CommandSheet
import casa.nerds.lookout.ui.integrations.PageAround
import casa.nerds.lookout.ui.logs.crashLine
import casa.nerds.lookout.ui.logs.crashLogs
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.kube.HostPorts
import casa.nerds.lookout.kube.ImageKept
import casa.nerds.lookout.kube.PodRoom
import casa.nerds.lookout.kube.PodRooms
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.navigation.LiveEdit
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.navigation.openedByTap
import casa.nerds.lookout.navigation.LocalReopened
import casa.nerds.lookout.ui.components.PageSkeleton
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.machines.rememberVolumeFiles
import casa.nerds.lookout.ui.components.SectionTitle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.rememberChanges
import casa.nerds.lookout.ui.components.rememberLogsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.copyToClipboard
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.CrashedRun
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.LogTarget
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.NetworkPolicyPages
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.SilencedAlertsKey
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.ui.logs.podLogs
import casa.nerds.lookout.ui.logs.workloadLogs
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.ClaimMetrics
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.PodMetrics
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.MetricsSource
import casa.nerds.lookout.ui.components.metricsSource
import casa.nerds.lookout.ui.components.hasLogStore
import casa.nerds.lookout.ui.components.offeredMetricsSource
import casa.nerds.lookout.ui.forward.ForwardSheet
import casa.nerds.lookout.ui.forward.canForward
import casa.nerds.lookout.ui.forward.forwardInMenu
import casa.nerds.lookout.ui.forward.forwardable
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.Silences
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.ui.integrations.CriticalAlerts
import casa.nerds.lookout.ui.integrations.rememberAlertsAbout
import casa.nerds.lookout.ui.integrations.shownCritical
import casa.nerds.lookout.ui.search.KindGrid
import casa.nerds.lookout.ui.shell.DebugContainerFlow
import casa.nerds.lookout.ui.shell.ShellConnect
import casa.nerds.lookout.ui.shell.debugLabel
import casa.nerds.lookout.ui.shell.debuggable
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.number
import java.time.Instant
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.VolumeUse
import casa.nerds.lookout.kube.Owned
import casa.nerds.lookout.kube.ManagedFilter
import androidx.compose.material3.ExperimentalMaterial3Api
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.text.clockOf
import kotlinx.serialization.json.JsonObject
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PodAfter
import casa.nerds.lookout.kube.PodEnd
import casa.nerds.lookout.kube.PodTurns

/** The page of the object [key]. [above] goes under its header: what the Ceph view says of its CephClusters, and the chips that choose among them. */
@Composable
fun ObjectScreen(key: ObjectKey, onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit, above: @Composable () -> Unit = {}) {
  // What needs the cluster is off on a read-only cluster, offline, while its API server does not answer, or for credentials that only read here.
  // A Namespace is changed with the rights given in it.
  val changes = rememberChanges(if (key.kind == "Namespace" && key.group.isNullOrEmpty()) key.name else key.namespace)
  CompositionLocalProvider(LocalOpens provides rememberOpens(changes)) { ObjectBody(key, changes, onBack, navigate, openTab, above) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ObjectBody(key: ObjectKey, changes: Changes, onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit, above: @Composable () -> Unit) {
  val activity = LocalContext.current
  val app = activity.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  val atRest = LocalPane.current.atRest
  val viewModel: ObjectViewModel = viewModel(key = key.toString()) { ObjectViewModel(app, key, page, atRest) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  PollWhileShown(viewModel)
  // The tab shown, kept here so a read that fails between two that answer does not lose it.
  var tab by rememberSaveable { mutableStateOf(PageTab.OVERVIEW) }
  var pending by remember { mutableStateOf<WriteAction?>(null) }
  // The command a read-only cluster shows in place of a request.
  var command by remember { mutableStateOf<Command?>(null) }
  var removing by remember { mutableStateOf<WriteAction.Delete?>(null) }
  // What the last action answered, or a fact of the phone that kept it aside (no browser for a published host).
  val last = viewModel.last
  DisposableEffect(last) {
    last.shown()
    onDispose { last.left() }
  }
  val done = { text: String -> last.told(ActionNotices.done(raw(text))) }
  var shell by remember { mutableStateOf<ShellAsk?>(null) }
  var reaching by remember { mutableStateOf(false) }
  var debugging by remember { mutableStateOf<ShellAsk?>(null) }
  // The lists of the Overview unfolded in place past their first rows, by key.
  var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
  var forwarding by remember { mutableStateOf(false) }
  var editing by rememberSaveable { mutableStateOf(false) }
  // The edit was asked for as more room for a claim: it opens on its size.
  var sizing by rememberSaveable { mutableStateOf(false) }
  // The container whose memory limit the edit opens on.
  var raising by rememberSaveable { mutableStateOf<String?>(null) }
  var creating by rememberSaveable { mutableStateOf(false) }
  var recreating by rememberSaveable { mutableStateOf(false) }
  // The uid of a claim being deleted to be made again: its form opens once it is gone.
  var remaking by rememberSaveable { mutableStateOf<String?>(null) }
  var drafting by rememberSaveable { mutableStateOf(false) }
  // Only what opened is worth finding again.
  // The page a list shows by itself was not opened by the person: it is no recent of theirs.
  LaunchedEffect(state is ObjectUiState.Ready, atRest) { if (state is ObjectUiState.Ready && !atRest) app.recents.opened(key) }
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val pinned = key in pins

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val context = app.clusters.selected.collectAsStateWithLifecycle().value?.context
    val shown = (state as? ObjectUiState.Ready)?.detail
    val alerts = if (shown != null) rememberAlertsAbout(key) else emptyList()
    // The state of what the page lists is known once its rows are read, under the header that shows it.
    var partHealth by remember(key) { mutableStateOf<PageHealth?>(null) }
    var summary by remember(key) { mutableStateOf<Txt?>(null) }
    val handed = summary?.takeIf { (state as? ObjectUiState.Ready)?.gone == null && shown != null }?.let { PageCopy(txt(R.string.copy_summary), it.text()) }
    PageHeader(key.name, key.subtitle(), key.copies(context) + listOfNotNull(handed), onBack, PageHealth.beside(shown?.let { it.health ?: partHealth }, critical = alerts.any { it.critical })) {
      IconButton(onClick = { app.recents.togglePin(key) }) {
        Icon(
          painterResource(if (pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin),
          contentDescription = stringResource(if (pinned) R.string.object_unpin else R.string.object_pin),
          tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    above()
    when (val s = state) {
      // In a pane the page keeps its shape while it reads; a phone shows a spinner.
      ObjectUiState.Loading -> if (LocalPane.current.large) PageSkeleton(header = false) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      is ObjectUiState.Failed ->
        PullToRead(viewModel::pull, Modifier.fillMaxSize()) {
          // Scrollable so a pull can read it again.
          Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { NoticeView(s.failure.toNotice(), fixes = clusterFixes(navigate, viewModel::pull)) }
        }
      is ObjectUiState.Gone -> {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(if (s.deleted) R.string.delete_gone else R.string.object_absent), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
          Text(s.end?.words(Instant.now())?.text() ?: stringResource(if (s.deleted) R.string.delete_gone_what else R.string.object_absent_what, key.kind), style = MaterialTheme.typography.bodyMedium)
          val logs = if (s.store != null) stringResource(R.string.object_gone_logs, s.store) else if (s.logged) stringResource(R.string.object_gone_no_store) else null
          logs?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          LinksRow(withNamespace(key.namespace, s.ways), navigate)
          s.covers?.let { CoversOfGone(it, navigate) }
          s.typed?.let { TypedAndGone(it) }
        }
        // The log store of a gone object is read through the cluster: offline only lines held from an earlier visit open.
        val logsOffOf = rememberLogsOff()
        val logsOff = s.logs?.let(logsOffOf)
        val logsAction = s.logs?.let { logs -> PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true, enabled = logsOff == null) { navigate(logs) } }
        ActionBar(listOfNotNull(logsAction, PageAction(stringResource(R.string.back), ActionRole.READ, primary = s.logs == null, onClick = onBack)), reason = logsOff?.reason())
      }
      is ObjectUiState.Ready -> {
        val d = s.detail
        // The object left the cluster under the page: its last state stays, and nothing can act on it.
        val gone = s.gone
        // Whatever sheet was open was about an object that was there: only a text being written stays, to be copied.
        LaunchedEffect(gone != null) {
          if (gone == null) return@LaunchedEffect
          pending = null
          removing = null
          command = null
          shell = null
          debugging = null
          reaching = false
          forwarding = false
          if (remaking == d.uid) recreating = true
          remaking = null
        }
        val off = changes.off
        val mayPatch = changes.may(Right.on(d.path))
        val mayDelete = changes.may(Right.on(d.path, "delete"))
        val mayShell = changes.may(Right.SHELL)
        val copyOff = rememberCreateOff(changes)
        val readOnly = off != null || gone != null
        val again = if (gone != null) createAgain(key, d.edits?.obj) else null
        // A log held from an earlier visit opens offline too; another needs the cluster, and of an object that is gone the log store.
        val logsOff = rememberLogsOff()
        val logsOn = { logs: NavKey -> logsOff(logs) == null && (gone == null || gone.logs != null) }
        // A rollout that runs is told by its watch; without one, by the last read of the page.
        val watched by viewModel.rollout.collectAsStateWithLifecycle()
        val rollout = (watched ?: d.rollout?.takeIf { it.running })?.let { d.rolloutPods?.on(it) ?: it }
        val shellPods = d.pod?.let(::listOf) ?: d.pods
        // The caution of a change on an object Git keeps, for the sheets of its changes.
        val managed = d.owner?.edit?.let(::managedCaution)
        val kept = managed ?: remember(d) { d.edits?.obj?.let { makerCaution(it) } }
        val logPod = d.pod ?: d.pods.firstOrNull()
        val logStore = d.endedLog != null && hasLogStore()
        val volumeFiles = rememberVolumeFiles(d.volume)
        val claim = key.kind == "PersistentVolumeClaim" && key.group.isNullOrEmpty() && key.namespace != null
        val volumeUse = if (claim) rememberVolumeUse() else null
        val grow =
          d.edits?.takeIf { claim && gone == null }?.let { edits ->
            val growing = ClaimGrowth.of(edits.obj) != null
            val setBy = ClaimGrowth.setBy(edits.obj)
            val size = {
              sizing = true
              editing = true
            }
            val refusing = edits.expansion?.takeIf { it.allowed == false }?.storageClass?.takeIf { setBy == null }
            when {
              // The class can be let grow its volumes, on its own page.
              refusing != null -> Grow("StorageClass $refusing", ObjectEdits.sizeBlocked(edits.expansion)) { navigate(ObjectKey("StorageClass", null, refusing, "storage.k8s.io")) }
              setBy == null -> {
                // The claims of a StatefulSet fill together: more room is offered to them all, a size to take back to the one that asked.
                val open = edits.ofSet?.takeIf { !growing }?.let { all -> { pending = all } } ?: size
                Grow(null, ObjectEdits.sizeBlocked(edits.expansion), growing, open.takeIf { !readOnly && mayPatch })
              }
              growing -> null
              else -> Grow("${setBy.kind} ${setBy.name}", null) { navigate(ObjectKey(setBy.kind, key.namespace, setBy.name, setBy.group)) }
            }
          }
        // A published host opens in the browser; without one, the action bar says so.
        val browse = { url: String -> if (!openBrowser(activity, url)) last.told(ActionNotices.info(txt(R.string.oidc_no_browser))) }
        val onUnfold = { list: String -> unfolded = if (list in unfolded) unfolded - list else unfolded + list }
        val resourcesFilter = rememberResourcesFilter()
        val openResources = { filter: ManagedFilter ->
          resourcesFilter.filter = filter
          resourcesFilter.kind = null
          tab = PageTab.RESOURCES
        }
        // What the integration of the object draws of it, and what is under way on it.
        val part = viewModel.integrationPage.part(d.designed, PageAround(readOnly, gone != null, unfolded, onUnfold, navigate, browse, openResources) { pending = it })
        // What an object of a custom kind owns through ownerReferences: what its operator made for it.
        val owned = if (part.owns && d.madeOf?.module?.withOwned != false) rememberOwned(key, d.uid) else null
        // An object of an integration may name what it is made of: its module reads each part.
        val madeOf = d.madeOf?.let { it.module.resources(key, d.uid, it.obj, owned) } ?: owned
        val resources = part.resources ?: madeOf
        val shellable = shellPods.any { it.runningContainers.isNotEmpty() }
        val ns = key.namespace
        val replicas = d.replicas
        val ask =
          @Composable { action: WriteAction, primary: Boolean ->
            // What an action only fetches is offered on a read-only cluster too: there the page gives a command instead of a request.
            val fetch = (action as? ModuleWrite)?.fetch
            PageAction(stringResource(labelOf(action)), roleOf(action), primary, enabled = !readOnly || (gone == null && fetch != null && off == ActionsOff.READ_ONLY), menu = inMenu(action, rollout), busy = part.busy(action), refused = !changes.may(Right.of(action, d.path))) {
              if (fetch != null && off == ActionsOff.READ_ONLY) {
                command = fetch.command
                return@PageAction
              }
              if (fetch != null && viewModel.holds(fetch.screen)) {
                navigate(fetch.screen)
                return@PageAction
              }
              // The Job is named after the second it was asked for, so the dry run and the request name the same one.
              pending =
                when (action) {
                  is WriteAction.RunCronJob -> action.copy(job = WorkloadWrites.jobName(action.name, Instant.now().epochSecond))
                  is ModuleWrite -> action.askedAt(Instant.now())
                  else -> action
                }
            }
          }
        // On a page without logs, what it is opened for comes first: one action alone.
        val (undo, others) = (part.actions ?: d.actions).partition { undoes(it, rollout) }
        val lead = others.firstOrNull { logPod == null && it is ModuleWrite && it.leads }
        val integration = others.map { ask(it, it == lead) }
        val general =
          listOfNotNull(
            logPod?.let { pod ->
              val kept = gone?.logs
              val logs =
                when {
                  kept != null -> kept
                  d.pod != null -> podLogs(pod, preferPrevious = false)
                  else -> workloadLogs(WorkloadRef(key.kind, key.namespace.orEmpty(), key.name), d.pods)
                }
              PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true, enabled = logsOn(logs)) { navigate(logs) }
            },
            // A CronJob's log is its latest run's, every pod of that Job merged.
            d.latestRun?.takeIf { logPod == null }?.let { job -> ns?.let { n -> LogsKey(n, job, kind = "Job").let { logs -> PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true, enabled = logsOn(logs)) { navigate(logs) } } } },
            // The pods of a Job that ended may be gone, and a log store keep their lines.
            d.endedLog?.takeIf { logStore }?.let { logs -> PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true, enabled = logsOn(logs)) { navigate(logs) } },
            logPod?.let { PageAction(stringResource(R.string.shell), ActionRole.READ, enabled = shellable && !readOnly, refused = !mayShell) { shell = ShellAsk(shellPods, null) } },
            part.shell?.let { tools -> PageAction(tools.label, ActionRole.READ, enabled = tools.pods.any { it.runningContainers.isNotEmpty() } && !readOnly, refused = !mayShell) { shell = ShellAsk(tools.pods, null) } },
            if (ns != null && forwardable(key.kind, key.group, shellPods)) PageAction(stringResource(R.string.forward_port), ActionRole.READ, enabled = !readOnly && canForward(key.kind, key.group, shellPods) && d.forwardBlock == null, refused = !changes.may(Right.FORWARD), menu = forwardInMenu(key.kind, key.group)) { forwarding = true } else null,
            // The network policies between this app and another, read and not tried: a read-only cluster answers too.
            logPod?.takeIf { it.workload.kind != "Node" }?.let { PageAction(stringResource(R.string.netpath_action), ActionRole.READ, menu = true, enabled = (off == null || off == ActionsOff.READ_ONLY || off == ActionsOff.CREDENTIALS) && gone == null) { reaching = true } },
            last.made?.let { made -> PageAction(stringResource(made.open), ActionRole.READ) { navigate(made.key) } },
            volumeFiles?.let { files -> PageAction(stringResource(R.string.machine_files), ActionRole.READ, enabled = files.open != null && gone == null) { files.open?.let(navigate) } },
            d.explain?.let { PageAction(stringResource(R.string.explain_open), ActionRole.READ, menu = true, folded = d.schemaFolded) { navigate(it) } },
            // One action for every edit, the first of the changes so it keeps a button: its sheet lists the ones this kind takes.
            d.edits?.let { PageAction(stringResource(R.string.edit), ActionRole.CHANGE, enabled = !readOnly, refused = !mayPatch) { editing = true } },
            // A debug container is added to the pod, so it is a change, seldom needed: the first to go in the menu, unless the pod fails and it is the one way to a shell.
            d.pod?.let { pod -> PageAction(stringResource(debugLabel(pod)), ActionRole.CHANGE, enabled = !readOnly && debuggable(pod), menu = shellable || d.failingPod == null, refused = !changes.may(Right.DEBUG)) { debugging = ShellAsk(listOf(pod), null) } },
            // What its object is kept for: a claim from a snapshot, a database from its backup.
            d.page?.next?.let { next -> PageAction(next.label.text(), ActionRole.CHANGE, enabled = copyOff == null && gone == null) { drafting = true } },
            // A claim keeps the class it was made with: another one takes a delete, then the form of a new claim.
            deletion(d, ns)?.takeIf { d.remake }?.let { delete ->
              PageAction(stringResource(R.string.claim_remake), ActionRole.CHANGE, enabled = !readOnly && copyOff == null && d.deleting == null, refused = !mayDelete) {
                remaking = d.uid
                removing = delete
              }
            },
            if (again != null) PageAction(stringResource(R.string.create_again), ActionRole.CHANGE, enabled = copyOff == null) { recreating = true }
            else createStart(key, d.edits?.obj)?.let { PageAction(stringResource(if (it.from == null) R.string.create_here else R.string.create_duplicate), ActionRole.CHANGE, enabled = copyOff == null && gone == null, menu = true) { creating = true } },
            if (ns != null && key.builtIn in KubeWrites.RESTARTABLE) ask(WriteAction.Restart(key.kind, ns, key.name, d.edits?.obj?.let { PodTurns.of(key.kind, it) }, d.edits?.obj?.let(ImageKept::of)), false) else null,
            if (ns != null && replicas != null && key.builtIn in KubeWrites.SCALABLE && d.managedBy == null) ask(WriteAction.Scale(key.kind, ns, key.name, replicas, replicas, d.autoscaler), false) else null,
            // An autoscaler's page changes its range, the count it keeps the workload within.
            d.autoscaler?.takeIf { ns != null && key.builtIn == "HorizontalPodAutoscaler" }?.let { ask(WriteAction.AutoscalerRange(ns!!, it), false) },
            removal(d, ns, readOnly, refused = !mayDelete) { removing = it },
          )
        // The actions of the integration a page is opened for come before the edits every object has.
        val actions = undo.map { ask(it, false) } + if (integration.any { it.primary }) integration + general else general + integration
        val dimmed =
          when {
            gone != null -> stringResource(R.string.object_gone_actions)
            volumeFiles?.reason != null -> volumeFiles.reason
            !readOnly && d.deleting != null && actions.any { it.role == ActionRole.DESTRUCTIVE && !it.enabled } -> stringResource(if (d.pod != null) R.string.delete_force_wait else R.string.delete_already)
            off != null && actions.any { !it.enabled } -> off.reason()
            actions.any { it.refused } -> stringResource(R.string.actions_rights_reason)
            !shellable && d.pod?.let(::debuggable) == true -> stringResource(R.string.shell_none_running_debug)
            (shellPods.isNotEmpty() && !shellable) || part.shell?.pods?.none { it.runningContainers.isNotEmpty() } == true -> stringResource(R.string.shell_none_running)
            d.forwardBlock != null -> d.forwardBlock.text()
            else -> null
          }
        // metrics-server has no volume figures: a claim's tab needs a metrics store. Larger than a phone the tab stands from
        // the first frame on the source last found; a phone offers it once the source is read.
        val source = if (LocalPane.current.large) offeredMetricsSource() else metricsSource()
        val metrics = source != MetricsSource.NONE && (if (claim) source == MetricsSource.STORE else key.namespace != null && shellPods.isNotEmpty())
        val crashLine = rememberCrashLine(d.failingPod, d.crashed)
        val logins = rememberPullLogins(d.failingPod)
        // Of a workload, the first pod that waits for a machine stands for the others.
        val waiting = remember(d) { d.pod ?: d.pods.firstOrNull { it.isUnschedulable } }
        val room = rememberPodRoom(waiting)
        val holders = rememberPortHolders(waiting)
        val asked = remember(d) { (d.pod?.let(::listOf) ?: d.pods).takeIf { pods -> d.asks != null && d.health == PageHealth.WARN && pods.any { it.notReadySince != null } } }
        val full = if (asked != null && key.namespace != null) memoryFull(key.namespace, asked) else null
        val model = remember(d, context, crashLine, madeOf, logins, full) { d.model(context, crashLine, madeOf, logins, full) }
        val told = remember(model, context) { PageSummary.of(key, model, context) }
        SideEffect {
          partHealth = model.part?.health
          summary = told
        }
        // From the card of an object in trouble to its resources that need a look, to the limit that kills it, or to the run
        // that crashed when another took its place; the log of what fails now is in the action bar.
        val atLimit = remember(d, full) { d.memoryToRaise(full = full) }?.takeIf { !readOnly && mayPatch }
        val ways =
          buildMap<Fix, () -> Unit> {
            if (madeOf != null && madeOf.look > 0) put(Fix.RESOURCES) { openResources(ManagedFilter.LOOK) }
            d.crashed?.let { run ->
              val logs = crashLogs(run, WorkloadRef(key.kind, key.namespace.orEmpty(), key.name))
              if (logsOn(logs)) put(Fix.CRASH_LOG) { navigate(logs) }
            }
            if (atLimit != null)
              put(Fix.MEMORY_LIMIT) {
                raising = atLimit
                editing = true
              }
          }
        val instances = rememberInstancesTab(d.customKind, navigate)
        val list = rememberLazyListState()
        // A list resting at its top keeps its first row in place when a block comes above it: the block of a rollout or of what
        // is under way on the object is brought into view, and so are the alerts, read after the object.
        val block = rollout != null || part.moving
        LaunchedEffect(block, alerts.isNotEmpty()) { if ((block || alerts.isNotEmpty()) && list.firstVisibleItemIndex <= 1 && list.firstVisibleItemScrollOffset == 0) list.scrollToItem(0) }
        // The object as last read stays, dated, while a read fails. Its actions stay too, most held to the live object when sent
        // (a scale to the live count, a delete to the uid, an edit to the version); docs/ui.md lists the two that are not.
        StaleStrip(gone?.let { leftNotice(it, s.since) } ?: s.problem?.toNotice()?.stale(s.since ?: Instant.now()), clusterFixes(navigate, viewModel::pull))
        PageBody(
          model,
          tab,
          { tab = it },
          Modifier.weight(1f).fillMaxWidth(),
          browse = browse,
          seeAccess = clusterFixes(navigate, null)[Fix.SEE_ACCESS],
          // A claim's page is about its fill, so its pull asks the kubelets too; a definition's page the objects of its kind.
          onPull = {
            viewModel.pull()
            volumeUse?.refresh(Priority.USER)
            instances?.refresh?.invoke()
          },
          overview = list,
          admission = admissionTab(d.admission, navigate),
          // A line of the YAML tab says what its field is, and opens the page of its kind at it.
          explain = d.explain?.let { { key: ExplainKey -> navigate(key) } },
          navigate = navigate,
          banners = {
            // The banner is the way to the owner: a tap opens it.
            d.owner?.let { o ->
              val name = o.label.text()
              OwnerBanner(o.line.text(), stringResource(R.string.owner_open, name), o.target?.let { t -> { navigate(t) } })
            }
            d.managedBy?.let { m ->
              val name = stringResource(R.string.owner_object, m.kind, m.name)
              OwnerBanner(stringResource(R.string.object_owned_by, m.kind, m.name), stringResource(R.string.owner_open, name)) { navigate(ObjectKey(m.kind, m.namespace, m.name)) }
            }
          },
          links = {
            // Links on one line that scrolls sideways: the tabs below need the height. An object the
            // Overview lists (the pods of a workload, the pods that mount a claim) gets no chip.
            LinksRow(remember(d) { withNamespace(key.namespace, d.links.filter { it.target !in d.listed() }) }.let { links -> gone?.let { (it.ways + listOfNotNull(it.cover) + links).distinctBy { l -> l.target } } ?: links }, navigate)
          },
          ways = ways,
          state =
            if (alerts.isEmpty() && d.versionNote == null) null
            else {
              {
                AlertsAbout(alerts, navigate)
                d.versionNote?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
              }
            },
          top = {
            kindOverview(
              d,
              rollout,
              room,
              holders,
              navigate,
              readOnly || !mayShell,
              logsOn,
              browse,
              unfolded = unfolded,
              onUnfold = onUnfold,
              onDebug = { container -> d.pod?.let { debugging = ShellAsk(listOf(it), container) } },
              volumeUse = volumeUse,
              grow = grow,
              onRetry = viewModel::pull,
            ) { container ->
              shell = ShellAsk(shellPods, container)
            }
            part.overview?.items?.invoke(this)
            madeOf?.takeIf { it.told }?.let { m -> item(key = "managed") { ResourcesRow(m, stringResource(R.string.flux_resources_none), openResources) } }
          },
          objects = instances,
          resources = resourcesTab(resources, resourcesFilter, key.namespace, navigate),
          schema =
            d.schemas?.let { versions ->
              {
                // A page read now keeps the schemas for the kind's explain page offline; one held from an earlier visit is that visit's.
                CrdSchema(versions, d.customKind, held = s.since?.toEpochMilli() ?: System.currentTimeMillis().takeIf { s.problem == null }, epoch = d.schemaEpoch)
              }
            },
          metrics =
            if (!metrics) null
            else {
              {
                when {
                  claim -> ClaimMetrics(key.namespace, key.name, navigate)
                  else -> PodMetrics(key.namespace!!, shellPods, navigate)
                }
              }
            },
        ) {
          // What is under way on the object is told over an older notice; once it ended, a newer notice wins.
          val line = part.line?.takeIf { it.inFlight || last.notice == null }
          ActionBar(actions, reason = dimmed, notice = line?.notice ?: last.notice)
          part.overview?.sheets?.invoke()
          shell?.let { ask ->
            ShellConnect(ask.pods, ask.container) { opened ->
              shell = null
              opened?.let(navigate)
            }
          }
          if (reaching) logPod?.let { pod -> PathSheet(pod, { to -> reaching = false; navigate(to) }) { reaching = false } }
          debugging?.let { ask ->
            DebugContainerFlow(ask.pods.single(), ask.container) { opened ->
              debugging = null
              opened?.let(navigate)
            }
          }
          if (forwarding && ns != null) ForwardSheet(key.builtIn.orEmpty(), ns, key.name, shellPods) { forwarding = false }
          if (creating) createStart(key, d.edits?.obj)?.let { CreateFlow(it, navigate) { creating = false } }
          if (drafting) d.page?.next?.let { CreateFlow(createNext(key, it), navigate) { drafting = false } }
          if (recreating) {
            // The object made is the one of this page: it is read again in place.
            val open = { to: NavKey -> if (to is ObjectKey && to.kind == key.kind && to.namespace == key.namespace && to.name == key.name) Unit else navigate(to) }
            createAgain(key, d.edits?.obj)?.let {
              CreateFlow(it, open) {
                recreating = false
                viewModel.refresh()
              }
            }
          }
          d.edits?.takeIf { editing }?.let { source ->
            EditFlow(source, key, viewModel.cluster.orEmpty(), kept, viewModel.target?.let(viewModel::writer) ?: viewModel::write, { viewModel.schemaFields(source) }, { viewModel.refresh() }, viewModel.target, d.admission, gone = gone != null, opensOn = if (sizing) EditOpening(ObjectEdits.Kind.SIZE) else raising?.let { EditOpening(ObjectEdits.Kind.RESOURCES, it) }) { message ->
              editing = false
              sizing = false
              raising = null
              if (message != null) viewModel.changed(message)
            }
          }
          removing?.let { action ->
            ConfirmDelete(action, managed, d.pod?.metadata?.finalizers.orEmpty(), { viewModel.deleteScope(d) }, viewModel.target?.let(viewModel::writer) ?: viewModel::write, viewModel.target, d.admission, next = if (remaking != null) stringResource(R.string.claim_remake_next) else null, told = d.goes) { message ->
              removing = null
              if (message == null) remaking = null
              if (message != null) {
                done(message)
                viewModel.refresh()
              }
            }
          }
          command?.let { c -> CommandSheet(c) { command = null } }
          pending?.let { action ->
            // A module's own action says itself what its maker does with it.
            ConfirmWrite(action, (if (action is ModuleWrite) managed else kept)?.takeIf { heldInGit(action) }, viewModel.target?.let(viewModel::writer) ?: viewModel::write, viewModel.target, d.admission) { message ->
              pending = null
              val fetched = (action as? ModuleWrite)?.fetch
              if (message != null && fetched != null) {
                navigate(fetched.screen)
              } else if (message != null) {
                val created =
                  when (action) {
                    is WriteAction.RunCronJob -> Made(ObjectKey("Job", action.namespace, action.job), R.string.write_job_created, R.string.write_open_job)
                    is ModuleWrite -> action.made
                    else -> null
                  }
                // A change that is followed from here is told by its line, not by the notice.
                if (viewModel.integrationPage.sent(action)) {
                  last.told(null, created)
                  viewModel.refresh()
                } else {
                  val follow = (action as? ModuleWrite)?.follow
                  val said = if (created != null) app.getString(created.said, created.key.name) else message
                  if (created != null && follow == null) {
                    last.told(ActionNotices.done(raw(said)), created)
                    viewModel.refresh()
                  } else viewModel.changed(said, follow, created)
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
 * The removal a page offers: Delete pod on a pod, with its button, which becomes Force delete
 * once the pod is being deleted (dimmed until its grace period is over); Delete, seldom needed, on
 * any other kind. None on a ReplicaSet a Deployment owns, whose page offers no change.
 */
@Composable
private fun removal(d: ObjectDetail, namespace: String?, readOnly: Boolean, refused: Boolean, ask: (WriteAction.Delete) -> Unit): PageAction? {
  val delete = deletion(d, namespace) ?: return null
  val pod = d.pod
  if (pod != null && d.deleting != null) {
    val force = delete.copy(force = true)
    return PageAction(stringResource(labelOf(force)), ActionRole.DESTRUCTIVE, enabled = !readOnly && Deletes.forceable(d.deleting, Instant.now()), refused = refused) { ask(force) }
  }
  return PageAction(stringResource(labelOf(delete)), ActionRole.DESTRUCTIVE, enabled = !readOnly && d.deleting == null, menu = pod == null, refused = refused) { ask(delete) }
}

/** The delete of the object of [d]; null for one its page does not delete. */
private fun deletion(d: ObjectDetail, namespace: String?): WriteAction.Delete? {
  if (d.managedBy != null || d.path.isEmpty()) return null
  if (!IntegrationModules.deletable(d.key.kind, d.key.group)) return null
  return WriteAction.Delete(d.path, d.key.kind, d.key.group, namespace.orEmpty(), d.key.name, d.uid.ifEmpty { null }, after = d.pod?.let(PodAfter::of) ?: PodAfter.BARE)
}

/** The objects the Overview of this page lists as rows: its pods, the entries of its kind and the autoscalers and budgets that open an object. */
private fun ObjectDetail.listed(): Set<NavKey> =
  (pods.map { ObjectKey("Pod", it.metadata.namespace, it.metadata.name) } + (page?.entries.orEmpty() + page?.lists.orEmpty().flatMap { it.entries } + about.flatMap { it.entries } + guards).mapNotNull { e -> e.target?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) } }).toSet()

/** A shell or a debug container asked for from this page: the pods to pick from, and the container tapped if one was. */
private class ShellAsk(val pods: List<KubePod>, val container: String?)

/** The chips that open the objects around a page's, on one line that scrolls sideways; nothing without [links]. One whose target does not open ([LocalOpens]) is a name to copy. */
@Composable
fun LinksRow(links: List<Link>, navigate: (NavKey) -> Unit) {
  if (links.isEmpty()) return
  val opens = LocalOpens.current
  LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(links) { link -> if (opens(link.target)) LinkChip(link) { navigate(link.target) } else NamedOnly(link) } }
}

/**
 * The [alerts] about a page's object, under its state: the critical ones a row each, the others counted on a chip that
 * opens Alerts, and those a silence holds back on a chip that says until when and opens Alerts on them.
 */
@Composable
fun AlertsAbout(alerts: List<AmAlert>, navigate: (NavKey) -> Unit) {
  val (quiet, loud) = alerts.partition { it.silenced }
  CriticalAlerts(loud, navigate)
  val more = loud.size - shownCritical(loud)
  if (more > 0) LinkChip(Link(txt(if (more < loud.size) R.string.link_alerts_more else R.string.link_alerts), "$more", AlertsKey)) { navigate(AlertsKey) }
  if (quiet.isNotEmpty()) SilencedChip(quiet, navigate)
}

/** The alerts of [quiet], by name when there is one, and when the first rings again, once the silences are read. */
@Composable
private fun SilencedChip(quiet: List<AmAlert>, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val silences = app.data(cluster).silences.all.collectOnPage().value.value
  val until = remember(quiet, silences) { Silences.ringsAgain(quiet, silences.orEmpty()) }?.let { clockOf(it, Instant.now()) }
  val one = quiet.singleOrNull()
  val label =
    if (one != null) until?.let { txt(R.string.link_silenced_until, it) } ?: txt(R.string.alert_state_silenced)
    else until?.let { txt(R.string.link_alerts_silenced_until, it) } ?: txt(R.string.link_alerts_silenced)
  val target = if (one != null) AlertKey(one.fingerprint) else SilencedAlertsKey
  LinkChip(Link(label, one?.name ?: "${quiet.size}", target)) { navigate(target) }
}

@Composable
fun LinkChip(link: Link, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    shape = Corners.inset,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    color = MaterialTheme.colorScheme.surface,
    modifier = Modifier.heightIn(min = 40.dp),
  ) {
    LinkName(link, Modifier.padding(12.dp))
  }
}

/** The name of a [link] whose object the credentials may not read, in the place of its chip. */
@Composable
private fun NamedOnly(link: Link) = Selectable { LinkName(link, Modifier.padding(horizontal = 4.dp, vertical = 12.dp)) }

@Composable
private fun LinkName(link: Link, modifier: Modifier) {
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(link.label.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(link.name, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 240.dp))
  }
}

/**
 * The line of the log that says why a container of [failing] crashed, or why the run [crashed] did, of a container that
 * runs again; null until it is read, and when there is none.
 */
@Composable
private fun rememberCrashLine(failing: KubePod?, crashed: CrashedRun?): String? {
  val pod = failing?.takeIf(PodTrouble::logTells) ?: crashed?.pod ?: return null
  val namespace = pod.metadata.namespace.orEmpty()
  val again = pod !== failing
  val target = if (crashed != null && again) LogTarget(crashed.container, previous = true) else PodLogs.target(pod, preferPrevious = true)
  // Another run ended, another line: the one before stays until it is read.
  val read = rememberRead("crash-line|$namespace|${pod.metadata.name}|${target.container}|${pod.restarts}|$again", ClusterData.SLOW_POLL) { kube().crashLine(namespace, pod.metadata.name, target.container, target.previous, only = again) }?.collectOnPage()?.value
  val last = remember(namespace, pod.metadata.name, target.container) { arrayOfNulls<String>(1) }
  if (read != null && (read.value != null || read.fetchedAt > 0)) last[0] = read.value
  return last[0]
}

/** The machines the closest to have room for [pod]; null for one that does not wait for room, and until they are read. */
@Composable
private fun rememberPodRoom(pod: KubePod?): PodRoom? {
  if (pod == null || !PodRooms.lacksRoom(pod)) return null
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val namespace = pod.metadata.namespace.orEmpty()
  return remember(cluster.key, namespace, pod.metadata.name) { app.data(cluster).podRoom(namespace, pod.metadata.name) }.collectOnPage().value.value
}

/** The pods that hold the port of a machine [pod] waits for; none for one that waits for something else, and until they are read. */
@Composable
private fun rememberPortHolders(pod: KubePod?): List<Entry> {
  if (pod == null || !HostPorts.waits(pod)) return emptyList()
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return emptyList()
  val namespace = pod.metadata.namespace.orEmpty()
  return remember(cluster.key, namespace, pod.metadata.name) { app.data(cluster).portHolders(namespace, pod.metadata.name) }.collectOnPage().value.value.orEmpty()
}

/**
 * The logins [pod] gives the registry that refuses its image; null for one that fails otherwise,
 * and until its pull Secrets are read. They are not on a page nobody tapped ([openedByTap]).
 */
@Composable
private fun rememberPullLogins(pod: KubePod?): PullLogins? {
  val asked = remember(pod) { pod?.let(PullLogins::asked) } ?: return null
  if (asked.secrets.isEmpty() || !openedByTap(LocalPane.current, LocalReopened.current)) return asked
  val namespace = pod?.metadata?.namespace.orEmpty()
  val held = rememberRead("pull-logins|$namespace|${asked.secrets.joinToString()}", ClusterData.SLOW_POLL) { PullLogins.read(kube(), namespace, asked.secrets) }?.collectOnPage()?.value?.value
  return remember(asked, held) { held?.let { asked.copy(held = it) } }
}

/** What the pod, or the pods of a workload, use of what they ask for and may use. */
private fun LazyListScope.resources(d: ObjectDetail, navigate: (NavKey) -> Unit) {
  val asks = d.asks ?: return
  val namespace = d.key.namespace ?: return
  item(key = "resources") { ResourcesSection(namespace, asks, d.pod?.let(::listOf) ?: d.pods, one = d.pod != null, d.devices, navigate) }
}

/**
 * What only this object's kind shows at the top of its Overview, above the sections every page
 * has: a rollout that runs, the machines the closest to have [room] for a pod that waits, one of a workload included, or the [holders] of the port it waits for,
 * the tiles, the rows and list of its kind, its containers, its pods, the endpoints of a Service.
 * [onRetry] reads the page again, for a list whose read failed.
 */
private fun LazyListScope.kindOverview(
  d: ObjectDetail,
  rollout: Rollout?,
  room: PodRoom?,
  holders: List<Entry>,
  navigate: (NavKey) -> Unit,
  shellOff: Boolean,
  logsOn: (NavKey) -> Boolean,
  browse: (String) -> Unit,
  unfolded: List<String>,
  onUnfold: (String) -> Unit,
  onDebug: (container: String) -> Unit,
  volumeUse: Resource<VolumeUse>?,
  grow: Grow?,
  onRetry: () -> Unit,
  onShell: (container: String) -> Unit,
) {
  val cap = ObjectLists.CAP
  rollout?.let { item(key = "rollout") { RolloutSection(it, navigate) } }
  room?.let { r ->
    item(key = "room") { SectionTitle(r.title.text()) }
    rowList("room-rows", r.rows) { e -> EntryRow(e, glyphs = false, navigate, browse) }
  }
  if (holders.isNotEmpty()) {
    item(key = "holders") { SectionTitle(stringResource(R.string.host_port_holders)) }
    rowList("holder-rows", holders) { e -> EntryRow(e, glyphs = false, navigate, browse) }
  }
  d.page?.let { page ->
    // The headline of the page is not told again by a tile: a Node's "Ready", a claim's "Bound".
    val stats = page.stats.filterNot { it.value == d.headline }
    if (stats.isNotEmpty()) item(key = "stats") { Stats(stats) }
    if (page.rows.isNotEmpty()) item(key = "rows") { Facts(page.rows, urls = page.urls, browse = browse) }
    resources(d, navigate)
    if (d.guards.isNotEmpty()) {
      item(key = "guards") { SectionTitle(stringResource(R.string.object_guards)) }
      rowList("guard-rows", d.guards) { e -> EntryRow(e, glyphs = true, navigate, browse) }
    }
    if (page.limits.isNotEmpty()) {
      item(key = "limits") { SectionTitle(stringResource(R.string.object_limits)) }
      rowList("limit-rows", page.limits) { q -> QuotaRow(q, named = false, fullWords = R.string.kp_limit_full) }
    }
    if (d.quotas.isNotEmpty()) {
      item(key = "quotas") { SectionTitle(stringResource(R.string.object_quotas)) }
      val named = d.quotas.distinctBy { it.quota }.size > 1
      rowList("quota-rows", d.quotas) { q -> QuotaRow(q, named, navigate = navigate) }
    }
    if (d.failing.isNotEmpty()) {
      item(key = "failing") { SectionTitle(stringResource(R.string.object_failing_pods, d.failing.size)) }
      rowList("failing-rows", d.failing, cap) { p -> PodRow(p, navigate) }
    }
    if (d.picksPods.isNotEmpty()) {
      val more: (@Composable RowScope.() -> Unit)? = if (d.picksPods.size > cap) ({ SeeAll(d.picksPods.size, d.edits?.obj?.let { ObjectLists.pickedQuery(d.key, it) }, "picked" in unfolded, counted = true, { onUnfold("picked") }, navigate) }) else null
      item(key = "picked") { SectionTitle(stringResource(R.string.object_pods, d.picksPods.size), trailing = more) }
      rowList("picked-rows", d.picksPods, if ("picked" in unfolded) d.picksPods.size else cap) { p -> PodRow(p, navigate) }
    }
    // A claim's fill, between what it asks for and the pods that mount it.
    if (volumeUse != null && d.key.kind == "PersistentVolumeClaim" && d.key.group.isNullOrEmpty()) {
      d.key.namespace?.let { ns -> item(key = "use") { ClaimUse(ns, d.key.name, mounted = page.entries.isNotEmpty(), volumeUse, grow, clusterFixes(navigate, null)[Fix.SEE_ACCESS]) } }
    }
    // Every kind a namespace holds: Search lists the objects themselves.
    if (page.holds.isNotEmpty()) {
      item(key = "holds") {
        Column {
          SectionTitle(stringResource(R.string.list_holds), trailing = { SeeAll(page.holds.size, "ns:${d.key.name} ", open = false, counted = true, {}, navigate) })
          KindGrid(page.holds.map { it.kind to it.count }, page.holds.associate { it.kind to it.failing }) { kind -> page.holds.find { it.kind == kind }?.let { navigate(SearchKey(it.search)) } }
        }
      }
    }
    if (page.entries.isNotEmpty()) {
      val entries = page.entries
      val open = "entries" in unfolded
      // Search lists the pods that mount a claim, the Jobs of a CronJob and the pods a policy picks when its key
      // says how; other lists unfold here.
      val query = page.search ?: ObjectLists.entriesQuery(d.key)
      val more: (@Composable RowScope.() -> Unit)? =
        if (entries.size > cap) ({ SeeAll(entries.size, query, open, counted = false, { onUnfold("entries") }, navigate) }) else null
      page.listTitle?.let { item(key = "list") { SectionTitle(it.text(), trailing = more) } }
      val glyphs = entries.any { it.ok != null || it.look }
      rowList("entries", entries, if (open) entries.size else cap) { e -> EntryRow(e, glyphs, navigate, browse) }
      if (page.listTitle == null && more != null) item(key = "entries-all") { Row(content = more) }
    } else if (page.failed != null) {
      page.listTitle?.let { item(key = "list") { SectionTitle(it.text()) } }
    } else {
      page.empty?.let { empty ->
        page.listTitle?.let { item(key = "list") { SectionTitle(it.text()) } }
        item(key = "entries-empty") { EmptyNote(empty.text()) }
      }
    }
    // What the list is read from could not all be read: a failed read of the section, never an empty list nor a part for the whole.
    page.failed?.let { failed ->
      item(key = "entries-failed") { ReadFailed(failed, other = R.string.entries_not_read, seeAccess = clusterFixes(navigate, null)[Fix.SEE_ACCESS], onRetry = onRetry) }
    }
    page.lists.forEach { list ->
      val open = list.key in unfolded
      val more: (@Composable RowScope.() -> Unit)? = if (list.entries.size > cap) ({ SeeAll(list.entries.size, list.search, open, counted = false, { onUnfold(list.key) }, navigate) }) else null
      item(key = "list-${list.key}") { SectionTitle(list.title.text(), trailing = more) }
      list.empty?.takeIf { list.entries.isEmpty() }?.let { empty -> item(key = "empty-${list.key}") { EmptyNote(empty.text()) } }
      val glyphs = list.entries.any { it.ok != null || it.look }
      rowList("rows-${list.key}", list.entries, if (open) list.entries.size else cap) { e -> EntryRow(e, glyphs, navigate, browse) }
      unread(list)
    }
  }
  if (d.page == null) resources(d, navigate)
  if (d.containers.isNotEmpty()) {
    item(key = "containers") { SectionTitle(stringResource(R.string.list_containers)) }
    // The shell sheet opens in the containers and sidecars that run, and a debug container goes next to one; a plain init container offers neither.
    val shells = d.pod?.runningContainers.orEmpty().toSet()
    val debug = d.pod?.let(::debugLabel) ?: R.string.debug_action
    // A container's log, init ones included, opens on that container; on the run that ended when it waits to start again.
    val logs: ((String) -> Unit)? = d.pod?.let { pod -> { name -> navigate(podLogs(pod, name)) } }
    rowList("container-rows", d.containers) { c ->
      val logsEnabled = d.pod?.let { logsOn(podLogs(it, c.spec.title)) } ?: true
      ContainerRow(c, d.problem.takeIf { d.failingPod == null }, navigate, onShell.takeIf { c.spec.title in shells }, onDebug.takeIf { c.spec.title in shells }, debug, logs.takeIf { PodLogs.hasLog(c.status) }, logsEnabled, shellEnabled = !shellOff)
    }
  }
  d.policies?.takeIf { it.policies.isNotEmpty() }?.let { p ->
    // What the policies that pick the pod make of its traffic, then each of them, opening its page.
    val (rows, entries) = NetworkPolicyPages.podRows(p)
    val open = "policies" in unfolded
    val more: (@Composable RowScope.() -> Unit)? = if (entries.size > cap) ({ SeeAll(entries.size, null, open, counted = false, { onUnfold("policies") }, navigate) }) else null
    item(key = "policies") { SectionTitle(stringResource(R.string.list_network_policies), trailing = more) }
    if (rows.isNotEmpty()) item(key = "policy-stance") { Facts(rows) }
    rowList("policy-rows", entries, if (open) entries.size else cap) { e -> EntryRow(e, glyphs = false, navigate, browse) }
  }
  if (d.pods.isNotEmpty()) {
    // Past the cap, the pods of a workload or a Job open in Search, which pages through them.
    val more: (@Composable RowScope.() -> Unit)? = if (d.pods.size > cap) ({ SeeAll(d.pods.size, ObjectLists.podsQuery(d.key), open = false, counted = true, {}, navigate) }) else null
    item(key = "pods") { SectionTitle(stringResource(R.string.object_pods, d.pods.size), trailing = more) }
    rowList("pod-rows", d.pods, cap) { p -> PodRow(p, navigate, leads = p.metadata.name == d.leader) }
  }
  // The object was read but not the pods it shows, most often for credentials that may not list them: the section says so where the pods would be.
  d.podsRefused?.let { refused ->
    // A budget lists the pods it covers, a claim those that mount it, an account those that run as it, a ConfigMap those that read it, under their own title.
    val title =
      when (d.key.kind) {
        "PodDisruptionBudget" -> R.string.list_pods_covered
        "PersistentVolumeClaim" -> R.string.list_mounted_by
        "ServiceAccount" -> R.string.list_run_as_it
        "ConfigMap", "Secret" -> R.string.list_read_by
        else -> R.string.object_pods_unread
      }
    // A namespace's own page names itself.
    val namespace = d.key.namespace ?: d.key.name.takeIf { d.key.kind == "Namespace" }.orEmpty()
    item(key = "pods") { SectionTitle(stringResource(title)) }
    item(key = "pods-refused") { NoticeView(refused.toNotice(Scope.SECTION).let { if (refused.kind == FailureKind.FORBIDDEN) it.copy(body = txt(R.string.object_pods_not_allowed, namespace)) else it }, fixes = clusterFixes(navigate, null)) }
  }
  d.endpoints?.takeIf { it.isNotEmpty() }?.let { eps ->
    // The endpoints of a Service that are not ready; its slices hold the table of all of them.
    val open = "endpoints" in unfolded
    val more: (@Composable RowScope.() -> Unit)? = if (eps.size > cap) ({ SeeAll(eps.size, null, open, counted = false, { onUnfold("endpoints") }, navigate) }) else null
    item(key = "endpoints") { SectionTitle(stringResource(R.string.object_endpoints_not_ready), trailing = more) }
    rowList("endpoint-rows", eps, if (open) eps.size else cap) { e -> EndpointRow(e, d.key.namespace, navigate) }
  }
  d.endpointsUnread?.let { failure ->
    item(key = "endpoints-unread-title") { SectionTitle(stringResource(R.string.list_endpoint_slices)) }
    item(key = "endpoints-unread") { NoticeView(failure.toNotice(Scope.SECTION), fixes = clusterFixes(navigate, null)) }
  }
  d.about.forEach { list ->
    item(key = list.key) { SectionTitle(list.title.text()) }
    list.empty?.takeIf { list.entries.isEmpty() }?.let { empty -> item(key = "empty-${list.key}") { EmptyNote(empty.text()) } }
    rowList("${list.key}-rows", list.entries) { e -> EntryRow(e, glyphs = false, navigate, browse) }
    unread(list)
  }
}

/** The kinds [list] lacks because they could not be read. */
private fun LazyListScope.unread(list: EntryList) {
  if (list.unread.isNotEmpty()) item(key = "unread-${list.key}") { EmptyNote(stringResource(R.string.list_unread, list.unread.joinToString())) }
}

/** The big numbers of a kind, as tiles ([statsARow]); the tiles of a row take the height of the tallest. */
@Composable
internal fun Stats(stats: List<Stat>) {
  val words = stats.flatMap { it.label.text().split(' ') }
  val style = MaterialTheme.typography.labelMedium
  val measurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val longest = remember(words, style, density) { words.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width / density.density } ?: 0f }
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = statsARow(stats.size, maxWidth.value, longest)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      stats.chunked(columns).forEach { row -> StatRow(row) }
    }
  }
}

/**
 * How many of [count] tiles share a row of [width] dp: four at most, fewer where the [longest]
 * word of their labels, in dp, would be cut, and one fewer where the last row would hold a tile alone.
 */
internal fun statsARow(count: Int, width: Float, longest: Float): Int {
  val least = STAT_PADDING + longest
  val fit = ((width + STAT_GAP) / (least + STAT_GAP)).toInt().coerceIn(1, STATS_A_ROW)
  return if (fit > 2 && count > fit && count % fit == 1) fit - 1 else fit
}

/** Tiles a row at most: four share a phone's width. */
private const val STATS_A_ROW = 4
private const val STAT_GAP = 8

/** Both sides of a tile, in dp. */
private const val STAT_PADDING = 24

@Composable
private fun StatRow(stats: List<Stat>) {
  Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    stats.forEach { s ->
      Surface(shape = Corners.card, color = if (s.warn || s.failed) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 12.dp)) {
          // Four tiles share a phone's width: a long value shrinks to fit whole rather than being cut.
          val value = MaterialTheme.typography.number.copy(color = if (s.failed) LookoutTheme.colors.healthFail else if (s.warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurface)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Selectable(Modifier.weight(1f, fill = false)) { BasicText(s.value.text(), style = value, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = value.fontSize)) }
            if (s.failed || s.warn) HealthGlyph(if (s.failed) Health.FAIL else Health.WARN, size = 10.dp)
          }
          Text(s.label.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

/**
 * Labels of Lookout's over values read, in one card; each value selects alone. A value that is
 * a published host has in [urls] the address its row hands to [browse]; a row whose label is in
 * [copies] has a copy button for that text.
 */
@Composable
internal fun Facts(rows: List<Pair<Txt, Txt>>, urls: Map<Txt, String> = emptyMap(), browse: (String) -> Unit = {}, copies: Map<Txt, String> = emptyMap()) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      rows.forEach { (k, v) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}.padding(end = 12.dp)) {
            Text(k.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Selectable { Text(v.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
          }
          urls[v]?.let { OpenInBrowser(it, browse) }
          copies[k]?.let { copy -> CopyButton(k.text()) { copy } }
        }
      }
    }
  }
}

/**
 * The Events tab of the object named [of]. A row about another object, a pod of a workload, names
 * it and opens it with [navigate]. The same words said of many of them are one row, which unfolds
 * ([EventBursts]), as on the Events tab of the cluster.
 */
@Composable
internal fun Events(events: List<EventRow>, failure: ReadFailure? = null, seeAccess: (() -> Unit)? = null, onRetry: (() -> Unit)? = null, of: String? = null, navigate: ((NavKey) -> Unit)? = null) {
  val now = rememberNow()
  var unfolded by rememberSaveable { mutableStateOf(listOf<String>()) }
  val lines = remember(events) { EventBursts.lines(events, fold = true) }
  val entries = remember(lines, unfolded) { lines.flatMap { entriesOf(it, open = it.key in unfolded) } }
  LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
    when {
      failure != null -> item { Box(Modifier.padding(vertical = 8.dp)) { ReadFailed(failure, seeAccess = seeAccess, onRetry = onRetry) } }
      // The tab is grayed then; a reader already on it when the last event goes reads this.
      events.isEmpty() -> item { Box(Modifier.padding(vertical = 8.dp)) { EmptyNote(stringResource(R.string.events_none)) } }
    }
    itemsIndexed(entries, key = { _, it -> it.key }) { i, entry ->
      val e = entry.row
      val burst = entry.burst
      val other = of != null && e.objectName != null && e.objectName != of
      val press: (() -> Unit)? =
        if (burst != null) ({ unfolded = if (entry.open) unfolded - burst.key else unfolded + burst.key })
        else if (other && navigate != null) target(e)?.let { { navigate(it) } }
        else null
      if (entry.under != null) {
        ListRow(onClick = press, inset = 0.dp, trailing = if (press == null) null else ({ OpensChevron() })) { EventUnder(e, now, inNamespace = false, marked = false) }
        return@itemsIndexed
      }
      if (i > 0) Hairline()
      ListRow(
        onClick = press,
        inset = 0.dp,
        verticalAlignment = Alignment.Top,
        leading = { if (e.isWarning) HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp)) else GlyphRoom() },
        trailing = {
          Text(ago(e.lastSeen, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
          if (burst != null) FoldChevron(entry.open) else if (press != null) OpensChevron()
        },
      ) {
        // The page of the object a row opens has the same event with its text selectable.
        Selectable(enabled = press == null) {
          Column {
            Text("${e.reason}${if (e.occurrences > 1 && burst == null) " ×${e.occurrences}" else ""}", style = MaterialTheme.typography.titleSmall)
            if (burst != null) Text(burstObjects(burst), style = MaterialTheme.typography.bodySmall)
            else if (other) {
              val color = if (press != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
              Text("${e.objectKind?.lowercase() ?: stringResource(R.string.events_object)}/${e.objectName}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = color)
            }
            Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    }
  }
}

/**
 * Whether [action] changes what Git holds of the object, which its owner then puts back: a count,
 * a range, an edit, a pause, a suspend, a rollback. A restart (an annotation such a
 * diff leaves out), a run, a backup, a refresh or a download change nothing of it.
 */
internal fun heldInGit(action: WriteAction): Boolean =
  action is WriteAction.Scale ||
    action is WriteAction.AutoscalerRange ||
    action is WriteAction.Edit ||
    action is WriteAction.EditYaml ||
    action is WriteAction.CronSuspend ||
    action is WriteAction.RolloutPause ||
    action is WriteAction.Rollback ||
    (action is ModuleWrite && action.heldInGit)

/**
 * What the sheet of a change on an object its owner keeps as Git has it tells: the same fact as
 * the banner, as a caution, because here the revert is a side effect of what the person is about
 * to confirm, with what to do instead.
 */
internal fun managedCaution(edit: LiveEdit): Notice = Notice(Cause.MANAGED, edit.title, edit.body, tone = Tone.CAUTION, scope = Scope.SECTION)

/**
 * The same for [obj] when an operator made it from an object of its own and keeps it so: the
 * autoscaler of a ScaledObject, the StatefulSet of a Prometheus. Null without one. The
 * controllers of Kubernetes make what they own again, and leave a change to it as it is.
 */
internal fun makerCaution(obj: JsonObject): Notice? {
  val maker = ObjectFacts.controller(obj)?.takeIf { it.group != null && it.group !in KUBERNETES_MAKERS } ?: return null
  return Notice(Cause.MANAGED, txt(R.string.managed_may, txt(R.string.owner_object, maker.kind, maker.name)), txt(R.string.managed_maker_body), tone = Tone.CAUTION, scope = Scope.SECTION)
}

/** The API groups of the workloads of Kubernetes, beside the core one. */
private val KUBERNETES_MAKERS = setOf("apps", "batch")

/** The backups that cover an object that is gone. When it went is not known here: the newest ones may be of after. */
@Composable
private fun CoversOfGone(covers: EntryList, navigate: (NavKey) -> Unit) {
  var open by remember { mutableStateOf(false) }
  val more: (@Composable RowScope.() -> Unit)? =
    if (covers.entries.size > ObjectLists.CAP) ({ SeeAll(covers.entries.size, null, open, counted = false, { open = !open }, navigate) }) else null
  Column {
    SectionTitle(covers.title.text(), trailing = more)
    val shown = if (open) covers.entries else covers.entries.take(ObjectLists.CAP)
    shown.forEachIndexed { i, e ->
      if (i > 0) Hairline()
      EntryRow(e, glyphs = shown.any { it.look }, navigate) {}
    }
    Text(stringResource(R.string.cover_after), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** The edit [id] of an object that left the cluster before it was sent: its text to copy, or to throw away. */
@Composable
private fun TypedAndGone(id: DraftId) {
  val context = LocalContext.current
  var there by remember(id) { mutableStateOf(true) }
  if (!there) return
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
      Text(stringResource(R.string.object_gone_typed), style = MaterialTheme.typography.bodyMedium)
      Row(Modifier.align(Alignment.End)) {
        TextButton(onClick = {
          YamlDrafts.drop(id)
          there = false
        }) { Text(stringResource(R.string.yaml_leave_discard)) }
        TextButton(onClick = { YamlDrafts.typed(id)?.let { copyToClipboard(context, "YAML", it) } }) { Text(stringResource(R.string.yaml_gone_copy)) }
      }
    }
  }
}

/** What a page says over its last state once its object left the cluster ([gone]), dated by the read that showed it. */
internal fun leftNotice(gone: ObjectUiState.Gone, since: Instant?, now: Instant = Instant.now()): Notice {
  val seen = clockOf(since ?: now, now)
  val why = gone.end?.words(now)
  val read = txt(if (gone.deleted || why != null) R.string.object_gone_here_deleted else R.string.object_gone_here_what, seen)
  return Notice(Cause.INFO, txt(if (gone.deleted) R.string.delete_gone else R.string.object_gone_here), listOfNotNull(why, read).joined("\n"), tone = Tone.CAUTION, freshness = Freshness.Last)
}

/** Why the pod is gone, and how long ago. */
private fun PodEnd.words(now: Instant): Txt = listOfNotNull(said, at?.let { ObjectFacts.ago(it, now) }).joined(" · ")
