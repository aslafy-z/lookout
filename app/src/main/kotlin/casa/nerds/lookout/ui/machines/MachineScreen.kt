package casa.nerds.lookout.ui.machines

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.kube.MachineRank
import casa.nerds.lookout.kube.MachineStart
import casa.nerds.lookout.kube.Right
import casa.nerds.lookout.kube.TalosItems
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.ui.components.rememberChanges
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberNodeUsage
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.objects.card
import casa.nerds.lookout.ui.components.rememberPagePull
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.tone
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.answeredSince
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.ui.components.PageSkeleton
import casa.nerds.lookout.ui.components.PageTabItem
import casa.nerds.lookout.ui.components.TabPager
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.LocalPageReads
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.flow.flowOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.rememberTalosReadOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.objects.admissionTab
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.instant
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosRoster
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.MetricsSource
import casa.nerds.lookout.ui.components.NodeMetrics
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.metricsSource
import casa.nerds.lookout.ui.components.headerPadding
import casa.nerds.lookout.ui.components.rememberCollapsingHeader
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.kube.NodeDisks
import casa.nerds.lookout.kube.NodeOrigin
import casa.nerds.lookout.ui.integrations.rememberAlertsAbout
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.objects.DrainSheet
import casa.nerds.lookout.ui.objects.EditFlow
import casa.nerds.lookout.ui.objects.Events
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.ui.objects.AlertsAbout
import casa.nerds.lookout.ui.objects.LinksRow
import casa.nerds.lookout.ui.objects.ObjectUiState
import casa.nerds.lookout.ui.objects.ObjectViewModel
import casa.nerds.lookout.ui.objects.PollWhileShown
import casa.nerds.lookout.ui.objects.PageSummary
import casa.nerds.lookout.ui.objects.PageTab
import casa.nerds.lookout.ui.objects.YamlTab
import casa.nerds.lookout.ui.objects.labelOf
import casa.nerds.lookout.ui.orbit.FindingLines
import casa.nerds.lookout.ui.orbit.why
import casa.nerds.lookout.ui.shell.NodeShellSheet
import casa.nerds.lookout.ui.shell.TalosDebugSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import casa.nerds.lookout.ui.objects.leftNotice
import casa.nerds.lookout.ui.objects.model
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.ui.components.StaleStrip

/**
 * One machine of the cluster: its Kubernetes Node and, where a talosconfig is paired and it runs
 * Talos, what the Talos API tells of it. The Node gives the headline, the Kubernetes facts, the
 * pods, the events and the YAML; Talos gives the live numbers and the System tab. Each side is
 * read on its own, so a machine whose Talos API does not answer still shows its Node, and a
 * Talos machine without a Node still shows what Talos tells.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachineScreen(key: MachineKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val data = rememberClusterData()
  val nodeKey = remember(key.name) { ObjectKey("Node", null, key.name) }
  val page = LocalPageReads.current
  val atRest = LocalPane.current.atRest
  val viewModel: ObjectViewModel = viewModel(key = nodeKey.toString()) { ObjectViewModel(app, nodeKey, page, atRest) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  // What needs the cluster is off on a read-only cluster, offline, or while its API server does not answer;
  // what goes through the Talos API only on the first two, as the machine may answer when Kubernetes does not.
  val off = rememberActionsOff()
  val patchRefused = !rememberChanges(null).may(Right("patch", "", "nodes", key.name))
  val talosOff = rememberActionsOff(talos = true)
  // Its Node left the cluster under the page: its last state stays, and what needs the Node is off.
  val gone = (state as? ObjectUiState.Ready)?.gone
  val readOnly = off != null || gone != null
  // The Talos reads (kernel log, files, an etcd snapshot) change nothing: only a phone offline turns them off.
  val talosReads = rememberTalosReadOff() == null
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  PollWhileShown(viewModel)
  // The end of a reboot asked here is told in the bar while the page is on screen, by a notification otherwise.
  val rebooted by viewModel.rebooted.collectAsStateWithLifecycle()
  DisposableEffect(rebooted, selected?.key) {
    val close = selected?.key?.takeIf { rebooted }?.let { app.drains.sheet(it, key.name) }
    onDispose { close?.invoke() }
  }
  val detail = (state as? ObjectUiState.Ready)?.detail
  // Only a machine with a Node is found again from Search, by that Node.
  // The page a list shows by itself was not opened by the person: it is no recent of theirs.
  LaunchedEffect(detail != null, atRest) { if (detail != null && !atRest) app.recents.opened(nodeKey) }
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val pinned = nodeKey in pins

  // The machine is read through Talos when a talosconfig is paired and either the screen that
  // opened the page read it there already, or its Node says it runs Talos.
  val paired by produceState<Boolean?>(null, data) { (data?.talosPaired ?: flowOf(false)).collect { value = it } }
  val kubeNode = loaded(data?.nodes).value?.firstOrNull { it.metadata.name == key.name }
  // A link, a pin or a line of Now names the machine alone. While its Node cannot be read, or there is none, the Talos API tells where it is.
  val nameless = paired == true && key.node == null && kubeNode == null && detail == null && state !is ObjectUiState.Loading
  val found = loaded(data?.talosRoster.takeIf { nameless }).value?.let { TalosRoster.addressOf(key.name, it) }
  val known = key.node ?: found
  val address = Fleet.addressNow(key.name, listOfNotNull(kubeNode), known)
  // Without an address its calls would be answered by the endpoint's machine, so the page offers none of them.
  val talos = paired == true && address != null && (known != null || kubeNode?.runsTalos == true)
  val infoRead = if (talos) rememberRead("machine|info|$address") { talosCall { talos().node(address) } } else null
  val statsRead = if (talos) remember(data, address) { data?.talosStats(address) } else null
  val info = loaded(infoRead)
  val stats = loaded(statsRead)
  val cpu = cpuUsage(stats)
  val retryInfo = rememberPull(infoRead)
  val retryStats = rememberPull(statsRead)

  // The pods on it come from the list Now and Machines share: nothing more is asked of the cluster.
  val allPods = loaded(data?.pods.takeIf { detail != null })
  val retryPods = rememberPull(data?.pods)
  val pods by produceState<List<PodSummary>?>(null, allPods.value, key.name) { value = allPods.value?.let { all -> withContext(Dispatchers.Default) { Fleet.podsOn(key.name, all) } } }

  val cordoned = kubeNode?.spec?.unschedulable == true
  // Whether the pods of every namespace are in that list: a machine is switched off on what is left on it.
  val podAccess = loaded(data?.access.takeIf { cordoned }).value

  // The machine as its row in Machines judges it, from the same reads.
  val usage = if (detail != null && rememberMetricsStore() != null) rememberNodeUsage()?.value?.byNode?.get(key.name) else null
  val talosHealth = loaded(if (talos) remember(data, address) { data?.talosHealth(address) } else null).value
  // Its Talos API reads when it started live; its kubelet, asked for its disks too, has it for a machine without one, or whose own does not answer.
  val kubelet = if (detail?.room != null) loaded(rememberMachineUse(key.name)).value else null
  val started = remember(info.value, kubelet) { MachineStart.past(info.value?.started ?: kubelet?.started, Instant.now()) }
  val restarted = remember(started, kubeNode?.metadata?.creationTimestamp) { MachineStart.restarted(started, instant(kubeNode?.metadata?.creationTimestamp), Instant.now()) }
  val findings = remember(key.name, address, talosHealth, restarted) { FleetHealth.of(key.name, address, talosHealth, restarted) }
  val machine =
    remember(kubeNode, pods, usage, info.value, info.error, talosHealth, kubelet) {
      val told = info.value
      kubeNode?.let { Fleet.withPods(Fleet.machine(it), pods.orEmpty()).copy(usage = usage, unhealthyServices = told?.unhealthyServices.orEmpty(), load1 = told?.load1, cpus = told?.cpus ?: 0, talosError = info.error?.sentence, health = talosHealth, findings = findings) }?.let { m -> m.withDisk(kubelet?.disks?.copy(pressed = NodeDisks.PRESSURE in m.pressures)?.toldAt(Instant.now())) }
    }
  // Its Talos API does not answer while the cluster does: the machine is at fault, not the way to the cluster.
  val cut = info.error?.kind?.takeIf { it.cutsOff && it != FailureKind.OFFLINE && (state as? ObjectUiState.Ready)?.problem == null }
  // Neither its kubelet nor its Talos API answers. The endpoint is asked too: when it does not answer either, the way from this device may be cut.
  val dead = cut == FailureKind.NO_ANSWER && kubeNode?.isSilent == true
  val deadSince = remember(dead) { System.currentTimeMillis() }
  val endpoint = loaded(data?.talosRoster.takeIf { dead })
  LaunchedEffect(data, dead) { if (dead) data?.talosRoster?.stale() }

  var pending by remember { mutableStateOf<WriteAction?>(null) }
  val last = viewModel.last
  DisposableEffect(last) {
    last.shown()
    onDispose { last.left() }
  }
  var nodeShell by remember { mutableStateOf(false) }
  var draining by remember { mutableStateOf(false) }
  var editing by rememberSaveable { mutableStateOf(false) }
  var debugShell by remember { mutableStateOf(false) }
  var talosOp by remember { mutableStateOf<TalosOp?>(null) }
  var snapshot by remember { mutableStateOf(false) }
  LaunchedEffect(gone != null) {
    if (gone == null) return@LaunchedEffect
    pending = null
    nodeShell = false
    draining = false
  }

  val pull = rememberPagePull(viewModel::pull)
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val alerts = if (detail != null) rememberAlertsAbout(nodeKey, remember(key.name, address) { setOfNotNull(key.name, address) }) else emptyList()
    ScreenHeader(key.name, address, onBack, titleIsData = true, subtitleIsData = true, health = PageHealth.beside(PageHealth.machine(detail?.health, machine?.rank), critical = alerts.any { it.critical })) {
      val summary = remember(detail, selected?.context) { detail?.let { PageSummary.of(nodeKey, it.model(selected?.context), selected?.context) } }?.takeIf { gone == null }?.text()
      CopyMenu(
        key.name,
        listOfNotNull(
          stringResource(R.string.copy_name) to { key.name },
          address?.let { stringResource(R.string.copy_address) to { it } },
          stringResource(R.string.copy_link) to { Links.text(LinkTarget.Machine(key.name), selected?.context) },
          summary?.let { stringResource(R.string.copy_summary) to { it } },
        ),
      )
      if (detail != null) {
        IconButton(onClick = { app.recents.togglePin(nodeKey) }) {
          Icon(
            painterResource(if (pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin),
            contentDescription = stringResource(if (pinned) R.string.object_unpin else R.string.object_pin),
            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    val s = state
    // Without a Node the page still stands on what Talos tells; without either there is no page.
    if (detail == null && !talos) {
      when {
        // Whether Talos can tell of the machine is not known yet either.
        // In a pane the page keeps its shape while it reads; a phone shows a spinner.
        s is ObjectUiState.Loading || paired == null -> if (LocalPane.current.large) PageSkeleton(header = false) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        s is ObjectUiState.Failed ->
          PullToRead(viewModel::pull, Modifier.fillMaxSize()) {
            // Scrollable so a pull can read it again.
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { NoticeView(s.failure.toNotice(), fixes = clusterFixes(navigate, pull)) }
          }
        else ->
          Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.object_gone), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.object_gone_what, nodeKey.kind), style = MaterialTheme.typography.bodyMedium)
          }
      }
      return@Column
    }
    // The machine as last read stays, dated, while its Node's read fails; Drain, Cordon and Reboot stay too, each
    // held to the live cluster when sent (evictions to each pod's uid, a reboot to etcd read again).
    StaleStrip((s as? ObjectUiState.Ready)?.let { r -> r.gone?.let { leftNotice(it, r.since) } ?: r.problem?.toNotice()?.stale(r.since ?: Instant.now()) }, clusterFixes(navigate, pull))
    // The header scrolls away with the tab content, so a tab gets the screen; the tab row stays.
    val collapsing = rememberCollapsingHeader()
    PullToRead(viewModel::pull, Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize().nestedScroll(collapsing.connection)) {
        // The action bar keeps its height first; in a short window the header leaves the tab row and a row of content.
        Column(Modifier.weight(1f)) {
          Column(with(collapsing) { Modifier.header() }.headerPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The objects around the node: what made it (a Karpenter NodeClaim and its NodePool).
            // A control plane's etcd member, read through this machine: it opens with no Node too.
            val etcd = Link(txt(R.string.link_member_of), "etcd", EtcdKey(address)).takeIf { talos && info.value?.runsEtcd == true }
            LinksRow(listOfNotNull(etcd) + detail?.links.orEmpty(), navigate)
          }
          // What the Overview starts with: the state of the machine, what is wrong with it and the alerts about it.
          val told: @Composable () -> Unit = {
            Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
              // What its node reports is among its conditions, right under.
              val look = machine?.takeIf { it.rank == MachineRank.LOOK && it.reports.isEmpty() }?.let { why(it) }?.takeIf { it.look }
              val ofNode = detail?.card()
              // A machine in trouble says its state and why in one card.
              val card =
                when {
                  ofNode != null && dead -> {
                    val body = if (endpoint.answeredSince(deadSince)) txt(R.string.machine_dead_what) else if (endpoint.error != null) txt(R.string.machine_dead_from_here) else ofNode.body
                    ofNode.copy(title = txt(R.string.machine_dead), body = body)
                  }
                  ofNode != null -> {
                    val left = if (cordoned && podAccess != null && allPods.error == null) pods?.let { Fleet.leftToDrain(it, whole = podAccess.everyNamespace) } else null
                    // What was to take the taint away is most often a pod that fails here.
                    val failing = machine?.takeIf { it.closed != null }?.nodePods?.takeIf { it.isNotEmpty() }?.let { txt(R.string.fleet_node_pods_failing, it.joinToString()) }
                    ofNode.copy(body = joined("\n", ofNode.body ?: left, failing))
                  }
                  cut != null && machine?.ready == true -> PageProblem.card(txt(R.string.fleet_talos_silent), txt(R.string.machine_talos_silent_what), PageHealth.FAIL)
                  // Refused for its credentials or its role, say: the header is red for it.
                  machine?.ready == true && info.error?.kind?.cutsOff == false -> PageProblem.card(info.error.sentence, null, PageHealth.FAIL)
                  // Whole: the reason a service gives comes last.
                  look?.services == true -> PageProblem.card(TalosItems.told(info.value?.unhealthyServices.orEmpty(), info.value?.cause), detail?.headline, PageHealth.WARN, said = null)
                  else -> look?.let { PageProblem.card(raw(it.text), detail?.headline, PageHealth.WARN) }
                }
              val inCard = look.takeIf { ofNode == null }
              // Worst first: a critical alert comes before a state that only asks for a look.
              val alertsFirst = card?.tone == Tone.CAUTION && alerts.any { it.critical }
              if (alertsFirst) AlertsAbout(alerts, navigate)
              card?.let { NoticeView(it, now = rememberNow()) }
              Selectable {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  val headline =
                    when {
                      detail != null -> detail.headline.takeIf { card == null }
                      s is ObjectUiState.Loading -> null
                      s is ObjectUiState.Failed -> txt(R.string.machine_node_not_read)
                      else -> txt(R.string.machine_no_node)
                    }
                  headline?.let { Text(it.text(), style = MaterialTheme.typography.headlineSmall) }
                  // What the card does not say of the machine itself, as Now and Machines tell it. What a silent machine told before is over.
                  if (cut == null) FindingLines(findings.filter { it != inCard?.finding }, services = if (inCard?.services == true) emptyList() else info.value?.unhealthyServices.orEmpty(), why = info.value?.cause)
                  // What a machine under way waits for stays gray.
                  detail?.problem?.takeIf { card == null }?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                  // The Talos version is told here and nowhere else on the page: by the machine itself
                  // when it answers, else as its Node names its image.
                  if (talos || kubeNode?.runsTalos == true) {
                    val version = info.value?.version ?: kubeNode?.status?.nodeInfo?.osImage?.substringAfter('(', "")?.substringBefore(')')?.ifEmpty { null }
                    // The Node tells the architecture and the roles of a machine that has one.
                    val role = info.value?.runsEtcd?.takeIf { detail == null }?.let { stringResource(if (it) R.string.machine_control_plane else R.string.machine_worker) }
                    Text(
                      listOfNotNull(version?.let { stringResource(R.string.machine_talos, it) } ?: stringResource(R.string.machine_talos_unknown), info.value?.arch.takeIf { detail == null }, info.value?.platform, role).joinToString(" · "),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (paired == true && address == null) Text(stringResource(R.string.machine_talos_no_address), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  } else if (kubeNode != null) {
                    // Any other node: how it was installed, the version it runs, its system and its cloud, told here and
                    // left out of its details.
                    val kubeadm = data?.let { remember(it) { it.kubeadm() } }?.state?.collectAsStateWithLifecycle()?.value?.value
                    Text(NodeOrigin.of(kubeNode, kubeadm).line.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
              // The page stands on what Talos tells: its Node's failed read is a part of it, outside what can be selected.
              (s as? ObjectUiState.Failed)?.let { f -> NoticeView(f.failure.toNotice(Scope.SECTION), fixes = clusterFixes(navigate, pull)) }
              if (!alertsFirst) AlertsAbout(alerts, navigate)
            }
          }
          // Charts over time need a metrics store; what the machine uses now is on the Overview.
          val charts = detail != null && metricsSource() == MetricsSource.STORE
          val admission = admissionTab(detail?.admission, navigate)
          val tabs = MachineTab.of(read = detail != null, talos = talos, charts = charts, admission = admission != null)
          var tab by rememberSaveable { mutableStateOf(MachineTab.OVERVIEW) }
          // Events not read say so on their tab, which then counts nothing.
          val eventCount = detail?.takeIf { it.eventsFailure == null }?.events?.size
          // Pods kept from before a failed read count nothing: the tab tells the failure.
          val podCount = pods?.size?.takeIf { allPods.error == null }
          val items =
            tabs.map { t ->
              when (t) {
                MachineTab.OVERVIEW -> PageTabItem(stringResource(R.string.object_overview))
                MachineTab.PODS -> PageTabItem(podCount?.let { stringResource(R.string.machine_tab_pods, it) } ?: stringResource(R.string.machine_tab_pods_unknown), PageTab.enabled(podCount))
                MachineTab.SYSTEM -> PageTabItem(stringResource(R.string.machine_tab_system))
                MachineTab.METRICS -> PageTabItem(stringResource(R.string.object_metrics))
                MachineTab.EVENTS -> PageTabItem(eventCount?.let { stringResource(R.string.object_events, it) } ?: stringResource(R.string.tab_events), PageTab.enabled(eventCount))
                MachineTab.YAML -> PageTabItem(stringResource(R.string.object_yaml))
                MachineTab.ADMISSION -> admission?.item ?: PageTabItem("")
              }
            }
          // Metrics are read once their tab is shown.
          var metricsSeen by rememberSaveable { mutableStateOf(false) }
          LaunchedEffect(tab) { if (tab == MachineTab.METRICS) metricsSeen = true }
          // Tabs only when the page has more than one view: before its Node is read, a machine outside Talos has only its Overview.
          TabPager(tabs, items, tab, { tab = it }) { t ->
            when (t) {
              MachineTab.OVERVIEW -> MachineOverview(key.name, told, detail, if (talos) stats else null, cpu, podCount, navigate, (s as? ObjectUiState.Ready)?.problem, retryStats, started.takeIf { restarted == null })
              MachineTab.PODS -> MachinePods(key.name, pods, allPods, machine?.pressures.orEmpty(), detail?.room, navigate, files = if (talos && talosReads) ({ navigate(TalosFilesKey(address, key.name, "/var")) }) else null, retry = retryPods)
              MachineTab.SYSTEM -> MachineSystem(address, key.name, info, talosOff != null, navigate, retryInfo) { talosOp = it }
              MachineTab.METRICS -> if (metricsSeen) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { NodeMetrics(key.name, navigate) }
              MachineTab.EVENTS -> detail?.let { Events(it.events, it.eventsFailure, onRetry = pull) }
              MachineTab.YAML -> detail?.let { YamlTab(it.yaml) }
              MachineTab.ADMISSION -> admission?.content?.invoke()
            }
          }
        }
        // Kubernetes lost the machine: what Talos can do leads, its kubelet first, as an eviction would wait for it.
        // Talos counts as there until a read of it fails: what it is asked then ends in a timeout.
        val lost = kubeNode?.isSilent == true && talos && info.error == null
        val reboot = if (talos) PageAction(stringResource(R.string.talos_reboot), ActionRole.CHANGE, enabled = talosOff == null, menu = !lost) { talosOp = TalosOp.Reboot(address) } else null
        // What is used day to day keeps a button longest; the rest goes in the menu first when the row is short.
        val actions =
          listOfNotNull(
            if (talos) PageAction(stringResource(R.string.machine_kernel_log), ActionRole.READ, enabled = talosReads) { navigate(TalosLogKey(address, key.name, null)) } else null,
            if (talos) PageAction(stringResource(R.string.machine_files), ActionRole.READ, enabled = talosReads, menu = true) { navigate(TalosFilesKey(address, key.name, "/")) } else null,
            // A control plane holds an etcd member, told by its services or by its node.
            if (talos && (info.value?.runsEtcd == true || (info.value == null && kubeNode?.isControlPlane == true))) PageAction(stringResource(R.string.etcd_snapshot_machine_action), ActionRole.READ, enabled = talosReads, menu = true) { snapshot = true } else null,
            if (lost) PageAction(stringResource(R.string.machine_restart_kubelet), ActionRole.CHANGE, enabled = talosOff == null) { talosOp = TalosOp.ServiceRestart(address, KUBELET) } else null,
            reboot?.takeIf { lost },
          ) +
            detail?.actions.orEmpty().map { action -> PageAction(stringResource(labelOf(action)), ActionRole.CHANGE, enabled = !readOnly, menu = lost, refused = patchRefused) { pending = action } } +
            listOfNotNull(
              if (detail != null) PageAction(stringResource(R.string.drain), ActionRole.CHANGE, enabled = !readOnly, menu = lost, refused = patchRefused) { draining = true } else null,
              // A change, not a read: it creates a privileged pod on the node.
              if (detail != null) PageAction(stringResource(R.string.node_shell), ActionRole.CHANGE, enabled = !readOnly, menu = talos) { nodeShell = true } else null,
              if (talos) PageAction(stringResource(R.string.talos_debug), ActionRole.CHANGE, enabled = talosOff == null, menu = true) { debugShell = true } else null,
              reboot?.takeIf { !lost },
              detail?.edits?.let { PageAction(stringResource(R.string.edit), ActionRole.CHANGE, enabled = !readOnly, menu = true, refused = patchRefused) { editing = true } },
            )
        // A drain held by a budget is drained again from its sheet, or its budget opened.
        val fixes =
          buildMap<Fix, () -> Unit> {
            if (!readOnly && detail != null) put(Fix.RETRY) { draining = true }
            last.heldBy?.let { b -> put(Fix.OPEN) { navigate(ObjectKey(b.kind, b.namespace, b.name, b.group)) } }
          }
        // Kubernetes not answering leaves the Talos actions on: the line says so on a machine read through Talos.
        // Offline outranks read-only here: it turns off the Talos reads too, which read-only leaves on.
        val reason =
          when {
            talos && !talosReads -> ActionsOff.OFFLINE.reason()
            gone != null -> stringResource(R.string.object_gone_actions)
            off == ActionsOff.UNREACHABLE && talos && talosOff == null -> stringResource(R.string.actions_unreachable_talos_reason)
            off != null || talosOff != null -> (off ?: talosOff)?.reason()
            actions.any { it.refused } -> stringResource(R.string.actions_rights_reason)
            else -> null
          }
        ActionBar(actions, reason = reason.takeIf { actions.any { !it.enabled } }, notice = last.notice, fixes = fixes)
      }
    }
  }
  val told: (Notice, Ref?) -> Unit = { n, budget ->
    last.told(n, heldBy = budget)
    viewModel.refresh()
  }
  val done: (String?) -> Unit = { message -> message?.let { told(ActionNotices.done(raw(it)), null) } }
  if (nodeShell) {
    NodeShellSheet(
      key.name,
      silent = kubeNode?.isSilent == true,
      onOpen = {
        nodeShell = false
        navigate(it)
      },
      onDelete = {
        nodeShell = false
        pending = WriteAction.DeleteNodeShell(it.namespace, it.name)
      },
      onCancel = { nodeShell = false },
    )
  }
  if (draining) {
    DrainSheet(key.name) { outcome ->
      draining = false
      // Closed with nothing sent: the last notice stays as it was.
      if (outcome != null) told(outcome.notice, outcome.budget)
    }
  }
  detail?.edits?.takeIf { editing }?.let { source ->
    EditFlow(source, nodeKey, viewModel.cluster.orEmpty(), null, viewModel.target?.let(viewModel::writer) ?: viewModel::write, { emptyList() }, { viewModel.refresh() }, viewModel.target, detail.admission, gone = gone != null) { message ->
      editing = false
      done(message)
    }
  }
  pending?.let { action ->
    ConfirmWrite(action, null, viewModel.target?.let(viewModel::writer) ?: viewModel::write, viewModel.target, detail?.admission) { message ->
      pending = null
      done(message)
    }
  }
  talosOp?.let { op ->
    // Only a machine known to hold no etcd member skips the quorum guard: a worker by its services, or by its node while they are not read.
    val worker = (info.value?.runsEtcd ?: kubeNode?.isControlPlane) == false
    TalosOpSheet(
      op,
      key.name,
      guarded = (op is TalosOp.Reboot && !worker) || (op is TalosOp.ServiceRestart && op.service == ETCD),
      drainNode = kubeNode?.takeIf { op is TalosOp.Reboot && it.isReady }?.metadata?.name,
      onSent = {
        talosOp = null
        viewModel.sent(op, it)
      },
    ) { answer, budget ->
      talosOp = null
      answer?.let { told(it, budget) }
    }
  }
  if (snapshot) {
    EtcdSnapshotSheet(listOf(SnapshotSource(key.name, address)), 0) { saved ->
      snapshot = false
      saved?.let { told(it, null) }
    }
  }
  if (debugShell) {
    TalosDebugSheet(
      address,
      key.name,
      onOpen = {
        debugShell = false
        navigate(it)
      },
      onCancel = { debugShell = false },
    )
  }
}

/** The tabs of a machine's page, in their order; a machine shows those it has something for. */
internal enum class MachineTab {
  OVERVIEW,
  PODS,
  SYSTEM,
  METRICS,
  EVENTS,
  YAML,
  ADMISSION;

  companion object {
    /**
     * The tabs of a machine with its Node [read] or not, on Talos or not, with [charts] from a
     * metrics store, and [admission] when a check applies to its Node: Admission last, after YAML.
     */
    fun of(read: Boolean, talos: Boolean, charts: Boolean, admission: Boolean): List<MachineTab> =
      listOfNotNull(OVERVIEW, PODS.takeIf { read }, SYSTEM.takeIf { talos }, METRICS.takeIf { charts }, EVENTS.takeIf { read }, YAML.takeIf { read }, ADMISSION.takeIf { admission })
  }
}

/** The Talos service whose restart takes a member away from etcd for a moment. */
private const val ETCD = "etcd"
private const val KUBELET = "kubelet"

/** What a read last told, or an empty state when there is no cluster to read from. It counts among the reads of the page. */
@Composable
fun <T> loaded(resource: Resource<T>?): Loaded<T> = resource?.collectOnPage()?.value ?: Loaded()

/**
 * The state of one read: why it failed, or [reading] with a spinner while it has not answered. On the page of
 * the machine, the failure's own words unfold under it ([detail]) with the fix of its tone from [fixes]
 * (Retry, See access); a row of a list says only its sentence, red only when a person must act.
 */
@Composable
fun StateLine(state: Loaded<*>, reading: String, detail: Boolean = true, fixes: Map<Fix, () -> Unit> = emptyMap()) {
  val error = state.error
  when {
    error == null -> Reading(reading)
    detail -> ReadFailed(error, seeAccess = fixes[Fix.SEE_ACCESS], onRetry = fixes[Fix.RETRY])
    else -> Selectable { Text(error.line(), style = MaterialTheme.typography.bodySmall, color = if (error.kind.tone() == Tone.CRITICAL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
  }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
  Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
