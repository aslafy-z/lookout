package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.ui.logs.lastLogLine
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.navigation.OwnerKind
import casa.nerds.lookout.navigation.ExplainKey
import kotlinx.serialization.json.JsonObject
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.machines.rememberClusterData
import casa.nerds.lookout.ui.integrations.rememberManagedIndex
import casa.nerds.lookout.navigation.objectKeyOf
import casa.nerds.lookout.integrations.ManagedIndex
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.PageSkeleton
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.machines.rememberVolumeFiles
import casa.nerds.lookout.ui.components.SectionTitle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.rememberLogsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.copyToClipboard
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.NetworkPolicyPages
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.KopiurWrites
import casa.nerds.lookout.kube.VeleroWrites
import casa.nerds.lookout.kube.VeleroFile
import casa.nerds.lookout.kube.VeleroFiles
import casa.nerds.lookout.navigation.VeleroFileKey
import casa.nerds.lookout.ui.integrations.VeleroCommandSheet
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.ui.logs.podLogs
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.ClaimMetrics
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.PodMetrics
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.MetricsSource
import casa.nerds.lookout.ui.components.metricsSource
import casa.nerds.lookout.ui.components.offeredMetricsSource
import casa.nerds.lookout.ui.forward.ForwardSheet
import casa.nerds.lookout.ui.forward.canForward
import casa.nerds.lookout.ui.forward.forwardInMenu
import casa.nerds.lookout.ui.forward.forwardable
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.integrations.FluxDrift
import casa.nerds.lookout.ui.integrations.argoProjectSections
import casa.nerds.lookout.ui.integrations.designedOverview
import casa.nerds.lookout.ui.integrations.CriticalAlerts
import casa.nerds.lookout.ui.integrations.rememberAlertsAbout
import casa.nerds.lookout.ui.integrations.shownCritical
import casa.nerds.lookout.ui.integrations.rememberProjectApps
import casa.nerds.lookout.ui.shell.DebugContainerFlow
import casa.nerds.lookout.ui.shell.ShellConnect
import casa.nerds.lookout.ui.shell.debugLabel
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.number
import java.time.Instant
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.VolumeUse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.Owned
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.integrations.ArgoManaged
import casa.nerds.lookout.ui.integrations.rememberArgoOrphans
import androidx.compose.material3.ExperimentalMaterial3Api
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoRefreshState
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.ui.integrations.argoNotice
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.ui.components.clockOf
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Cause

/** The page of the object [key]. [above] goes under its header: the chips that choose among the CephClusters of the Ceph view. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObjectScreen(key: ObjectKey, onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit, above: @Composable () -> Unit = {}) {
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
  // The file of Velero whose command a read-only cluster shows in place of a request.
  var veleroCommand by remember { mutableStateOf<VeleroFile?>(null) }
  var removing by remember { mutableStateOf<WriteAction.Delete?>(null) }
  // What the last action answered, or a fact of the phone that kept it aside (no browser for a published host).
  var notice by remember { mutableStateOf<Notice?>(null) }
  val tell = { told: Notice? -> notice = told }
  val done = { text: String -> tell(ActionNotices.done(raw(text))) }
  var shell by remember { mutableStateOf<ShellAsk?>(null) }
  var debugging by remember { mutableStateOf<ShellAsk?>(null) }
  // The lists of the Overview unfolded in place past their first rows, by key.
  var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
  var forwarding by remember { mutableStateOf(false) }
  var editing by rememberSaveable { mutableStateOf(false) }
  var creating by rememberSaveable { mutableStateOf(false) }
  var recreating by rememberSaveable { mutableStateOf(false) }
  var createdJob by remember { mutableStateOf<ObjectKey?>(null) }
  // Only what opened is worth finding again.
  // The page a list shows by itself was not opened by the person: it is no recent of theirs.
  LaunchedEffect(state is ObjectUiState.Ready, atRest) { if (state is ObjectUiState.Ready && !atRest) app.recents.opened(key) }
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val pinned = key in pins

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val context = app.clusters.selected.collectAsStateWithLifecycle().value?.context
    val shown = (state as? ObjectUiState.Ready)?.detail
    val alerts = if (shown != null) rememberAlertsAbout(key) else emptyList()
    PageHeader(key.name, key.subtitle(), key.copies(context), onBack, PageHealth.beside(shown?.health, critical = alerts.any { it.critical })) {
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
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(if (s.deleted) R.string.delete_gone else R.string.object_gone), style = MaterialTheme.typography.headlineSmall)
          Text(stringResource(if (s.deleted) R.string.delete_gone_what else R.string.object_gone_what, key.kind), style = MaterialTheme.typography.bodyMedium)
          val logs = if (s.store != null) stringResource(R.string.object_gone_logs, s.store) else if (s.logged) stringResource(R.string.object_gone_no_store) else null
          logs?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          LinksRow(withNamespace(key.namespace, s.ways), navigate)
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
          veleroCommand = null
          shell = null
          debugging = null
          forwarding = false
        }
        // What needs the cluster is off on a read-only cluster, offline, or while its API server does not answer.
        val off = rememberActionsOff()
        val readOnly = off != null || gone != null
        val again = if (gone != null) createAgain(key, d.edits?.obj) else null
        // A log held from an earlier visit opens offline too; another needs the cluster, and of an object that is gone the log store.
        val logsOff = rememberLogsOff()
        val logsOn = { logs: NavKey -> logsOff(logs) == null && (gone == null || gone.logs != null) }
        // A rollout that runs is told by its watch; without one, by the last read of the page.
        val watched by viewModel.rollout.collectAsStateWithLifecycle()
        val rollout = watched ?: d.rollout?.takeIf { it.running }
        val shellPods = d.pod?.let(::listOf) ?: d.pods
        // Who puts the object back as Git has it, named for the warning of a change.
        val owner = d.owner?.takeIf { it.gitOps }?.label?.text()
        // The caution of a change on an object Git keeps, for the sheets of its changes.
        val managed = owner?.let { managedCaution(d, it) }
        val logPod = d.pod ?: d.pods.firstOrNull()
        val volumeFiles = rememberVolumeFiles(d.volume)
        val claim = key.kind == "PersistentVolumeClaim" && key.group.isNullOrEmpty() && key.namespace != null
        val volumeUse = if (claim) rememberVolumeUse() else null
        val projectApps = d.argoProject?.scope?.let { rememberProjectApps(it) }
        // An Argo CD app being refreshed or synced is told by its watch; without one, by the last read of the page.
        val argoLive by viewModel.argo.live.collectAsStateWithLifecycle()
        val argoFollow by viewModel.argo.follow.collectAsStateWithLifecycle()
        val shownObject = argoLive?.designed ?: d.designed
        val argoTold = (shownObject as? DesignedObject.Application)?.takeIf { gone == null }?.let { ArgoProgress.told(it.app, argoFollow, Instant.now()) }
        val argoLine = argoNotice(argoTold)
        // What an Argo CD app manages, merged with its last sync, for its Resources tab: worked out off the main thread.
        val argoApp = shownObject as? DesignedObject.Application
        val argoOrphans = rememberArgoOrphans(argoApp?.app)
        val argoManaged by produceState<Managed?>(null, argoApp, argoOrphans) { value = argoApp?.let { a -> withContext(Dispatchers.Default) { ArgoManaged.of(a.app, a.view, argoOrphans) } } }
        val resourcesFilter = rememberResourcesFilter()
        val openResources = { filter: ManagedFilter ->
          resourcesFilter.filter = filter
          resourcesFilter.kind = null
          tab = PageTab.RESOURCES
        }
        val designed = designedOverview(shownObject, readOnly, navigate, argoFollow, argoManaged, openResources) { pending = it }
        // What a Flux Kustomization applied, from its inventory, each with what Lookout's index holds of it.
        val fluxManaged = d.kustomization?.let { rememberFluxManaged(it) }
        // What an object of a custom kind owns through ownerReferences: what its operator made for it.
        val owned = if (argoApp == null && d.kustomization == null) rememberOwned(key, d.uid) else null
        // A Crossplane composite names what it is made of: each part with its own state.
        val composite = d.composite?.let { rememberComposite(key, d.uid, it, owned) }
        val resources = argoManaged?.takeIf { designed != null } ?: fluxManaged ?: composite ?: owned
        val shellable = shellPods.any { it.runningContainers.isNotEmpty() }
        val ns = key.namespace
        val replicas = d.replicas
        val ask =
          @Composable { action: WriteAction, primary: Boolean ->
            // A file of Velero is read on a read-only cluster too: there the page gives the velero command instead of a request.
            // A refresh asked here turns its button until Argo CD has done it.
            val busy = action is WriteAction.ArgoRefresh && argoTold?.refresh == ArgoRefreshState.Waiting
            PageAction(stringResource(labelOf(action)), roleOf(action), primary, enabled = !readOnly || (gone == null && action is WriteAction.VeleroDownload && off == ActionsOff.READ_ONLY), menu = inMenu(action), busy = busy) {
              if (action is WriteAction.VeleroDownload) {
                val file = VeleroFile(action.namespace, action.name, action.ownerKind, action.targets.first())
                when {
                  off == ActionsOff.READ_ONLY -> veleroCommand = file
                  viewModel.veleroFresh(file) -> navigate(VeleroFileKey(file))
                  else -> pending = action.copy(request = VeleroFiles.requestName(action.name, java.util.UUID.randomUUID().toString()))
                }
                return@PageAction
              }
              // The Job is named after the second it was asked for, so the dry run and the request name the same one.
              pending =
                when (action) {
                  is WriteAction.RunCronJob -> action.copy(job = WorkloadWrites.jobName(action.name, Instant.now().epochSecond))
                  // Velero's backup and restore are named after the second they were asked for, as velero names them.
                  is WriteAction.VeleroBackupNow -> action.copy(backup = VeleroWrites.timestamped(action.name, Instant.now()))
                  is WriteAction.VeleroRestore -> action.copy(restore = VeleroWrites.timestamped(action.name, Instant.now()))
                  // Kopiur's snapshot, restore and new claim are named after the second they were asked for, as its plugin names them.
                  is WriteAction.KopiurBackupNow -> action.copy(snapshot = KopiurWrites.manualName(action.name, Instant.now()))
                  is WriteAction.KopiurRestore -> Instant.now().let { at -> action.copy(restore = KopiurWrites.restoreName(action.name, at), target = KopiurWrites.restoredClaim(action.claim, at)) }
                  is WriteAction.KopiurRun -> action.copy(at = KopiurWrites.runAt(Instant.now()))
                  else -> action
                }
            }
          }
        // On a page without logs, bringing a Flux object up to date or syncing an Argo CD app is what it is opened for.
        // A backup or a restore is opened to know how it went: its log comes first.
        val integration =
          (argoLive?.actions ?: d.actions).map {
            ask(it, logPod == null && (it is WriteAction.FluxReconcile || it is WriteAction.ArgoSync || it is WriteAction.ArgoTerminate || (it is WriteAction.VeleroDownload && it.targets.first() in VeleroFiles.LOGS)))
          }
        val general =
          listOfNotNull(
            logPod?.let { pod ->
              val kept = gone?.logs
              val failing = d.pod ?: d.pods.firstOrNull { it.problem != null }
              val logs =
                when {
                  kept != null -> kept
                  d.pod != null -> podLogs(pod, preferPrevious = false)
                  // One failing pod tells more than all of them merged.
                  failing != null -> podLogs(failing, preferPrevious = true)
                  d.pods.size > 1 -> LogsKey(key.namespace.orEmpty(), key.name, kind = key.kind)
                  else -> LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name)
                }
              PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true, enabled = logsOn(logs)) { navigate(logs) }
            },
            // A CronJob's log is its latest run's, every pod of that Job merged.
            d.latestRun?.takeIf { logPod == null }?.let { job -> ns?.let { n -> LogsKey(n, job, kind = "Job").let { logs -> PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true, enabled = logsOn(logs)) { navigate(logs) } } } },
            logPod?.let { PageAction(stringResource(R.string.shell), ActionRole.READ, enabled = shellable && !readOnly) { shell = ShellAsk(shellPods, null) } },
            if (ns != null && forwardable(key.kind, key.group, shellPods)) PageAction(stringResource(R.string.forward_port), ActionRole.READ, enabled = !readOnly && canForward(key.kind, key.group, shellPods) && d.forwardBlock == null, menu = forwardInMenu(key.kind, key.group)) { forwarding = true } else null,
            createdJob?.let { made -> PageAction(stringResource(openMade(made)), ActionRole.READ) { navigate(made) } },
            volumeFiles?.let { files -> PageAction(stringResource(R.string.machine_files), ActionRole.READ, enabled = files.open != null && gone == null) { files.open?.let(navigate) } },
            // The fields of a built-in kind are known or a search away; those of a custom kind are told nowhere else, so it keeps a button.
            d.explain?.let { PageAction(stringResource(R.string.explain_open), ActionRole.READ, menu = true, folded = !Owned.reads(key.kind, it.group)) { navigate(it) } },
            // One action for every edit, the first of the changes so it keeps a button: its sheet lists the ones this kind takes.
            d.edits?.let { PageAction(stringResource(R.string.edit), ActionRole.CHANGE, enabled = !readOnly) { editing = true } },
            // A debug container is added to the pod, so it is a change, seldom needed: the first to go in the menu.
            d.pod?.let { pod -> PageAction(stringResource(debugLabel(pod)), ActionRole.CHANGE, enabled = !readOnly && pod.runningContainers.isNotEmpty(), menu = true) { debugging = ShellAsk(listOf(pod), null) } },
            if (again != null) PageAction(stringResource(R.string.create_again), ActionRole.CHANGE, enabled = off == null) { recreating = true }
            else createStart(key, d.edits?.obj)?.let { PageAction(stringResource(if (it.from == null) R.string.create_here else R.string.create_duplicate), ActionRole.CHANGE, enabled = !readOnly, menu = true) { creating = true } },
            if (ns != null && key.builtIn in KubeWrites.RESTARTABLE) ask(WriteAction.Restart(key.kind, ns, key.name), false) else null,
            if (ns != null && replicas != null && key.builtIn in KubeWrites.SCALABLE && d.managedBy == null) ask(WriteAction.Scale(key.kind, ns, key.name, replicas, replicas, d.autoscaler), false) else null,
            // An autoscaler's page changes its range, the count it keeps the workload within.
            d.autoscaler?.takeIf { ns != null && key.builtIn == "HorizontalPodAutoscaler" }?.let { ask(WriteAction.AutoscalerRange(ns!!, it.name, it.min, it.max, it.min, it.max), false) },
            removal(d, ns, readOnly) { removing = it },
          )
        // The actions of the integration a page is opened for come before the edits every object has.
        val actions = if (integration.any { it.primary }) integration + general else general + integration
        val dimmed =
          when {
            gone != null -> stringResource(R.string.object_gone_actions)
            volumeFiles?.reason != null -> volumeFiles.reason
            !readOnly && d.deleting != null && actions.any { it.role == ActionRole.DESTRUCTIVE && !it.enabled } -> stringResource(if (d.pod != null) R.string.delete_force_wait else R.string.delete_already)
            off != null && actions.any { !it.enabled } -> off.reason()
            shellPods.isNotEmpty() && !shellable -> stringResource(R.string.shell_none_running)
            d.forwardBlock != null -> d.forwardBlock.text()
            else -> null
          }
        // metrics-server has no volume figures: a claim's tab needs a metrics store. Larger than a phone the tab stands from
        // the first frame on the source last found; a phone offers it once the source is read.
        val source = if (LocalPane.current.large) offeredMetricsSource() else metricsSource()
        val metrics = source != MetricsSource.NONE && (if (claim) source == MetricsSource.STORE else key.namespace != null && shellPods.isNotEmpty())
        val crashLine = rememberCrashLine(d.failingPod)
        val model = remember(d, context, crashLine) { d.model(context, crashLine) }
        // From the card of an object in trouble to its resources that need a look; the log of what crashed is in the action bar.
        val ways = if ((fluxManaged ?: composite ?: owned)?.let { it.look > 0 } == true) mapOf(Fix.RESOURCES to { openResources(ManagedFilter.LOOK) }) else emptyMap()
        val instances = rememberInstancesTab(d.customKind, navigate)
        val list = rememberLazyListState()
        // A list resting at its top keeps its first row in place when a block comes above it: the block of a rollout or of what
        // runs on an Argo CD app is brought into view, and so are the alerts, read after the object.
        val block = rollout != null || argoTold != null
        LaunchedEffect(block, alerts.isNotEmpty()) { if ((block || alerts.isNotEmpty()) && list.firstVisibleItemIndex <= 1 && list.firstVisibleItemScrollOffset == 0) list.scrollToItem(0) }
        // A published host opens in the browser; without one, the action bar says so.
        val browse = { url: String -> if (!openBrowser(activity, url)) tell(ActionNotices.info(txt(R.string.oidc_no_browser))) }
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
          // A pull on a claim's page asks the kubelets again too, on a definition's page the objects of its kind.
          onPull = {
            viewModel.pull()
            volumeUse?.refresh(Priority.USER)
            instances?.refresh?.invoke()
          },
          overview = list,
          admission = admissionTab(d.admission, navigate),
          // A line of the YAML tab says what its field is, and opens the page of its kind at it.
          explain = d.explain?.let { { key: ExplainKey -> navigate(key) } },
          banners = {
            // The banner is the way to the owner: a tap opens it.
            d.owner?.let { o ->
              val name = o.label.text()
              OwnerBanner(gitOpsLine(d, name).text(), stringResource(R.string.owner_open, name), o.target?.let { t -> { navigate(t) } })
            }
            d.managedBy?.let { m ->
              val name = stringResource(R.string.owner_object, m.kind, m.name)
              OwnerBanner(stringResource(R.string.object_owned_by, m.kind, m.name), stringResource(R.string.owner_open, name)) { navigate(ObjectKey(m.kind, m.namespace, m.name)) }
            }
          },
          links = {
            // Links on one line that scrolls sideways: the tabs below need the height. An object the
            // Overview lists (the pods of a workload, the pods that mount a claim) gets no chip.
            LinksRow(remember(d) { withNamespace(key.namespace, d.links.filter { it.target !in d.listed() }) }.let { links -> gone?.let { (it.ways + links).distinctBy { l -> l.target } } ?: links }, navigate)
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
              navigate,
              readOnly,
              logsOn,
              browse,
              unfolded = unfolded,
              onUnfold = { list -> unfolded = if (list in unfolded) unfolded - list else unfolded + list },
              onDebug = { container -> d.pod?.let { debugging = ShellAsk(listOf(it), container) } },
              volumeUse = volumeUse,
              projectApps = projectApps,
              onRetry = viewModel::pull,
            ) { container ->
              shell = ShellAsk(shellPods, container)
            }
            designed?.items?.invoke(this)
            (fluxManaged ?: composite ?: owned)?.let { m -> item(key = "managed") { ResourcesRow(m, stringResource(R.string.flux_resources_none), openResources) } }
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
          // What runs on an Argo CD app is told over an older notice; once it ended, a newer notice wins.
          val argoShown = argoLine?.takeIf { it.inFlight || notice == null }
          ActionBar(actions, reason = dimmed, notice = argoShown?.notice ?: notice)
          designed?.sheets?.invoke()
          shell?.let { ask ->
            ShellConnect(ask.pods, ask.container) { opened ->
              shell = null
              opened?.let(navigate)
            }
          }
          debugging?.let { ask ->
            DebugContainerFlow(ask.pods.single(), ask.container) { opened ->
              debugging = null
              opened?.let(navigate)
            }
          }
          if (forwarding && ns != null) ForwardSheet(key.builtIn.orEmpty(), ns, key.name, shellPods) { forwarding = false }
          if (creating) createStart(key, d.edits?.obj)?.let { CreateFlow(it, navigate) { creating = false } }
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
            EditFlow(source, key, viewModel.cluster.orEmpty(), managed, viewModel.target?.let(viewModel::writer) ?: viewModel::write, { viewModel.schemaFields(source) }, { viewModel.refresh() }, viewModel.target, d.admission, gone = gone != null) { message ->
              editing = false
              if (message != null) {
                done(message)
                viewModel.refresh()
              }
            }
          }
          removing?.let { action ->
            ConfirmDelete(action, managed, d.pod?.metadata?.finalizers.orEmpty(), { viewModel.deleteScope(d) }, viewModel.target?.let(viewModel::writer) ?: viewModel::write, viewModel.target, d.admission) { message ->
              removing = null
              if (message != null) {
                done(message)
                viewModel.refresh()
              }
            }
          }
          veleroCommand?.let { file -> VeleroCommandSheet(file) { veleroCommand = null } }
          pending?.let { action ->
            ConfirmWrite(action, managed?.takeIf { heldInGit(action) }, viewModel.target?.let(viewModel::writer) ?: viewModel::write, viewModel.target, d.admission) { message ->
              pending = null
              if (message != null && action is WriteAction.VeleroDownload) {
                navigate(VeleroFileKey(VeleroFile(action.namespace, action.name, action.ownerKind, action.targets.first())))
              } else if (message != null) {
                createdJob =
                  when (action) {
                    is WriteAction.RunCronJob -> ObjectKey("Job", action.namespace, action.job)
                    is WriteAction.VeleroBackupNow -> ObjectKey("Backup", action.namespace, action.backup, VeleroPages.GROUP)
                    is WriteAction.VeleroRestore -> ObjectKey("Restore", action.namespace, action.restore, VeleroPages.GROUP)
                    is WriteAction.KopiurBackupNow -> ObjectKey("Snapshot", action.namespace, action.snapshot, KopiurPages.GROUP)
                    is WriteAction.KopiurRestore -> ObjectKey("Restore", action.namespace, action.restore, KopiurPages.GROUP)
                    else -> null
                  }
                done(createdJob?.let { app.getString(madeNotice(it), it.name) } ?: message)
                // A refresh or a sync of an Argo CD app is then followed: its line takes the place of the notice.
                val followed =
                  when (action) {
                    is WriteAction.ArgoRefresh -> true.also { viewModel.argo.refreshAsked(action.hard) }
                    is WriteAction.ArgoSync,
                    is WriteAction.ArgoRollback -> true.also { viewModel.argo.syncAsked() }
                    else -> false
                  }
                if (followed) tell(null)
                viewModel.refresh()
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
private fun removal(d: ObjectDetail, namespace: String?, readOnly: Boolean, ask: (WriteAction.Delete) -> Unit): PageAction? {
  if (d.managedBy != null || d.path.isEmpty()) return null
  // A Velero backup goes through a DeleteBackupRequest, among its page's actions: a delete of the object alone leaves its files.
  if (d.key.kind == "Backup" && d.key.group == VeleroPages.GROUP) return null
  val key = d.key
  val pod = d.pod
  val delete = WriteAction.Delete(d.path, key.kind, key.group, namespace.orEmpty(), key.name, d.uid.ifEmpty { null }, owned = pod?.metadata?.ownerReferences?.isNotEmpty() == true)
  if (pod != null && d.deleting != null) {
    val force = delete.copy(force = true)
    return PageAction(stringResource(labelOf(force)), ActionRole.DESTRUCTIVE, enabled = !readOnly && Deletes.forceable(d.deleting, Instant.now())) { ask(force) }
  }
  return PageAction(stringResource(labelOf(delete)), ActionRole.DESTRUCTIVE, enabled = !readOnly && d.deleting == null, menu = pod == null) { ask(delete) }
}

/** The objects the Overview of this page lists as rows: its pods, the entries of its kind and the autoscalers and budgets that open an object. */
private fun ObjectDetail.listed(): Set<NavKey> =
  (pods.map { ObjectKey("Pod", it.metadata.namespace, it.metadata.name) } + (page?.entries.orEmpty() + page?.lists.orEmpty().flatMap { it.entries } + scrapedBy + guards).mapNotNull { e -> e.target?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) } }).toSet()

/** A shell or a debug container asked for from this page: the pods to pick from, and the container tapped if one was. */
private class ShellAsk(val pods: List<KubePod>, val container: String?)

/** The chips that open the objects around a page's, on one line that scrolls sideways; nothing without [links]. */
@Composable
fun LinksRow(links: List<Link>, navigate: (NavKey) -> Unit) {
  if (links.isEmpty()) return
  LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(links) { link -> LinkChip(link) { navigate(link.target) } } }
}

/** The [alerts] about a page's object, under its state: the critical ones a row each, the others counted on a chip that opens Alerts. */
@Composable
fun AlertsAbout(alerts: List<AmAlert>, navigate: (NavKey) -> Unit) {
  CriticalAlerts(alerts, navigate)
  val more = alerts.size - shownCritical(alerts)
  if (more > 0) LinkChip(Link(txt(if (more < alerts.size) R.string.link_alerts_more else R.string.link_alerts), "$more", AlertsKey)) { navigate(AlertsKey) }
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
    Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(link.label.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(link.name, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 240.dp))
    }
  }
}

/** The last line of the log of [pod] when a container of it crashed; null until it is read, and when there is none. */
@Composable
private fun rememberCrashLine(pod: KubePod?): String? {
  if (pod == null || !PodTrouble.crashed(pod)) return null
  val namespace = pod.metadata.namespace.orEmpty()
  val target = PodLogs.target(pod, preferPrevious = true)
  // Another run ended, another line: the one before stays until it is read.
  val read = rememberRead("crash-line|$namespace|${pod.metadata.name}|${target.container}|${pod.restarts}", ClusterData.SLOW_POLL) { kube().lastLogLine(namespace, pod.metadata.name, target.container, target.previous) }?.collectOnPage()?.value
  val last = remember(namespace, pod.metadata.name, target.container) { arrayOfNulls<String>(1) }
  if (read != null && (read.value != null || read.fetchedAt > 0)) last[0] = read.value
  return last[0]
}

/** What the pod, or the pods of a workload, use of what they ask for and may use. */
private fun LazyListScope.resources(d: ObjectDetail, navigate: (NavKey) -> Unit) {
  val asks = d.asks ?: return
  val namespace = d.key.namespace ?: return
  item(key = "resources") { ResourcesSection(namespace, asks, d.pod?.let(::listOf) ?: d.pods, one = d.pod != null, d.devices, navigate) }
}

/**
 * What only this object's kind shows at the top of its Overview, above the sections every page
 * has: a rollout that runs, the tiles, the rows and list of its kind, the apps and roles of an
 * AppProject ([projectApps] once read), its containers, its pods, the endpoints of a Service.
 * [onRetry] reads the page again, for a list whose read failed.
 */
private fun LazyListScope.kindOverview(
  d: ObjectDetail,
  rollout: Rollout?,
  navigate: (NavKey) -> Unit,
  readOnly: Boolean,
  logsOn: (NavKey) -> Boolean,
  browse: (String) -> Unit,
  unfolded: List<String>,
  onUnfold: (String) -> Unit,
  onDebug: (container: String) -> Unit,
  volumeUse: Resource<VolumeUse>?,
  projectApps: List<ArgoApp>?,
  onRetry: () -> Unit,
  onShell: (container: String) -> Unit,
) {
  val cap = ObjectLists.CAP
  rollout?.let { item(key = "rollout") { RolloutSection(it, navigate) } }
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
      rowList("quota-rows", d.quotas) { q -> QuotaRow(q, named) }
    }
    if (d.failing.isNotEmpty()) {
      item(key = "failing") { SectionTitle(stringResource(R.string.object_failing_pods, d.failing.size)) }
      rowList("failing-rows", d.failing, cap) { p -> PodRow(p, navigate) }
    }
    // A claim's fill, between what it asks for and the pods that mount it.
    if (volumeUse != null && d.key.kind == "PersistentVolumeClaim" && d.key.group.isNullOrEmpty()) {
      d.key.namespace?.let { ns -> item(key = "use") { ClaimUse(ns, d.key.name, mounted = page.entries.isNotEmpty(), volumeUse, clusterFixes(navigate, null)[Fix.SEE_ACCESS]) } }
    }
    if (page.entries.isNotEmpty()) {
      val entries = page.entries
      val open = "entries" in unfolded
      // Search lists the pods that mount a claim, the Jobs of a CronJob, all a namespace holds and the pods a
      // policy picks when its key says how; other lists unfold here.
      val query = page.search ?: ObjectLists.entriesQuery(d.key)
      val more: (@Composable RowScope.() -> Unit)? =
        if (entries.size > cap || (query != null && d.key.kind == "Namespace")) ({ SeeAll(entries.size, query, open, counted = d.key.kind == "Namespace", { onUnfold("entries") }, navigate) }) else null
      page.listTitle?.let { item(key = "list") { SectionTitle(it.text(), trailing = more) } }
      val glyphs = entries.any { it.ok != null || it.look }
      // A namespace lists every kind it holds: Search lists the objects themselves.
      rowList("entries", entries, if (open || d.key.kind == "Namespace") entries.size else cap) { e -> EntryRow(e, glyphs, navigate, browse) }
      if (page.listTitle == null && more != null) item(key = "entries-all") { Row(content = more) }
    } else if (page.failed != null) {
      // What the list is read from could not be read: a failed read of the section, never an empty list.
      val failed = page.failed
      page.listTitle?.let { item(key = "list") { SectionTitle(it.text()) } }
      item(key = "entries-failed") { ReadFailed(failed, other = R.string.entries_not_read, seeAccess = clusterFixes(navigate, null)[Fix.SEE_ACCESS], onRetry = onRetry) }
    } else {
      page.empty?.let { empty ->
        page.listTitle?.let { item(key = "list") { SectionTitle(it.text()) } }
        item(key = "entries-empty") { EmptyNote(empty.text()) }
      }
    }
    page.lists.forEach { list ->
      val open = list.key in unfolded
      val more: (@Composable RowScope.() -> Unit)? = if (list.entries.size > cap) ({ SeeAll(list.entries.size, list.search, open, counted = false, { onUnfold(list.key) }, navigate) }) else null
      item(key = "list-${list.key}") { SectionTitle(list.title.text(), trailing = more) }
      list.empty?.takeIf { list.entries.isEmpty() }?.let { empty -> item(key = "empty-${list.key}") { EmptyNote(empty.text()) } }
      val glyphs = list.entries.any { it.ok != null || it.look }
      rowList("rows-${list.key}", list.entries, if (open) list.entries.size else cap) { e -> EntryRow(e, glyphs, navigate, browse) }
    }
  }
  if (d.page == null) resources(d, navigate)
  d.argoProject?.let { argoProjectSections(it, projectApps, unfolded, onUnfold, navigate, browse) }
  if (d.containers.isNotEmpty()) {
    item(key = "containers") { SectionTitle(stringResource(R.string.list_containers)) }
    // The shell sheet opens in the containers and sidecars that run, and a debug container goes next to one; a plain init container offers neither.
    val shells = d.pod?.runningContainers.orEmpty().toSet()
    val debug = d.pod?.let(::debugLabel) ?: R.string.debug_action
    // A container's log, init ones included, opens on that container; on the run that ended when it waits to start again.
    val logs: ((String) -> Unit)? = d.pod?.let { pod -> { name -> navigate(podLogs(pod, name)) } }
    rowList("container-rows", d.containers) { c ->
      val logsEnabled = d.pod?.let { logsOn(podLogs(it, c.spec.title)) } ?: true
      ContainerRow(c, d.problem.takeIf { d.failingPod == null }, onShell.takeIf { c.spec.title in shells }, onDebug.takeIf { c.spec.title in shells }, debug, logs.takeIf { PodLogs.hasLog(c.status) }, logsEnabled, shellEnabled = !readOnly)
    }
  }
  d.policies?.takeIf { it.policies.isNotEmpty() }?.let { p ->
    // What the policies that pick the pod make of its traffic, then each of them, opening its page.
    val (rows, entries) = NetworkPolicyPages.podRows(p)
    val open = "policies" in unfolded
    val more: (@Composable RowScope.() -> Unit)? = if (entries.size > cap) ({ SeeAll(entries.size, null, open, counted = false, { onUnfold("policies") }, navigate) }) else null
    item(key = "policies") { SectionTitle(stringResource(R.string.list_network_policies), trailing = more) }
    item(key = "policy-stance") { Facts(rows) }
    rowList("policy-rows", entries, if (open) entries.size else cap) { e -> EntryRow(e, glyphs = false, navigate, browse) }
  }
  if (d.pods.isNotEmpty()) {
    // Past the cap, the pods of a workload or a Job open in Search, which pages through them.
    val more: (@Composable RowScope.() -> Unit)? = if (d.pods.size > cap) ({ SeeAll(d.pods.size, ObjectLists.podsQuery(d.key), open = false, counted = true, {}, navigate) }) else null
    item(key = "pods") { SectionTitle(stringResource(R.string.object_pods, d.pods.size), trailing = more) }
    rowList("pod-rows", d.pods, cap) { p -> PodRow(p, navigate) }
  }
  // Credentials that may read the object but not the pods it shows: the section says so where the pods would be.
  d.podsRefused?.let { refused ->
    // A budget lists the pods it covers, a claim those that mount it, under their own title.
    val title =
      when (d.key.kind) {
        "PodDisruptionBudget" -> R.string.list_pods_covered
        "PersistentVolumeClaim" -> R.string.list_mounted_by
        else -> R.string.object_pods_unread
      }
    // A namespace's own page names itself.
    val namespace = d.key.namespace ?: d.key.name.takeIf { d.key.kind == "Namespace" }.orEmpty()
    item(key = "pods") { SectionTitle(stringResource(title)) }
    item(key = "pods-refused") { NoticeView(refused.toNotice(Scope.SECTION).copy(body = txt(R.string.object_pods_not_allowed, namespace)), fixes = clusterFixes(navigate, null)) }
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
  if (d.scrapedBy.isNotEmpty()) {
    item(key = "scraped-by") { SectionTitle(stringResource(R.string.mon_scraped_by)) }
    rowList("scraped-by-rows", d.scrapedBy) { e -> EntryRow(e, glyphs = false, navigate, browse) }
  }
}

/** The big numbers of a kind, as tiles, four a row at most; the tiles of a row take the height of the tallest. */
@Composable
internal fun Stats(stats: List<Stat>) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    stats.chunked(STATS_A_ROW).forEach { row -> StatRow(row) }
  }
}

/** Tiles a row at most: four share a phone's width. */
private const val STATS_A_ROW = 4

@Composable
private fun StatRow(stats: List<Stat>) {
  Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    stats.forEach { s ->
      Surface(shape = Corners.card, color = if (s.warn) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
          // Four tiles share a phone's width: a long value shrinks to fit whole rather than being cut.
          val value = MaterialTheme.typography.number.copy(color = if (s.warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurface)
          Selectable { BasicText(s.value.text(), style = value, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = value.fontSize)) }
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
          Column(Modifier.weight(1f).padding(end = 12.dp)) {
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

/** The Events tab of the object named [of]: a row about another object, a pod of a workload, names it. */
@Composable
internal fun Events(events: List<casa.nerds.lookout.kube.EventRow>, failure: ReadFailure? = null, seeAccess: (() -> Unit)? = null, onRetry: (() -> Unit)? = null, of: String? = null) {
  val now = rememberNow()
  LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    when {
      failure != null -> item { ReadFailed(failure, seeAccess = seeAccess, onRetry = onRetry) }
      // The tab is grayed then; a reader already on it when the last event goes reads this.
      events.isEmpty() -> item { EmptyNote(stringResource(R.string.events_none)) }
    }
    items(events, key = { it.key }) { e ->
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (e.isWarning) HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp)) else Box(Modifier.padding(8.dp))
        Selectable(Modifier.weight(1f)) {
          Column {
            Text("${e.reason}${if (e.occurrences > 1) " ×${e.occurrences}" else ""}", style = MaterialTheme.typography.titleSmall)
            if (of != null && e.objectName != null && e.objectName != of) Text("${e.objectKind?.lowercase()}/${e.objectName}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
            Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        Text(ago(e.lastSeen, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
      }
    }
  }
}

/** The label of the action that opens what a change made: a Job, a Velero backup or restore. */
private fun openMade(made: ObjectKey): Int =
  when (made.kind) {
    "Backup" -> R.string.write_open_backup
    "Snapshot" -> R.string.write_open_snapshot
    "Restore" -> R.string.write_open_restore
    else -> R.string.write_open_job
  }

/** What the page says once a change made [made]. */
private fun madeNotice(made: ObjectKey): Int =
  when (made.kind) {
    "Backup" -> R.string.write_velero_backup_created
    "Snapshot" -> R.string.write_kopiur_snapshot_created
    "Restore" -> R.string.write_velero_restore_created
    else -> R.string.write_job_created
  }

/**
 * Whether [action] changes what Git holds of the object, which its owner then puts back: a count,
 * a range, an edit, a pause, a suspend, a rollback. A restart (an annotation the diff of Argo CD
 * leaves out), a run, a backup, a refresh or a download change nothing of it.
 */
internal fun heldInGit(action: WriteAction): Boolean =
  action is WriteAction.Scale ||
    action is WriteAction.AutoscalerRange ||
    action is WriteAction.Edit ||
    action is WriteAction.EditYaml ||
    action is WriteAction.CronSuspend ||
    action is WriteAction.RolloutPause ||
    action is WriteAction.Rollback ||
    action is WriteAction.FluxSuspend ||
    action is WriteAction.VeleroPause ||
    action is WriteAction.KopiurSuspend

/**
 * What the sheet of a change on an object Argo CD or Flux keeps as Git has it tells, named
 * [owner]: the same fact as the banner, as a caution, because here the revert is a side effect
 * of what the person is about to confirm, with what to do instead.
 */
internal fun managedCaution(d: ObjectDetail, owner: String): Notice {
  val (title, body) =
    if (d.gitOpsOwner != null)
      when (d.gitOpsDrift) {
        ArgoDrift.REVERTED -> txt(R.string.managed_reverted, owner) to txt(R.string.managed_reverted_body)
        ArgoDrift.NEXT_SYNC -> txt(R.string.managed_next_sync, owner) to txt(R.string.managed_in_git)
        ArgoDrift.MANUAL -> txt(R.string.managed_drift, owner) to txt(R.string.managed_manual_body)
        null -> txt(R.string.managed_may, owner) to txt(R.string.managed_in_git)
      }
    else if (d.owner?.kind == OwnerKind.CROSSPLANE)
      if (d.crossplaneReverts) txt(R.string.managed_reverted, owner) to txt(R.string.managed_crossplane_body, owner)
      else txt(R.string.managed_left, owner) to txt(R.string.managed_crossplane_left_body, owner)
    else
      when (val drift = d.fluxDrift) {
        is FluxDrift.Reverted -> txt(R.string.managed_reconcile, owner) to txt(R.string.managed_reconcile_body, drift.interval)
        FluxDrift.Warned -> txt(R.string.managed_drift, owner) to txt(R.string.managed_upgrade_drift_body)
        FluxDrift.NextUpgrade -> txt(R.string.managed_upgrade, owner) to txt(R.string.managed_upgrade_body)
        FluxDrift.Suspended -> txt(R.string.managed_suspended, owner) to txt(R.string.managed_suspended_body)
        FluxDrift.Left -> txt(R.string.managed_left, owner) to txt(R.string.managed_left_body)
        null -> txt(R.string.managed_may, owner) to txt(R.string.managed_in_git)
      }
  return Notice(Cause.MANAGED, title, body, tone = Tone.CAUTION, scope = Scope.SECTION)
}

/**
 * The banner of an object Argo CD, Flux, Crossplane or Helm manages, named [owner]: what becomes of a live edit.
 * Argo CD reverts one only with self-heal. Flux reverts one at each reconcile of a Kustomization
 * and of a HelmRelease with drift detection on, unless the object is marked out of it; another
 * HelmRelease keeps it until an upgrade.
 * A Helm release only names itself: Helm puts nothing back between two upgrades.
 */
internal fun gitOpsLine(d: ObjectDetail, owner: String): Txt =
  if (d.gitOpsOwner != null)
    when (d.gitOpsDrift) {
      ArgoDrift.REVERTED -> txt(R.string.object_gitops_owner, owner)
      ArgoDrift.NEXT_SYNC -> txt(R.string.object_gitops_owner_next_sync, owner)
      ArgoDrift.MANUAL -> txt(R.string.object_gitops_owner_manual, owner)
      null -> txt(R.string.object_gitops_owner_unknown, owner)
    }
  else if (d.owner?.kind == OwnerKind.CROSSPLANE) txt(if (d.crossplaneReverts) R.string.object_gitops_owner else R.string.object_gitops_owner_flux_left, owner)
  else
    when (val drift = d.fluxDrift) {
      is FluxDrift.Reverted -> txt(R.string.object_gitops_owner_flux_reverted, owner, drift.interval)
      FluxDrift.Warned -> txt(R.string.object_gitops_owner_flux_warned, owner)
      FluxDrift.NextUpgrade -> txt(R.string.object_gitops_owner_flux_upgrade, owner)
      FluxDrift.Suspended -> txt(R.string.object_gitops_owner_flux_suspended, owner)
      FluxDrift.Left -> txt(R.string.object_gitops_owner_flux_left, owner)
      null -> txt(R.string.object_gitops_owner_unknown, owner)
    }

/** The Resources tab of a Flux Kustomization [obj]: its inventory, each object with what Search's index holds of it; null while it is worked out, or without an inventory. */
@Composable
private fun rememberFluxManaged(obj: JsonObject): Managed? {
  val data = rememberClusterData() ?: return null
  val index = rememberManagedIndex(data)
  val catalog = data.catalog.collectOnPage().value.value
  val managed by produceState<Managed?>(null, obj, index, catalog) { value = withContext(Dispatchers.Default) { ManagedIndex.flux(obj, { group, kind, namespace, name -> objectKeyOf(group, kind, namespace, name, catalog) }, index) } }
  return managed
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
@Composable
internal fun leftNotice(gone: ObjectUiState.Gone, since: Instant?): Notice {
  val seen = clockOf(since ?: Instant.now(), Instant.now())
  return Notice(Cause.INFO, txt(if (gone.deleted) R.string.delete_gone else R.string.object_gone_here), txt(if (gone.deleted) R.string.object_gone_here_deleted else R.string.object_gone_here_what, seen), tone = Tone.CAUTION, freshness = Freshness.Last)
}
