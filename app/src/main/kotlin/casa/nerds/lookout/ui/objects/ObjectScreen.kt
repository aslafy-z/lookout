package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.rotate
import casa.nerds.lookout.ui.machines.rememberVolumeFiles
import casa.nerds.lookout.ui.components.SectionTitle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.ClaimMetrics
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.PodMetrics
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.MetricsSource
import casa.nerds.lookout.ui.components.metricsSource
import casa.nerds.lookout.ui.components.highlightedYaml
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.components.rememberCollapsingHeader
import casa.nerds.lookout.ui.forward.ForwardSheet
import casa.nerds.lookout.ui.forward.canForward
import casa.nerds.lookout.ui.forward.forwardable
import casa.nerds.lookout.ui.integrations.rememberFiringAlerts
import casa.nerds.lookout.ui.shell.ShellConnect
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.number
import java.time.Instant
import kotlinx.coroutines.launch
import casa.nerds.lookout.data.Resource
import kotlinx.coroutines.delay
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import casa.nerds.lookout.ui.theme.Corners

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObjectScreen(key: ObjectKey, onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit) {
  val activity = LocalContext.current
  val app = activity.applicationContext as LookoutApplication
  val viewModel: ObjectViewModel = viewModel(key = key.toString()) { ObjectViewModel(app, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val pulling by viewModel.pulling.collectAsStateWithLifecycle()
  // While the page is on screen it reads the object again now and then, as the shared lists poll.
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(viewModel) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        delay(Resource.POLL)
        viewModel.poll()
      }
    }
  }
  // The tab shown, by what it is: its place moves when Metrics comes or goes.
  var tab by rememberSaveable { mutableStateOf(TAB_OVERVIEW) }
  var pending by remember { mutableStateOf<WriteAction?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  var shell by remember { mutableStateOf<ShellAsk?>(null) }
  var forwarding by remember { mutableStateOf(false) }
  var editing by rememberSaveable { mutableStateOf(false) }
  var creating by rememberSaveable { mutableStateOf(false) }
  var createdJob by remember { mutableStateOf<ObjectKey?>(null) }
  // Only what opened is worth finding again.
  LaunchedEffect(state is ObjectUiState.Ready) { if (state is ObjectUiState.Ready) app.recents.opened(key) }
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val pinned = key in pins

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
      Selectable(Modifier.weight(1f)) {
        Column {
          Text(key.name, fontFamily = Mono, style = MaterialTheme.typography.titleLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
          Text(listOfNotNull(key.kind, key.namespace).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      val context = app.clusters.selected.collectAsStateWithLifecycle().value?.context
      CopyMenu(key.name, listOf(stringResource(R.string.copy_name) to { key.name }, stringResource(R.string.copy_link) to { Links.text(key, context) }))
      IconButton(onClick = { app.recents.togglePin(key) }) {
        Icon(
          painterResource(if (pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin),
          contentDescription = stringResource(if (pinned) R.string.object_unpin else R.string.object_pin),
          tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    when (val s = state) {
      ObjectUiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      is ObjectUiState.Failed ->
        PullToRefreshBox(isRefreshing = pulling, onRefresh = viewModel::pull, modifier = Modifier.fillMaxSize()) {
          // Scrollable so a pull can read it again.
          Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { Selectable(Modifier.padding(16.dp)) { Text(s.message, color = MaterialTheme.colorScheme.error) } }
        }
      is ObjectUiState.Gone -> {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(R.string.object_gone), style = MaterialTheme.typography.headlineSmall)
          Text(stringResource(R.string.object_gone_what, key.kind), style = MaterialTheme.typography.bodyMedium)
          val logs = if (s.store != null) stringResource(R.string.object_gone_logs, s.store) else if (s.logged) stringResource(R.string.object_gone_no_store) else null
          logs?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        s.logs?.let { logs -> ActionBar(listOf(PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true) { navigate(logs) })) }
      }
      is ObjectUiState.Ready -> {
        val d = s.detail
        val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
        // A rollout that runs is told by its watch; without one, by the last read of the page.
        val watched by viewModel.rollout.collectAsStateWithLifecycle()
        val rollout = watched ?: d.rollout?.takeIf { it.running }
        val shellPods = d.pod?.let(::listOf) ?: d.pods
        // Who puts the object back as Git has it, named for the banner and for the warning of a change.
        val owner = d.gitOpsOwner?.let { stringResource(R.string.gitops_argo, it) } ?: d.fluxOwner?.let { (kind, name) -> stringResource(R.string.gitops_flux, kind, name) }
        // The header scrolls away with the tab content, so a tab gets the screen; the tab row stays.
        val collapsing = rememberCollapsingHeader()
        // Around the collapsing header: a pull opens the header first, then reads the object again.
        PullToRefreshBox(isRefreshing = pulling, onRefresh = viewModel::pull, modifier = Modifier.fillMaxSize()) {
          Column(Modifier.fillMaxSize().nestedScroll(collapsing.connection)) {
            Column(with(collapsing) { Modifier.header() }.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
              if (owner != null) {
                Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                  Text(stringResource(R.string.object_gitops_owner, owner), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                }
              }
              d.managedBy?.let { OwnedBanner(it) }
              Selectable {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                  Text(d.headline.text(), style = MaterialTheme.typography.headlineSmall)
                  if (d.problem != null) Text(d.problem.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
              }
              // Links on one line that scrolls sideways: the tabs below need the height. An object the
              // Overview lists (the pods of a workload, the pods that mount a claim) gets no chip.
              val alerts = rememberFiringAlerts(key)
              val links = remember(d) { d.links.filter { it.target !in d.listed() } }
              if (links.isNotEmpty() || alerts > 0) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  if (alerts > 0) item { LinkChip(Link(txt(R.string.link_alerts), "$alerts", AlertsKey)) { navigate(AlertsKey) } }
                  items(links) { link -> LinkChip(link) { navigate(link.target) } }
                }
              }
            }
            val logPod = d.pod ?: d.pods.firstOrNull()
            val volumeFiles = rememberVolumeFiles(d.volume)
            val shellable = shellPods.any { it.runningContainers.isNotEmpty() }
            val ns = key.namespace
            val replicas = d.replicas
            val ask =
              @Composable { action: WriteAction, primary: Boolean ->
                PageAction(stringResource(labelOf(action)), roleOf(action), primary, enabled = !readOnly, menu = inMenu(action)) {
                  // The Job is named after the second it was asked for, so the dry run and the request name the same one.
                  pending = if (action is WriteAction.RunCronJob) action.copy(job = WorkloadWrites.jobName(action.name, Instant.now().epochSecond)) else action
                }
              }
            val actions =
              listOfNotNull(
                logPod?.let { pod ->
                  val failing = d.pod ?: d.pods.firstOrNull { it.problem != null }
                  val logs =
                    when {
                      d.pod != null -> LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name, previous = pod.problem != null && pod.restarts > 0)
                      // One failing pod tells more than all of them merged.
                      failing != null -> LogsKey(failing.metadata.namespace.orEmpty(), failing.metadata.name, previous = failing.restarts > 0)
                      d.pods.size > 1 -> LogsKey(key.namespace.orEmpty(), key.name, kind = key.kind)
                      else -> LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name)
                    }
                  PageAction(stringResource(R.string.now_logs), ActionRole.READ, primary = true) { navigate(logs) }
                },
                logPod?.let { PageAction(stringResource(R.string.shell), ActionRole.READ, enabled = shellable && !readOnly) { shell = ShellAsk(shellPods, null) } },
                if (ns != null && forwardable(key.kind, key.group, shellPods)) PageAction(stringResource(R.string.forward_port), ActionRole.READ, enabled = !readOnly && canForward(key.kind, key.group, shellPods), menu = true) { forwarding = true } else null,
                createdJob?.let { job -> PageAction(stringResource(R.string.write_open_job), ActionRole.READ) { navigate(job) } },
                volumeFiles?.let { files -> PageAction(stringResource(R.string.machine_files), ActionRole.READ, enabled = files.open != null) { files.open?.let(navigate) } },
                // One action for every edit, the first of the changes so it keeps a button: its sheet lists the ones this kind takes.
                d.edits?.let { PageAction(stringResource(R.string.edit), ActionRole.CHANGE, enabled = !readOnly) { editing = true } },
                createStart(key, d.edits?.obj)?.let { PageAction(stringResource(if (it.from == null) R.string.create_here else R.string.create_duplicate), ActionRole.CHANGE, enabled = !readOnly, menu = true) { creating = true } },
                if (ns != null && key.kind in KubeWrites.RESTARTABLE) ask(WriteAction.Restart(key.kind, ns, key.name), false) else null,
                if (ns != null && replicas != null && key.kind in KubeWrites.SCALABLE && d.managedBy == null) ask(WriteAction.Scale(key.kind, ns, key.name, replicas, replicas), false) else null,
                d.pod?.let { pod -> ns?.let { ask(WriteAction.DeletePod(it, key.name, owned = pod.metadata.ownerReferences.isNotEmpty()), false) } },
              ) +
                // On a page without logs, bringing a Flux object up to date is what it is opened for.
                d.actions.map { ask(it, logPod == null && it is WriteAction.FluxReconcile) }
            val dimmed =
              when {
                volumeFiles?.reason != null -> volumeFiles.reason
                readOnly && actions.any { !it.enabled } -> stringResource(R.string.read_only_reason)
                shellPods.isNotEmpty() && !shellable -> stringResource(R.string.shell_none_running)
                else -> null
              }
            val claim = key.kind == "PersistentVolumeClaim" && key.group.isNullOrEmpty() && key.namespace != null
            // metrics-server has no volume figures: a claim's tab needs a metrics store.
            val source = metricsSource()
            val metrics = source != MetricsSource.NONE && (if (claim) source == MetricsSource.STORE else key.namespace != null && shellPods.isNotEmpty())
            val tabs = listOfNotNull(stringResource(R.string.object_overview), if (metrics) stringResource(R.string.object_metrics) else null, stringResource(R.string.object_events, d.events.size), stringResource(R.string.object_yaml))
            // Tabs follow a swipe, and a tap on a tab slides to it.
            val tabKeys = listOfNotNull(TAB_OVERVIEW, TAB_METRICS.takeIf { metrics }, TAB_EVENTS, TAB_YAML)
            val pager = rememberPagerState(initialPage = tabKeys.indexOf(tab).coerceAtLeast(0)) { tabs.size }
            val tabScope = rememberCoroutineScope()
            // Back on the page, the tab left may come later (Metrics once the metrics source is known):
            // until it is there, or until the person picks another, the page position does not replace it.
            var restoring by remember { mutableStateOf(true) }
            LaunchedEffect(tabKeys) {
              val i = tabKeys.indexOf(tab)
              if (i >= 0) {
                if (i != pager.currentPage) pager.scrollToPage(i)
                restoring = false
              }
            }
            LaunchedEffect(pager.isScrollInProgress) { if (pager.isScrollInProgress) restoring = false }
            LaunchedEffect(pager.currentPage, tabKeys) { if (!restoring) tabKeys.getOrNull(pager.currentPage)?.let { tab = it } }
            PrimaryTabRow(selectedTabIndex = pager.currentPage.coerceAtMost(tabs.lastIndex)) {
              tabs.forEachIndexed { i, label ->
                Tab(
                  selected = pager.currentPage == i,
                  unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                  onClick = {
                    restoring = false
                    tabScope.launch { pager.animateScrollToPage(i) }
                  },
                  text = { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                )
              }
            }
            // The pager draws the tab next to the one shown; metrics are read once their tab is shown.
            val metricsLabel = stringResource(R.string.object_metrics)
            var metricsSeen by rememberSaveable(key) { mutableStateOf(false) }
            LaunchedEffect(pager.currentPage, tabs) { if (tabs.getOrNull(pager.currentPage) == metricsLabel) metricsSeen = true }
            HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1, verticalAlignment = Alignment.Top) { page ->
              when (tabs[page]) {
                metricsLabel -> {
                  if (metricsSeen) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    when {
                      claim -> ClaimMetrics(key.namespace!!, key.name)
                      else -> PodMetrics(key.namespace!!, shellPods)
                    }
                  }
                }
                stringResource(R.string.object_yaml) -> Yaml(d.yaml)
                stringResource(R.string.object_overview) ->
                  Overview(d, rollout, navigate, readOnly, browse = { url -> if (!openBrowser(activity, url)) notice = app.getString(R.string.oidc_no_browser) }) { container -> shell = ShellAsk(shellPods, container) }
                else -> Events(d.events)
              }
            }
            ActionBar(actions, reason = dimmed, notice = notice)
            shell?.let { ask ->
              ShellConnect(ask.pods, ask.container) { opened ->
                shell = null
                opened?.let(navigate)
              }
            }
            if (forwarding && ns != null) ForwardSheet(key.kind, ns, key.name, shellPods) { forwarding = false }
            if (creating) createStart(key, d.edits?.obj)?.let { CreateFlow(it, navigate) { creating = false } }
            d.edits?.takeIf { editing }?.let { source ->
              EditFlow(source, key, viewModel.cluster.orEmpty(), owner, viewModel::write, { viewModel.schemaFields(source) }, { viewModel.refresh() }) { message ->
                editing = false
                if (message != null) {
                  notice = message
                  viewModel.refresh()
                }
              }
            }
            pending?.let { action ->
              ConfirmWrite(action, viewModel.cluster.orEmpty(), owner, viewModel::write) { message ->
                pending = null
                if (message != null) {
                  createdJob = (action as? WriteAction.RunCronJob)?.let { ObjectKey("Job", it.namespace, it.job) }
                  notice = createdJob?.let { app.getString(R.string.write_job_created, it.name) } ?: message
                  viewModel.refresh()
                }
              }
            }
          }
        }
      }
    }
  }
}

/** The objects the Overview of this page lists as rows: its pods, and the entries of its kind that open an object. */
private fun ObjectDetail.listed(): Set<NavKey> =
  (pods.map { ObjectKey("Pod", it.metadata.namespace, it.metadata.name) } + page?.entries.orEmpty().mapNotNull { e -> e.target?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) } }).toSet()

/** A shell asked for from this page: the pods to pick from, and the container tapped if one was. */
private class ShellAsk(val pods: List<KubePod>, val container: String?)

@Composable
fun LinkChip(link: Link, onClick: () -> Unit) {
  val colors = LookoutTheme.colors
  Surface(
    onClick = onClick,
    shape = Corners.inset,
    border = BorderStroke(1.dp, if (link.machine) colors.machineContainer else MaterialTheme.colorScheme.outlineVariant),
    color = MaterialTheme.colorScheme.surface,
    modifier = Modifier.heightIn(min = 40.dp),
  ) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(link.label.text(), style = MaterialTheme.typography.labelMedium, color = if (link.machine) colors.onMachineContainer else MaterialTheme.colorScheme.onSurfaceVariant)
      Text(link.name, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = if (link.machine) colors.onMachineContainer else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 240.dp))
    }
  }
}

/** A label and its value on one line of an entry. */
@Composable
private fun FactRow(label: String, value: String, selectable: Boolean) {
  Row(Modifier.padding(top = 2.dp, end = 12.dp)) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
    Selectable(Modifier.weight(1f), enabled = selectable) { Text(value, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
  }
}

@Composable
private fun Overview(d: ObjectDetail, rollout: Rollout?, navigate: (NavKey) -> Unit, readOnly: Boolean, browse: (String) -> Unit, onShell: (container: String) -> Unit) {
  val list = rememberLazyListState()
  // A list resting at its top keeps its first row in place when a block comes above it: the rollout block is brought into view.
  LaunchedEffect(rollout != null) { if (rollout != null && list.firstVisibleItemIndex <= 1 && list.firstVisibleItemScrollOffset == 0) list.scrollToItem(0) }
  LazyColumn(state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    rollout?.let { item(key = "rollout") { RolloutSection(it, navigate) } }
    d.page?.let { page ->
      // The headline of the page is not told again by a tile: a Node's "Ready", a claim's "Bound".
      val stats = page.stats.filterNot { it.value == d.headline }
      if (stats.isNotEmpty()) item(key = "stats") { Stats(stats) }
      if (page.rows.isNotEmpty()) item(key = "rows") { Facts(page.rows, urls = page.urls, browse = browse) }
      if (page.entries.isNotEmpty()) {
        page.listTitle?.let { item(key = "list") { SectionTitle(it.text()) } }
        itemsIndexed(page.entries, key = { i, _ -> "entry-$i" }) { _, e -> EntryRow(e, navigate, browse) }
      }
    }
    d.pod?.let { pod ->
      items(pod.status.containerStatuses, key = { "c-" + it.name }) { c ->
        val reason = c.state.waiting?.reason ?: c.state.terminated?.reason ?: stringResource(if (c.state.running != null) R.string.container_running else R.string.container_waiting)
        // A running container opens its shell on a tap, and its last line says so. Why no shell opens (no container runs, a read-only cluster) is the action bar's to tell.
        val running = c.state.running != null
        Surface(onClick = { onShell(c.name) }, enabled = running && !readOnly, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              HealthGlyph(if (c.ready || c.completed) Health.OK else if (c.failing) Health.FAIL else Health.PENDING)
              Text(c.name, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
              // The reason the page gives under its headline is not told again on the card of the container it comes from.
              val state = if (raw(reason) == d.problem) pluralStringResource(R.plurals.container_restarts, c.restartCount, c.restartCount) else pluralStringResource(R.plurals.container_state, c.restartCount, reason, c.restartCount)
              Text(state, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(c.image, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            c.lastState.terminated?.let { t ->
              Text(stringResource(R.string.object_last_exit, t.reason ?: "Error", t.exitCode), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (running && !readOnly) Text(stringResource(R.string.shell_card_open), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
          }
        }
      }
    }
    if (d.pods.isNotEmpty()) item(key = "pods") { SectionTitle(stringResource(R.string.object_pods, d.pods.size)) }
    items(d.pods, key = { "p-" + it.metadata.name }) { p ->
      Surface(onClick = { navigate(ObjectKey("Pod", p.metadata.namespace, p.metadata.name)) }, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          HealthGlyph(if (p.problem != null) Health.FAIL else if (p.status.containerStatuses.all { it.ready || it.completed }) Health.OK else Health.PENDING)
          Text(p.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
          Text(p.problem ?: p.status.phase.orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
    d.endpoints?.let { eps ->
      item { SectionTitle(stringResource(R.string.object_endpoints)) }
      if (eps.isEmpty()) item { Text(stringResource(R.string.object_no_endpoints), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      items(eps, key = { "e-" + it.address }) { e ->
        val target = e.pod?.let { ObjectKey("Pod", d.key.namespace, it) }
        Surface(onClick = { target?.let(navigate) }, enabled = target != null, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HealthGlyph(if (e.ready) Health.OK else Health.WARN)
            Selectable(Modifier.weight(1f), enabled = target == null) {
              Text(e.pod ?: e.address, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
            }
            Selectable(enabled = target == null) { Text(e.address, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        }
      }
    }
    if (d.facts.isNotEmpty()) {
      item { SectionTitle(stringResource(R.string.object_details)) }
      item { Facts(d.facts, urls = d.urls, browse = browse) }
    }
    if (d.conditions.isNotEmpty()) {
      item { SectionTitle(stringResource(R.string.object_conditions)) }
      items(d.conditions, key = { "k-" + it.type }) { c -> ConditionRow(c, d.problem) }
    }
    if (d.labels.isNotEmpty()) {
      item { SectionTitle(stringResource(R.string.object_labels)) }
      item { Facts(d.labels.map { (k, v) -> raw(k) to raw(v) }, keysAreData = true) }
    }
    if (d.annotations.isNotEmpty()) {
      item { SectionTitle(stringResource(R.string.object_annotations)) }
      item { Facts(d.annotations.map { (k, v) -> raw(k) to raw(v) }, keysAreData = true) }
    }
  }
}

/** One condition of an object. Its message is left out when the page already gives it as [problem], under its headline. */
@Composable
internal fun ConditionRow(c: Condition, problem: Txt?) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 2.dp)) {
    HealthGlyph(if (c.healthy) Health.OK else if (c.neutral) Health.PENDING else Health.WARN, Modifier.padding(top = 3.dp), size = 10.dp, describe = !c.neutral)
    Selectable(Modifier.weight(1f)) {
      Column {
        Text("${c.type} ${c.status}" + (c.reason?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
        c.message?.takeIf { raw(it) != problem }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
  }
}

/** The big numbers of a kind, as tiles. */
@Composable
internal fun Stats(stats: List<Stat>) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), maxItemsInEachRow = 4) {
    stats.forEach { s ->
      Surface(shape = Corners.card, color = if (s.warn) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f).heightIn(min = 64.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
          // Four tiles share a phone's width: a long value shrinks to fit whole rather than being cut.
          val value = MaterialTheme.typography.number.copy(color = if (s.warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurface)
          Selectable { BasicText(s.value.text(), style = value, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = value.fontSize)) }
          val label = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
          BasicText(s.label.text(), style = label, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = label.fontSize))
        }
      }
    }
  }
}

/**
 * A line of a kind's own list. One naming an object opens it. A key with a value (ConfigMap,
 * Secret) reads `key: value`, a multi-line value in a box under it; a Secret's value is masked
 * until shown. The copy menu copies the value, the key, or both as `key=value`. One with the
 * address of a published host has a control that hands it to [browse].
 */
@Composable
private fun EntryRow(e: Entry, navigate: (NavKey) -> Unit, browse: (String) -> Unit) {
  var shown by rememberSaveable(e.title) { mutableStateOf(!e.hidden) }
  var all by rememberSaveable(e.title + "all") { mutableStateOf(false) }
  val target = e.target?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) }
  val value = e.value?.text()
  val oneLine = value != null && '\n' !in value.trimEnd() && value.length <= INLINE_CHARS
  // An entry with more to tell and nowhere to go unfolds in place on a tap anywhere on it.
  val folds = target == null && value == null && e.more.isNotEmpty()
  var open by rememberSaveable(e.title + "open") { mutableStateOf(false) }
  Surface(
    onClick = { if (folds) open = !open else target?.let(navigate) },
    enabled = target != null || folds,
    shape = Corners.card,
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = if (value != null || e.url != null) 0.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        e.ok?.let { HealthGlyph(if (it) Health.OK else Health.FAIL, size = 10.dp) }
        // A published host is data to take away, on a row that opens its Service too.
        Selectable(Modifier.weight(1f).padding(vertical = if (value != null) 0.dp else 4.dp), enabled = target == null || e.url != null) {
          Text(
            buildAnnotatedString {
              withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(e.title) }
              if (value != null && oneLine) {
                append(": ")
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(if (shown) value.trimEnd() else MASK) }
              }
            },
            fontFamily = Mono,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        if (folds) Icon(painterResource(R.drawable.ic_chevron), contentDescription = stringResource(if (open) R.string.details_fold else R.string.details_unfold), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp).rotate(if (open) 90f else 0f))
        if (value != null) {
          if (e.hidden) TextButton(onClick = { shown = !shown }) { Text(stringResource(if (shown) R.string.object_hide else R.string.object_show)) }
          CopyMenu(
            e.title,
            listOf(
              stringResource(R.string.copy_value) to { value },
              stringResource(R.string.copy_key) to { e.title },
              stringResource(R.string.copy_pair) to { "${e.title}=$value" },
            ),
            sensitive = e.hidden,
          )
        }
        e.url?.let { OpenInBrowser(it, browse) }
      }
      // A value on the key's line says enough; size and line count are for the longer ones.
      if (!oneLine) e.detail?.let { Selectable(enabled = target == null) { Text(it.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
      e.facts.forEach { (label, fact) -> FactRow(label.text(), fact.text(), target == null) }
      if (folds && open) Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { e.more.forEach { (label, fact) -> FactRow(label.text(), fact.text(), true) } }
      if (value != null && !oneLine) {
        val lines = value.lines()
        Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().padding(end = 12.dp, top = 4.dp)) {
          Selectable(Modifier.padding(12.dp), enabled = target == null) {
            Text(
              when {
                !shown -> MASK
                all || lines.size <= PREVIEW_LINES -> value
                else -> lines.take(PREVIEW_LINES).joinToString("\n")
              },
              fontFamily = Mono,
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
        if (shown && lines.size > PREVIEW_LINES) TextButton(onClick = { all = !all }) { Text(if (all) stringResource(R.string.object_show_less) else stringResource(R.string.object_show_all, lines.size)) }
      }
    }
  }
}

private const val MASK = "••••••••"

/** Values up to this long, on one line, sit next to their key. */
private const val INLINE_CHARS = 120

private const val PREVIEW_LINES = 12


/** The control of a published host's row: hands [url], its address, to [browse], which opens it in the browser. */
@Composable
private fun OpenInBrowser(url: String, browse: (String) -> Unit) {
  IconButton(onClick = { browse(url) }) {
    Icon(painterResource(R.drawable.ic_open), contentDescription = stringResource(R.string.host_open_browser, url), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
  }
}

/**
 * Key and value rows, values in mono. With [keysAreData] (labels, annotations) the card selects
 * as one block, keys included. Otherwise the keys are field labels and each value selects alone.
 * A value that is a published host has in [urls] the address its row hands to [browse].
 */
@Composable
internal fun Facts(rows: List<Pair<Txt, Txt>>, keysAreData: Boolean = false, urls: Map<Txt, String> = emptyMap(), browse: (String) -> Unit = {}) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Selectable(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp), enabled = keysAreData) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { (k, v) ->
          Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
              Text(k.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Selectable(enabled = !keysAreData) { Text(v.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
            }
            urls[v]?.let { OpenInBrowser(it, browse) }
          }
        }
      }
    }
  }
}

@Composable
internal fun Events(events: List<casa.nerds.lookout.kube.EventRow>) {
  val now = Instant.now()
  LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (events.isEmpty()) item { Text(stringResource(R.string.events_none), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    items(events, key = { it.key }) { e ->
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (e.isWarning) HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp)) else Box(Modifier.padding(8.dp))
        Selectable(Modifier.weight(1f)) {
          Column {
            Text("${e.reason}${if (e.occurrences > 1) " ×${e.occurrences}" else ""}", style = MaterialTheme.typography.titleSmall)
            Text(e.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        Text(ago(e.lastSeen, now), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
      }
    }
  }
}

/**
 * An object as YAML to read, under a field that finds text in it: the occurrences are marked,
 * and the one in hand is brought into view when it is not on screen.
 */
@Composable
internal fun Yaml(yaml: String) {
  val find = rememberYamlFind(yaml)
  val list = rememberLazyListState()
  LaunchedEffect(find) {
    find.visible = {
      val info = list.layoutInfo
      // The text is the second item; scrolled away, it has no place and nothing of it is drawn.
      val top = info.visibleItemsInfo.firstOrNull { it.index == 1 }?.offset
      if (top == null) 0f..0f else (info.viewportStartOffset - top).toFloat()..(info.viewportEndOffset - top).toFloat()
    }
  }
  LaunchedEffect(find.jump) {
    val at = find.place() ?: return@LaunchedEffect
    val part = find.visible()
    // Brought to the upper third, clear of the keyboard.
    if (at.top < part.start || at.bottom > part.start + (part.endInclusive - part.start) / 2) list.scrollToItem(1, (at.top - (part.endInclusive - part.start) / 3).toInt().coerceAtLeast(0))
  }
  Column {
    YamlFindField(find)
    LazyColumn(state = list, contentPadding = PaddingValues(16.dp), modifier = Modifier.weight(1f)) {
      item { Row { Spacer(Modifier.weight(1f)); CopyButton("YAML") { yaml } } }
      item {
        // Long lines wrap: a sideways drag in a tab always means the next tab.
        Selectable { Text(highlightedYaml(yaml), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, onTextLayout = { find.layout = it }, modifier = Modifier.yamlFindMarks(find)) }
      }
    }
  }
}

private const val TAB_OVERVIEW = "overview"
private const val TAB_METRICS = "metrics"
private const val TAB_EVENTS = "events"
private const val TAB_YAML = "yaml"
