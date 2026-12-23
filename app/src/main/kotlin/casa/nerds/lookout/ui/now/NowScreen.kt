package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.ListSkeleton
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.store.NowSummary
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.inUseFill
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.actAsLabel
import casa.nerds.lookout.ui.components.rememberActAs
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.ui.components.rememberLogsOff
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.clockOf
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.navigation.isSelected
import casa.nerds.lookout.navigation.OfferRest
import casa.nerds.lookout.navigation.ClusterMenu
import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.ui.settings.SettingsGear
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.ScaleUpEvents
import casa.nerds.lookout.kube.NodeRemoval
import casa.nerds.lookout.kube.PodFailure
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Snooze
import casa.nerds.lookout.kube.Snoozes
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.ui.integrations.alertsLabel
import casa.nerds.lookout.ui.integrations.argoClock
import casa.nerds.lookout.ui.integrations.argoHealthLabel
import casa.nerds.lookout.ui.integrations.argoUnderWayLine
import casa.nerds.lookout.ui.integrations.argoSyncLabel
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.ui.logs.podLogs
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.ui.objects.ownerLink
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.ui.search.SearchAction
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.navigation.PinState
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.forward.PortForwardsRow
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.timeLeft
import casa.nerds.lookout.ui.components.timeOfDay
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.VeleroTrouble
import casa.nerds.lookout.kube.KopiurTrouble
import casa.nerds.lookout.kube.Shown
import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Sheen
import casa.nerds.lookout.ui.components.rememberSkeleton
import casa.nerds.lookout.ui.components.checkedColor
import casa.nerds.lookout.ui.components.CheckedText
import casa.nerds.lookout.ui.components.LocalChecked
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.breakable
import casa.nerds.lookout.ui.settings.ClusterSwitch
import casa.nerds.lookout.ui.settings.rememberConfigImports
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.oidc.SignInCard
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.cloud.rememberSignInStatus
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.number
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * [sheet] says whether the cluster sheet is open: the pill opens it, and so does whoever holds it.
 * [note] is one line about a link that could not be followed, shown until dismissed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowScreen(openTab: (TopLevel) -> Unit, navigate: (NavKey) -> Unit, sheet: Boolean, onSheet: (Boolean) -> Unit, note: String? = null, onDismissNote: () -> Unit = {}) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  val viewModel: NowViewModel = viewModel { NowViewModel(app, page) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }
  var snoozing by remember { mutableStateOf<SnoozeTarget?>(null) }
  var showSnoozed by remember { mutableStateOf(false) }
  val selectedKey = app.clusters.selected.collectAsStateWithLifecycle().value?.key

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    if (note != null) {
      Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        TextButton(onClick = onDismissNote) { Text(stringResource(R.string.link_dismiss)) }
      }
    }
    Box(Modifier.weight(1f)) {
      when (val s = state) {
        NowUiState.NoCluster ->
          Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(stringResource(R.string.now_welcome), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
              SettingsGear(onClick = { navigate(SettingsKey) })
            }
            Text(stringResource(R.string.now_no_cluster), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(onClick = imports.pickKubeconfig) { Text(stringResource(R.string.settings_add_file)) }
              OutlinedButton(onClick = { imports.paste(null) }) { Text(stringResource(R.string.fleet_paste)) }
            }
            notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        // On a large screen the list has its shape from the first frame, beside the page's.
        NowUiState.Starting -> if (LocalPane.current.large) ListSkeleton()
        // Right after a switch the state is still the cluster before's: beside a page, never under the new name.
        is NowUiState.Ready if LocalPane.current.beside && s.key != selectedKey -> ListSkeleton()
        is NowUiState.Ready -> {
          PullToRead(viewModel::refresh, Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalNowChecking provides if (s.problem == null) s.checking else NowChecking()) { Sheen(s.problem == null && s.checking.shown && s.checking.any) { NowContent(s, openTab, navigate, onRetry = viewModel::refresh, onSwitch = { onSheet(true) }, onSnooze = { snoozing = it }, onShowSnoozed = { showSnoozed = true }, switching = sheet, onSwitched = { onSheet(false) }) } }
          }
        }
      }
    }
  }
  // Beside a page the clusters are a menu by the pill: a sheet in the middle of the window would cross a fold.
  if (sheet && state is NowUiState.Ready && !LocalPane.current.beside) {
    ClusterSheet(onDismiss = { onSheet(false) }, navigate = navigate)
  }
  snoozing?.let { target ->
    SnoozeSheet(
      target,
      onPick = {
        viewModel.snooze(target.items, it)
        snoozing = null
      },
      onDismiss = { snoozing = null },
    )
  }
  val snoozed = (state as? NowUiState.Ready)?.list?.snoozed.orEmpty()
  if (showSnoozed) {
    // Closes on its own once the last item is back in the list.
    if (snoozed.isEmpty()) showSnoozed = false else SnoozedSheet(snoozed, onUnsnooze = viewModel::unsnooze, onDismiss = { showSnoozed = false })
  }
}

/** What a snooze applies to: one item, or the items of a group, under the name the sheet shows. */
private data class SnoozeTarget(val title: String, val items: List<AttentionItem>)

/** How long to set [target] aside: at the bottom of the screen, one tap each. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnoozeSheet(target: SnoozeTarget, onPick: (Duration?) -> Unit, onDismiss: () -> Unit) {
  Sheet(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
      SheetTitle(stringResource(R.string.now_snooze), Modifier.padding(horizontal = 8.dp))
      Text(target.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp))
      Snoozes.DURATIONS.forEach { d -> SnoozeChoice(pluralStringResource(R.plurals.now_snooze_hours, d.toHours().toInt(), d.toHours().toInt())) { onPick(d) } }
      SnoozeChoice(stringResource(R.string.now_snooze_until_change), stringResource(R.string.now_snooze_until_change_detail)) { onPick(null) }
    }
  }
}

@Composable
private fun SnoozeChoice(label: String, detail: String? = null, onClick: () -> Unit) {
  Column(Modifier.fillMaxWidth().clip(Corners.inset).clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
    Text(label, style = MaterialTheme.typography.titleMedium)
    if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** The items set aside, each with what it is, until when it stays aside, and a way back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SnoozedSheet(snoozed: List<Pair<AttentionItem, Snooze>>, onUnsnooze: (AttentionItem) -> Unit, onDismiss: () -> Unit) {
  Sheet(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
      SheetTitle(stringResource(R.string.now_snoozed_title), Modifier.padding(start = 8.dp, bottom = 8.dp))
      snoozed.forEach { (item, snooze) ->
        val id = item.id
        val until = snooze.until?.let { stringResource(R.string.now_snoozed_until, clockTime(it)) } ?: stringResource(R.string.now_snoozed_until_change)
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          HealthGlyph(if (item.severity == Severity.FAIL) Health.FAIL else Health.WARN, size = 12.dp)
          Column(Modifier.weight(1f)) {
            Text(itemName(item), fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(id.kind, id.namespace, until).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          TextButton(onClick = { onUnsnooze(item) }) { Text(stringResource(R.string.now_unsnooze)) }
        }
      }
    }
  }
}

/** What an item goes by on its row and in the snooze sheet: its object's name, or for Ceph its health. */
@Composable
private fun itemName(item: AttentionItem): String = if (item is AttentionItem.Storage) item.title.text() else item.id.name

/** etcd goes by its name on its row, as on its screen. */
private const val ETCD = "etcd"

/** Cluster Autoscaler goes by its product name on its row. */
private const val CLUSTER_AUTOSCALER = "Cluster Autoscaler"

/** The node of an item's pods a node autoscaler is taking away, in a calm line: what fails there may be its drain. */
@Composable
private fun removalLine(removal: NodeRemoval?): String? = removal?.let { stringResource(R.string.now_node_removed, it.node, it.by) }

/** A time of today as its hour, of another day with its weekday. */
private fun clockTime(epochMillis: Long): String {
  val at = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
  return DateTimeFormatter.ofPattern(if (at.toLocalDate() == LocalDate.now()) "HH:mm" else "EEE HH:mm").format(at)
}

/** Switches cluster without leaving Now, or opens the page of one ([ClusterSwitch]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClusterSheet(onDismiss: () -> Unit, navigate: (NavKey) -> Unit) {
  Sheet(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
      SheetTitle(stringResource(R.string.now_switch_cluster), Modifier.padding(start = 8.dp, bottom = 8.dp))
      ClusterSwitch(onDismiss, navigate)
    }
  }
}

@Composable
private fun NowContent(
  s: NowUiState.Ready,
  openTab: (TopLevel) -> Unit,
  navigate: (NavKey) -> Unit,
  onRetry: () -> Unit,
  onSwitch: () -> Unit,
  onSnooze: (SnoozeTarget) -> Unit,
  onShowSnoozed: () -> Unit,
  switching: Boolean = false,
  onSwitched: () -> Unit = {},
) {
  val now = Instant.now()
  val checking = LocalNowChecking.current
  val app = LocalContext.current.applicationContext as LookoutApplication
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val forwarding = app.forwards.running.collectAsStateWithLifecycle().value.isNotEmpty()
  var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.takeIf { it.key == s.key }
  val signedOut = rememberSignInStatus(cluster)?.needsSignIn() == true
  val pane = LocalPane.current
  val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
  val entries = s.list?.entries.orEmpty()
  // A failing workload names its owner from the first frame, as the snapshot kept it.
  val owned = s.withSavedOwners()
  // Beside the list, before the person opens anything: the first item that needs them; with none, or a cluster that does not answer, the cluster's own page.
  // A snapshot of an earlier run is not a read: an empty one does not stand for a quiet cluster yet.
  OfferRest(s.key, settled = s.list != null && s.savedAt == null || s.problem != null, entries, s.key) { entries.flatMap { if (it is AttentionEntry.Group) it.items else listOf((it as AttentionEntry.One).item) }.mapNotNull { it.target(s.key) } }
  // Whether the Logs of a failing workload opens now, decided once for the whole list.
  val logsOff = rememberLogsOff()
  LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(listGap(pane.compact))) {
    // With a rail the cluster and Settings are there, on every page.
    if (!pane.clusterInRail && pane.compact) {
      // A compact list names the cluster in one line, which switches it as the pill does.
      item {
        Box {
          Text(listOfNotNull(clusterName(s.key, s.cluster), actAsLabel(rememberActAs(cluster))).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.now_switch_cluster), onClick = onSwitch).heightIn(min = 48.dp).padding(start = 12.dp, end = 8.dp, top = 16.dp))
          if (pane.beside) ClusterMenu(switching, onSwitched, navigate)
        }
      }
    } else if (!pane.clusterInRail) {
      item {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.weight(1f)) {
            ClusterPill(clusterName(s.key, s.cluster), s.server, demo = cluster?.demo == true, actAs = actAsLabel(rememberActAs(cluster)), onClick = onSwitch)
            if (pane.beside) ClusterMenu(switching, onSwitched, navigate)
          }
          SearchAction(Modifier.padding(top = 12.dp))
          SettingsGear(onClick = { navigate(SettingsKey) }, modifier = Modifier.padding(top = 12.dp, end = 8.dp))
        }
      }
    }
    item {
      val count = s.list?.count
      if (pane.clusterInRail) Spacer(Modifier.height(8.dp))
      val side = if (pane.compact) 12.dp else 16.dp
      Text(
        when (count) {
          // Nothing is read before a sign-in, so "Checking" would never end; nor after a read that failed, which the line under says.
          null -> stringResource(if (signedOut) R.string.oidc_state_signed_out else if (s.problem != null) R.string.now_not_read else R.string.now_checking)
          // Nothing found where the credentials may not read everything is not a quiet cluster.
          0 -> stringResource(NowRefusals.quiet(s.summary))
          else -> pluralStringResource(R.plurals.now_need_you, count, count)
        },
        style = if (pane.compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium,
        // What was read before a failure, or is not all read again yet, is not told as now.
        color = if (count == null || s.notReadSince != null || checking.shown && checking.any) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = side, vertical = 8.dp),
      )
      // Why the cluster was not read: over what Now still shows, a strip that dates it; with nothing read, the whole notice.
      val failure = NowNotices.failure(s.problem, s.notReadSince, signedOut)
      // The fixes open this cluster's page, even while the cluster in use switches.
      val fixes = remember(s.key, onRetry, navigate) {
        val page = { navigate(ClusterKey(s.key)) }
        mapOf(Fix.RETRY to onRetry, Fix.CLUSTER_SETTINGS to page, Fix.SIGN_IN to page, Fix.SEE_ACCESS to page, Fix.TALOS_SETTINGS to { navigate(TalosKey) })
      }
      StaleStrip(failure?.takeIf { it.freshness is Freshness.Stale }, fixes)
      if (failure == null) {
        SavedAtLine(s.savedAt ?: checking.told, side)
      }
      // What these credentials may read is told on the cluster page, a tap away.
      if (count == 0 && NowRefusals.quiet(s.summary) == R.string.now_quiet_limited) NoticeView(NowNotices.limited(), Modifier.padding(horizontal = side, vertical = 4.dp), fixes)
      cluster?.let { SignInCard(it, Modifier.padding(horizontal = side, vertical = 4.dp)) }
      // When the cluster page shows beside the list it says why: the headline is enough here.
      if (failure != null && failure.freshness !is Freshness.Stale && !isSelected(ClusterKey(s.key))) NoticeView(failure, Modifier.padding(horizontal = side, vertical = 4.dp), fixes)
      // Kubernetes is silent and Talos is not: where to go from here.
      if (!signedOut && s.problem != null && s.talosAnswers) NoticeView(NowNotices.talosAnswers(), Modifier.padding(horizontal = side, vertical = 4.dp), mapOf(Fix.OPEN to { openTab(TopLevel.ORBIT) }))
    }
    // A compact list is its rows: the tiles, the ports and the pins belong to the full width.
    if (!pane.compact) {
      val firstTiles: @Composable RowScope.() -> Unit = {
          val m = s.summary
          Tile(fraction(m.nodesReady, m.nodes), pluralStringResource(R.plurals.now_tile_machines, m.nodes ?: 0), Modifier.weight(1f), refused = NowTile.NODES in m.refused, checking = checking.shown && checking.nodes) { openTab(TopLevel.ORBIT) }
          Tile(fraction(m.podsRunning, m.pods), pluralStringResource(R.plurals.now_tile_pods, m.pods ?: 0), Modifier.weight(1f), refused = NowTile.PODS in m.refused, checking = checking.shown && checking.pods) {
            navigate(SearchKey(if ((m.podsFailing ?: 0) > 0) "is:failing " else "pod/"))
          }
          val alerts = s.summary.firingAlerts
          if (alerts != null) {
            Tile("$alerts", alertsLabel(alerts, m.criticalAlerts).text(), Modifier.weight(1f), fail = m.criticalAlerts > 0, checking = checking.of(NowPart.ALERTS)) { navigate(AlertsKey) }
          } else {
            Tile(s.summary.warningsLastHour?.toString() ?: PENDING, pluralStringResource(R.plurals.now_tile_warnings, s.summary.warningsLastHour ?: 0), Modifier.weight(1f), warn = (s.summary.warningsLastHour ?: 0) > 0, refused = NowTile.WARNINGS in m.refused, checking = checking.shown && checking.events) {
              openTab(TopLevel.EVENTS)
            }
          }
      }
      // One tile per integration in use, each a third of a row like the tiles above: up to three on
      // one row, rows of three past that, so no label is cut to a quarter of the width.
      val m = s.summary
      // A snapshot's tiles stand from the first frame: the list does not move down as integrations are found.
      val t = s.withSavedTiles()
      val integrationTiles =
        buildList<@Composable RowScope.() -> Unit> {
          if (t.argo) add { Tile(fraction(m.appsSynced, m.apps), pluralStringResource(R.plurals.now_tile_apps, m.apps ?: 0), Modifier.weight(1f), warn = m.appsWarn, refused = NowTile.APPS in m.refused, checking = checking.of(NowPart.GIT_OPS)) { navigate(ArgoAppsKey) } }
          if (t.ceph)
            add {
              val label = m.cephFill?.let { stringResource(R.string.now_tile_ceph_fill, it) } ?: stringResource(R.string.now_tile_ceph)
              Tile(m.cephHealth ?: PENDING, label, Modifier.weight(1f), warn = m.cephHealth != null && m.cephHealth != "OK", refused = NowTile.CEPH in m.refused, checking = checking.of(NowPart.STORAGE)) { navigate(CephKey) }
            }
          t.etcd?.let { key ->
            add {
              // Without a leader etcd lists no member: the tile counts those that answer, and says so.
              val label = if (m.etcdNoLeader) R.plurals.now_tile_etcd_no_leader else R.plurals.now_tile_etcd
              Tile(m.etcdMembers?.toString() ?: PENDING, pluralStringResource(label, m.etcdMembers ?: 0), Modifier.weight(1f), warn = m.etcdNoLeader, checking = checking.of(NowPart.ETCD)) { navigate(key) }
            }
          }
          if (t.helmOn) add { Tile(fraction(m.helmDeployed, m.helmReleases), pluralStringResource(R.plurals.now_tile_helm, m.helmReleases ?: 0), Modifier.weight(1f), warn = m.helmWarn, checking = checking.of(NowPart.HELM)) { navigate(HelmReleasesKey) } }
          if (t.karpenterOn) add { NodePoolsTile(m, s.items.orEmpty(), Modifier.weight(1f), navigate) }
          s.autoscalerAt?.let { ns ->
            add {
              Tile(ClusterAutoscaler.tile(m.autoscalerState, m.autoscalerGroups, m.autoscalerGroupsOk)?.text() ?: PENDING, pluralStringResource(R.plurals.now_tile_node_groups, m.autoscalerGroups ?: 0), Modifier.weight(1f), warn = s.autoscaler.isNotEmpty(), checking = checking.of(NowPart.AUTOSCALER)) {
                navigate(ObjectKey("ConfigMap", ns, ClusterAutoscaler.STATUS))
              }
            }
          }
        }
      // A list pane dragged wider than a phone takes more tiles a row, so seven tiles are two rows and not three.
      val perRow = tilesPerRow(pane.span?.let { it.second - it.first }, short = windowHeight < SHORT_WINDOW, tiles = TILES_PER_ROW + integrationTiles.size)
      // The three tiles of every cluster lead the first row; the integrations fill it and the rows after.
      // Over an open dock the list keeps its height for the items: the tiles come back with the room.
      val beside = integrationTiles.take(perRow - TILES_PER_ROW)
      if (!pane.overDock) item {
        Row(Modifier.padding(horizontal = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          firstTiles()
          beside.forEach { it() }
          repeat(perRow - TILES_PER_ROW - beside.size) { Spacer(Modifier.weight(1f)) }
        }
      }
      if (!pane.overDock) integrationTiles.drop(beside.size).chunked(perRow).forEach { row ->
        item {
          Row(Modifier.padding(horizontal = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { it() }
            repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
          }
        }
      }
      // Ports of this phone open into a cluster are told here while they run, from any cluster.
      if (forwarding) item(key = "forwards") { PortForwardsRow(Modifier.padding(horizontal = 12.dp)) }
      if (pins.isNotEmpty()) {
        item(key = "pins") {
          // The machines pinned, judged as their rows in Machines: Now reads the nodes and the pods anyway.
          val machines = if (cluster != null && pins.any { it.builtIn == "Node" }) app.data(cluster) else null
          val nodes = machines?.nodes?.state?.collectAsStateWithLifecycle()?.value?.value
          val pods = machines?.pods?.state?.collectAsStateWithLifecycle()?.value?.value
          val usage = machines?.takeIf { rememberMetricsStore() != null }?.nodeUsage?.state?.collectAsStateWithLifecycle()?.value?.value
          val states =
            remember(pins, s.list, nodes, pods, usage, s.told) {
              pins.map { pin ->
                val node = if (pin.builtIn == "Node") nodes?.firstOrNull { it.metadata.name == pin.name } else null
                val look = node != null && Fleet.withPods(Fleet.machine(node), pods.orEmpty()).copy(usage = usage?.byNode?.get(pin.name)).down
                pin to PinState.of(pin, s.list, if (pin.builtIn == "Node") setOfNotNull(pin.name, node?.address) else emptySet(), look, s.told)
              }
            }
          PinChips(states, onOpen = navigate, onMore = { openTab(TopLevel.SEARCH) }, Modifier.padding(horizontal = 16.dp))
        }
      }
    }
    val firstFailing = s.core?.firstOrNull { it is AttentionItem.FailingWorkload }
    // The line was read for the workload that was first then.
    val logged = (firstFailing as? AttentionItem.FailingWorkload)?.workload == s.firstFailureOf
    // The first failing workload the list shows on its own is told in full: the others, and those of a group, on a line.
    val lead = entries.firstNotNullOfOrNull { ((it as? AttentionEntry.One)?.item as? AttentionItem.FailingWorkload) }
    entries.forEachIndexed { at, entry ->
      // In a compact list each rank starts under its glyph and how many items it holds.
      if (pane.compact && entry.severity != entries.getOrNull(at - 1)?.severity) {
        item(key = "rank-${entry.severity}") { RankHeader(entry.severity, entries.filter { it.severity == entry.severity }.sumOf { if (it is AttentionEntry.Group) it.items.size else 1 }) }
      }
      // A row takes a hairline when another is above it.
      val below = at > 0
      when (entry) {
        is AttentionEntry.One ->
          item(key = entry.item.id.key) {
            val name = itemName(entry.item)
            ItemRow(entry.item, s.firstFailureLog.takeIf { entry.item == firstFailing && logged }, s.alertsOn[entry.item.id.key].orEmpty(), owned.ownerOf(entry.item), now, nested = false, divider = below, open = entry.item == lead, logsOff, navigate) {
              onSnooze(SnoozeTarget(name, listOf(entry.item)))
            }
          }
        is AttentionEntry.Group -> {
          val open = entry.key in expanded
          item(key = "group|${entry.key}") {
            val title = groupTitle(entry)
            GroupRow(entry, title, open, divider = below, onSnooze = { onSnooze(SnoozeTarget(title, entry.items)) }) { expanded = if (open) expanded - entry.key else expanded + entry.key }
          }
          // The items of an open group follow it as flat rows, set in from its edge.
          if (open) {
            items(entry.items, key = { it.id.key }) { item ->
              val name = itemName(item)
              ItemRow(item, s.firstFailureLog.takeIf { item == firstFailing && logged }, s.alertsOn[item.id.key].orEmpty(), owned.ownerOf(item), now, nested = true, divider = true, open = false, logsOff, navigate) {
                onSnooze(SnoozeTarget(name, listOf(item)))
              }
            }
          }
        }
      }
    }
    val snoozed = s.list?.snoozed.orEmpty().size
    if (snoozed > 0) {
      item(key = "snoozed") {
        Row(
          Modifier.fillMaxWidth().clickable(onClick = onShowSnoozed).heightIn(min = 48.dp).padding(start = rowStart(nested = false), end = ROW_INSET + 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(painterResource(R.drawable.ic_snooze), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
          Text(stringResource(R.string.now_snoozed, snoozed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
          Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
      }
    }
    // What is under way comes after every item, gray: it asks nothing of a person while it moves.
    val underWay = s.list?.underWay.orEmpty()
    underWay.forEachIndexed { at, entry ->
      val below = at > 0 || entries.isNotEmpty() || snoozed > 0
      when (entry) {
        is AttentionEntry.One -> item(key = entry.item.id.key) { ItemRow(entry.item, null, emptyList(), null, now, nested = false, divider = below, open = false, logsOff, navigate) {} }
        is AttentionEntry.Group -> {
          val open = entry.key in expanded
          item(key = "group|${entry.key}") { GroupRow(entry, groupTitle(entry), open, divider = below, onSnooze = null) { expanded = if (open) expanded - entry.key else expanded + entry.key } }
          if (open) items(entry.items, key = { it.id.key }) { item -> ItemRow(item, null, emptyList(), null, now, nested = true, divider = true, open = false, logsOff, navigate) {} }
        }
      }
    }
    // Once nothing needs a person, the room left tells what will soon and what changed lately.
    if (s.list?.count == 0 && !pane.compact) {
      val comingUp = s.comingUp
      val lately = s.lately
      if (!comingUp.isEmpty) item(key = "coming-up") { ComingUpSection(comingUp, s.key, now, navigate) }
      if (!lately.isEmpty) item(key = "lately") { LatelySection(lately, now, navigate) }
    }
  }
}

/** What will need a person soon, the soonest first: each line opens the page that tells the rest. */
@Composable
private fun ComingUpSection(lines: Shown<ComingUp>, cluster: String, now: Instant, navigate: (NavKey) -> Unit) {
  QuietSection(stringResource(R.string.now_coming_up), lines.more) {
    lines.shown.forEachIndexed { i, line ->
      if (i > 0) Hairline(Modifier.padding(horizontal = 8.dp))
      when (line) {
        is ComingUp.Certificate -> {
          val ends = timeLeft(Duration.between(now, line.ends).seconds)
          val detail =
            line.renews?.let { stringResource(R.string.now_ahead_certificate_renews, line.namespace, ends, timeLeft(Duration.between(now, it).seconds)) }
              ?: stringResource(R.string.now_ahead_certificate, line.namespace, ends)
          QuietRow(line.name, detail) { navigate(ObjectKey("Certificate", line.namespace, line.name, IntegrationPages.CERT_MANAGER)) }
        }
        is ComingUp.KubeconfigCertificate -> {
          val days = Duration.between(now, line.ends).toDays().toInt()
          QuietRow(stringResource(R.string.now_kubeconfig_certificate_title), pluralStringResource(R.plurals.now_ahead_kubeconfig, days, days)) { navigate(ClusterKey(cluster)) }
        }
        is ComingUp.Run ->
          QuietRow(line.name, stringResource(R.string.now_ahead_run, line.kind, line.namespace, timeLeft(Duration.between(now, line.at).seconds), timeOfDay(line.at))) {
            navigate(ObjectKey(line.kind, line.namespace, line.name, line.group))
          }
        is ComingUp.Volume ->
          QuietRow(line.name, stringResource(R.string.now_volume_detail, line.namespace, line.percent, bytes(line.usedBytes.toDouble()), bytes(line.capacityBytes.toDouble()))) {
            navigate(ObjectKey("PersistentVolumeClaim", line.namespace, line.name))
          }
      }
    }
  }
}

/** What Argo CD and Helm changed lately, the newest first: each line opens the app or the release. */
@Composable
private fun LatelySection(lines: Shown<Change>, now: Instant, navigate: (NavKey) -> Unit) {
  QuietSection(stringResource(R.string.now_lately), lines.more) {
    lines.shown.forEachIndexed { i, line ->
      if (i > 0) Hairline(Modifier.padding(horizontal = 8.dp))
      val ago = agoPhrase(line.at, now)
      when (line) {
        is Change.ArgoSync ->
          QuietRow(line.name, line.revision?.let { stringResource(R.string.now_change_argo_revision, it, ago) } ?: stringResource(R.string.now_change_argo, ago)) { navigate(ObjectKey("Application", line.namespace, line.name, KnownVersions.ARGO)) }
        is Change.HelmRevision -> QuietRow(line.name, stringResource(R.string.now_change_helm, line.namespace, line.revision, ago)) { navigate(HelmReleaseKey(line.namespace, line.name)) }
      }
    }
  }
}

/** A section of a quiet Now: its title, its rows, and how many [more] lines it left out. */
@Composable
private fun QuietSection(title: String, more: Int, rows: @Composable () -> Unit) {
  Column(Modifier.padding(horizontal = 8.dp)) {
    SectionTitle(title, Modifier.padding(horizontal = 8.dp))
    rows()
    if (more > 0) {
      Text(pluralStringResource(R.plurals.now_quiet_more, more, more), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 8.dp))
    }
  }
}

/** A line of a quiet Now: what it is about, what to know of it, and a tap that opens it. It tells no health: nothing of it is wrong. */
@Composable
private fun QuietRow(title: String, detail: String, onClick: () -> Unit) {
  ListRow(onClick = onClick, edge = 8.dp, trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) }) {
    Text(title, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
  }
}

/** Shown in a tile until its call answers. */
private const val PENDING = "–"

private fun fraction(part: Int?, whole: Int?) = if (part == null || whole == null) PENDING else "$part/$whole"

/** Where the content of a flat row starts: under the headline of Now, or [nested] under the title of its group. */
private fun rowStart(nested: Boolean) = if (nested) 46.dp else ROW_INSET + ROW_CONTENT

/** The hairline over a flat row that follows another one: from the row's content to as far from the list's other edge. */
@Composable
private fun RowHairline(nested: Boolean) {
  Hairline(Modifier.padding(start = rowStart(nested), end = rowStart(nested = false)))
}

/**
 * While the list shows what was read before, the time it was read at ([savedAt]). Once
 * shown the line keeps its room and fades out as the cluster answers: what is under it does not
 * move up at opening.
 */
@Composable
private fun SavedAtLine(savedAt: Long?, side: Dp) {
  val kept = remember { mutableStateOf(savedAt) }
  if (savedAt != null && kept.value != savedAt) kept.value = savedAt
  val shown = kept.value ?: return
  val alpha by animateFloatAsState(if (savedAt != null) 1f else 0f, label = "saved-at")
  Text(
    stringResource(R.string.now_checked_as_of, clockOf(Instant.ofEpochMilli(shown), rememberNow()).text()),
    style = MaterialTheme.typography.bodySmall,
    color = LookoutTheme.colors.textTertiary,
    modifier = Modifier.padding(horizontal = side).graphicsLayer { this.alpha = alpha }.then(if (savedAt == null) Modifier.clearAndSetSemantics {} else Modifier),
  )
}

/**
 * The tap target of a flat row and its state layer, one box: the row's whole line, from one edge
 * of the list to the other and from the hairline above to the one below, square, as a
 * [casa.nerds.lookout.ui.components.rowLine]. Its content starts at [rowStart] and ends [end]
 * inside [ROW_INSET]. The row whose page shows beside the list is marked on that same box.
 */
@Composable
private fun Modifier.flatRow(nested: Boolean, end: Dp, onClick: () -> Unit): Modifier = rowTap(onClick).padding(start = rowStart(nested), top = ROW_PAD, bottom = ROW_PAD, end = ROW_INSET + end)

/** The box of a flat row without the insets of its content: the whole line, marked while its page shows beside the list. */
@Composable
private fun Modifier.rowTap(onClick: () -> Unit): Modifier {
  val mark = if (LocalRowSelected.current) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier
  return fillMaxWidth().then(mark).clickable(onClick = onClick)
}

/**
 * Lays a flat row that follows another over the list's [gap] above it, when [join]: its hairline
 * falls where the row above ends, so the boxes of the two rows meet at it.
 */
private fun Modifier.joinAbove(join: Boolean, gap: Dp = ITEM_GAP): Modifier =
  if (!join || gap == 0.dp) this
  else
    layout { measurable, constraints ->
      val gap = gap.roundToPx()
      val placeable = measurable.measure(constraints)
      layout(placeable.width, placeable.height - gap) { placeable.place(0, -gap) }
    }

/**
 * One item of the list, a flat row under a hairline when [divider]. [alerts] are the critical
 * alerts firing about the item's object: one more line on it. A failing workload is told in full
 * when [open], and never in a compact list.
 */
@Composable
private fun ItemRow(item: AttentionItem, log: String?, alerts: List<String>, owner: Owner?, now: Instant, nested: Boolean, divider: Boolean, open: Boolean, logsOff: (NavKey) -> ActionsOff?, navigate: (NavKey) -> Unit, onSnooze: () -> Unit) {
  val health = healthOf(item.severity)
  val note = if (alerts.isEmpty()) null else pluralStringResource(R.plurals.now_alerts_on_item, alerts.size, alerts.joinToString())
  val cluster = (LocalContext.current.applicationContext as LookoutApplication).clusters.selected.collectAsStateWithLifecycle().value?.key
  val compact = LocalPane.current.compact
  // A log opened from a row marks the row: its pod is the workload's.
  val pods = (item as? AttentionItem.FailingWorkload)?.pods.orEmpty()
  val selected = isSelected(item.target(cluster)) || pods.any { isSelected(ObjectKey("Pod", it.metadata.namespace, it.metadata.name)) }
  CompositionLocalProvider(LocalRowSelected provides selected, LocalRowNamespace provides item.id.namespace, LocalChecked provides checkedShare(LocalNowChecking.current.of(item))) {
    if (item is AttentionItem.FailingWorkload && compact) {
      CompactRow(health, nested, item.workload.name, pluralStringResource(R.plurals.now_compact_restarts, item.restarts, item.restarts)) { navigate(ObjectKey(item.workload.kind, item.workload.namespace, item.workload.name)) }
    } else {
      // A marked row's text takes the mark's own content color, as a pressed row's keeps its own.
      val text = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else LocalContentColor.current
      Column(Modifier.joinAbove(divider && !compact, listGap(compact))) {
        if (divider && !compact) RowHairline(nested)
        CompositionLocalProvider(LocalContentColor provides text) {
          if (item is AttentionItem.FailingWorkload && open) OpenFailingRow(item, log, note, owner, logsOff, navigate, onSnooze)
          else ItemContent(item, health, log, note, owner, now, nested, logsOff, navigate, onSnooze)
        }
      }
    }
  }
}

/** What of Now is still as it was before this visit. */
private val LocalNowChecking = compositionLocalOf { NowChecking() }

/** [LocalChecked] of a row or a tile that is being [checking]: it fades in, and out once read. */
@Composable
private fun checkedShare(checking: Boolean): Float = animateFloatAsState(if (checking) 1f else 0f, label = "checked").value

/** The glyph of a row: the ring of what is under way until its state was read again. */
@Composable
private fun RowGlyph(health: Health, modifier: Modifier = Modifier, size: Dp = 12.dp) {
  if (LocalChecked.current < 0.5f) return HealthGlyph(health, modifier, size)
  val said = stringResource(R.string.now_checking)
  HealthGlyph(Health.PENDING, modifier.semantics { contentDescription = said }, size, describe = false)
}

/** Whether the row being drawn is the one whose page shows in the pane beside the list. */
private val LocalRowSelected = compositionLocalOf { false }

/** The namespace of the item whose row is being drawn: a compact row leaves it out of its one line. */
private val LocalRowNamespace = compositionLocalOf { "" }

/** The start of a rank in a compact list: its glyph and how many items it holds. */
@Composable
private fun RankHeader(severity: Severity, count: Int) {
  Row(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(if (severity == Severity.FAIL) Health.FAIL else Health.WARN, size = 10.dp)
    Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * An item in a compact list: its glyph, its name cut in the middle, and the one [line] that
 * tells its state. A tap opens it beside the list, which marks the row.
 */
@Composable
private fun CompactRow(health: Health, nested: Boolean, title: String, line: String, onClick: () -> Unit) {
  val selected = LocalRowSelected.current
  Row(
    Modifier.fillMaxWidth().background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).clickable(onClick = onClick).heightIn(min = 48.dp).padding(start = if (nested) 24.dp else 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    RowGlyph(health)
    Column {
      val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
      CheckedText(title, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = content, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
      if (line.isNotEmpty()) CheckedText(line, style = MaterialTheme.typography.bodySmall, color = if (selected) content else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
private fun ItemContent(item: AttentionItem, health: Health, log: String?, note: String?, owner: Owner?, now: Instant, nested: Boolean, logsOff: (NavKey) -> ActionsOff?, navigate: (NavKey) -> Unit, onSnooze: () -> Unit) {
  // One answer to "what does this item open", for its row, for the row marked beside its page and for the page shown at rest.
  val cluster = (LocalContext.current.applicationContext as LookoutApplication).clusters.selected.collectAsStateWithLifecycle().value?.key
  val open: () -> Unit = { item.target(cluster)?.let(navigate) }
  when (item) {
    is AttentionItem.FailingWorkload -> FailingRow(item, log, note, owner, nested, logsOff, navigate, onSnooze)
    is AttentionItem.NodePool -> {
      val detail =
        if (item.blocked != null) pluralStringResource(R.plurals.now_node_pool_blocked, item.pending, item.pending, item.blocked.text())
        else pluralStringResource(R.plurals.now_node_pool_limit, item.pending, item.pending, item.limits.joinToString())
      SimpleRow(health, nested, item.name, detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.NodeClaim -> {
      val since = ago(instant(item.since), now)
      val detail =
        when (item.stage) {
          "Launched" -> stringResource(R.string.now_node_claim_launch, item.nodePool.orEmpty(), since)
          "Registered" -> stringResource(R.string.now_node_claim_register, item.nodePool.orEmpty(), since)
          else -> stringResource(R.string.now_node_claim_initialize, item.nodePool.orEmpty(), since)
        }
      SimpleRow(health, nested, item.name, listOfNotNull(detail, item.message).joinToString("\n"), note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.ClusterAutoscaler -> {
      val detail =
        if (item.state == "Silent") stringResource(R.string.now_autoscaler_silent, ago(instant(item.since), now))
        else listOfNotNull(stringResource(R.string.now_autoscaler_unhealthy, item.namespace), item.detail).joinToString("\n")
      SimpleRow(health, nested, CLUSTER_AUTOSCALER, detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.NodeGroupBackoff ->
      SimpleRow(health, nested, item.group, listOfNotNull(stringResource(R.string.now_node_group_backoff), listOfNotNull(item.code, item.message).joinToString(": ").ifEmpty { null }).joinToString("\n"), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Alert -> {
      val n = item.instances.size
      val first = item.instances.first()
      val firing = pluralStringResource(R.plurals.now_alert_detail, n, n)
      // One alert opens on its page; several of one name on the list, which groups them by name.
      SimpleRow(health, nested, item.name, listOfNotNull(firing, first.summary).joinToString(" · "), onSnooze = onSnooze) { open() }
    }
    is AttentionItem.FailedJob -> {
      val started = instant(item.started)
      SimpleRow(health, nested, item.name, if (started != null) stringResource(R.string.now_job_failed, item.namespace, agoPhrase(started, now)) else stringResource(R.string.now_job_failed_undated, item.namespace), note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.FailingCronJob -> {
      val last = item.lastFailure?.let { runCatching { Instant.parse(it) }.getOrNull() }
      SimpleRow(health, nested, item.name, pluralStringResource(R.plurals.now_cronjob_detail, item.failedRuns, item.failedRuns, item.reason, agoPhrase(last, now), item.namespace), note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.NodeNotReady ->
    {
      val services = item.talosServices.takeIf { it.isNotEmpty() }?.let { pluralStringResource(R.plurals.now_talos_services, it.size, it.joinToString()) }
      SimpleRow(health, nested, item.node.metadata.name, listOfNotNull(stringResource(R.string.now_node_not_ready), services).joinToString("\n"), note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.NodePressure ->
      SimpleRow(health, nested, item.node, stringResource(R.string.now_node_pressure, item.conditions.joinToString()), note = note, onSnooze = onSnooze) { open() }
    is AttentionItem.NodeCordoned ->
      SimpleRow(health, nested, item.node, stringResource(R.string.now_node_cordoned, ago(instant(item.since), now)), note = note, onSnooze = onSnooze) { open() }
    is AttentionItem.StuckDeletion -> {
      val n = item.pods.size
      val detail = pluralStringResource(R.plurals.now_stuck_deletion_detail, n, n, ago(instant(item.since), now), item.workload.kind, item.workload.namespace)
      SimpleRow(health, nested, if (n == 1) item.pods.first() else item.workload.name, listOfNotNull(detail, removalLine(item.removal)).joinToString("\n"), note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.StuckStarting -> {
      val n = item.pods.size
      val detail = pluralStringResource(R.plurals.now_stuck_starting_detail, n, n, ago(instant(item.since), now), item.workload.kind, item.workload.namespace, item.reason)
      SimpleRow(health, nested, if (n == 1) item.pods.first() else item.workload.name, listOfNotNull(detail, item.warning, removalLine(item.removal)).joinToString("\n"), note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.NotReadyWorkload -> {
      val n = item.pods.size
      val detail = pluralStringResource(R.plurals.now_not_ready_detail, n, n, ago(instant(item.since), now), item.workload.kind, item.workload.namespace)
      SimpleRow(health, nested, if (n == 1) item.pods.first() else item.workload.name, listOfNotNull(detail, item.warning, removalLine(item.removal)).joinToString("\n"), note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.ShortWorkload -> {
      val detail = stringResource(if (item.updated != null) R.string.now_behind_detail else R.string.now_short_detail, item.updated ?: item.available, item.desired, ago(instant(item.since), now), item.workload.kind, item.workload.namespace)
      SimpleRow(health, nested, item.workload.name, "$detail\n${item.cause}", note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.PendingClaim -> {
      val why =
        when {
          item.storageClass == null -> stringResource(R.string.now_claim_no_class)
          item.classMissing -> stringResource(R.string.now_claim_class_missing, item.storageClass)
          else -> stringResource(R.string.now_claim_class, item.storageClass)
        }
      SimpleRow(health, nested, item.name, stringResource(R.string.now_claim_detail, item.namespace, ago(instant(item.since), now), why), note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.VolumeFilling -> {
      val fill = stringResource(R.string.now_volume_detail, item.namespace, item.percent, bytes(item.usedBytes.toDouble()), bytes(item.capacityBytes.toDouble()))
      val inodes = item.inodePercent?.takeIf { it >= Attention.VOLUME_WARN }?.let { stringResource(R.string.now_volume_inodes, it) }
      val pods = item.pods.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.now_volume_pods, it.joinToString()) }
      SimpleRow(health, nested, item.name, listOfNotNull(listOfNotNull(fill, inodes).joinToString(" · "), pods).joinToString("\n"), note = note, onSnooze = onSnooze) {
        open()
      }
    }
    is AttentionItem.TalosServices ->
      SimpleRow(health, nested, item.machine, pluralStringResource(R.plurals.now_talos_services, item.services.size, item.services.joinToString()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.TalosTime -> {
      val detail = instant(item.since)?.let { stringResource(R.string.now_talos_time_for, ago(it, now)) } ?: stringResource(R.string.now_talos_time)
      SimpleRow(health, nested, item.machine, detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.TalosStage ->
      SimpleRow(health, nested, item.machine, stringResource(R.string.now_talos_stage, item.stage, ago(instant(item.since), now)), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.TalosDrift ->
      SimpleRow(health, nested, stringResource(R.string.now_talos_drift_title), stringResource(R.string.now_talos_drift, FleetHealth.versionCounts(item.versions.zip(item.counts)).text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Etcd -> {
      val detail =
        if (item.alarms.isNotEmpty()) stringResource(R.string.now_etcd_alarm, item.alarms.joinToString())
        else pluralStringResource(R.plurals.now_etcd_no_margin, item.voters, item.voters)
      SimpleRow(health, nested, ETCD, detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.Flux ->
      SimpleRow(health, nested, item.name, stringResource(R.string.now_flux_detail, item.kind, item.namespace, item.message.text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Velero ->
      SimpleRow(health, nested, item.name, stringResource(R.string.now_velero_detail, item.kind, item.namespace, item.message.text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Kopiur ->
      SimpleRow(health, nested, item.name, stringResource(R.string.now_kopiur_detail, item.kind, item.namespace.ifEmpty { stringResource(R.string.now_kopiur_cluster) }, item.message.text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Crossplane ->
      SimpleRow(health, nested, item.name, listOf(item.kind, item.namespace, item.message.text()).filter { it.isNotEmpty() }.joinToString(" · "), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.HelmRelease -> {
      val detail =
        instant(item.since)?.let { stringResource(R.string.now_helm_pending, item.namespace, item.status, ago(it, now)) } ?: stringResource(R.string.now_helm_failed, item.namespace, item.revision)
      SimpleRow(health, nested, item.name, detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.ArgoUnderWay -> UnderWayRow(item, nested, open)
    is AttentionItem.GitOpsApp -> SimpleRow(health, nested, item.name, argoDetail(item, now), note = note, onSnooze = onSnooze) { open() }
    is AttentionItem.Storage -> {
      val unchecked = item.uncheckedSince?.let { stringResource(R.string.now_ceph_unchecked, agoPhrase(instant(it), now)) }
      SimpleRow(health, nested, itemName(item), listOfNotNull(unchecked, item.message).joinToString("\n"), note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.Certificate ->
      SimpleRow(health, nested, item.name, stringResource(R.string.now_certificate_detail, item.namespace, item.message.text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Database ->
      SimpleRow(health, nested, item.name, stringResource(R.string.now_database_detail, item.namespace, item.message.text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.OomBelowTarget -> {
      val killed = stringResource(R.string.now_vpa_oom, item.kind, item.namespace, item.container, agoPhrase(instant(item.killedAt), now))
      val gap = stringResource(if (item.limit) R.string.now_vpa_oom_limit else R.string.now_vpa_oom_request, item.below, item.target)
      SimpleRow(health, nested, item.workload, "$killed\n$gap", note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.Scrape ->
      SimpleRow(health, nested, item.name, stringResource(R.string.now_scrape_detail, item.kind, item.namespace, item.message.text()), note = note, onSnooze = onSnooze) {
        open()
      }
    is AttentionItem.Webhook -> {
      val down = stringResource(if (item.failClosed) R.string.now_webhook_closed else R.string.now_webhook_open, item.services.joinToString())
      val skipped = item.skipped.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.now_webhook_skipped, it.joinToString()) }
      // What becomes of writes first, which the row's lines cut last; the page lists the webhooks.
      val detail = listOfNotNull(down, skipped, item.kind).joinToString("\n")
      SimpleRow(health, nested, item.name, detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.KubeconfigCertificate -> {
      val day = remember(item.expires) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.ofEpochSecond(item.expires).atZone(ZoneId.systemDefault())) }
      val left = ((item.expires - now.epochSecond) / (24 * 3600L)).toInt()
      val detail =
        when {
          item.ended -> stringResource(R.string.now_kubeconfig_certificate_ended, day)
          left == 0 -> stringResource(R.string.now_kubeconfig_certificate_today)
          else -> pluralStringResource(R.plurals.now_kubeconfig_certificate_soon, left, left)
        }
      SimpleRow(health, nested, stringResource(R.string.now_kubeconfig_certificate_title), detail, note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.AlertRules -> {
      val detail =
        if (item.total == 0) stringResource(R.string.now_rules_down, item.engine)
        else pluralStringResource(R.plurals.now_rules_failing, item.total, item.failing, item.total, item.engine)
      SimpleRow(health, nested, stringResource(R.string.now_rules_title), listOfNotNull(detail, item.error).joinToString("\n"), note = note, onSnooze = onSnooze) { open() }
    }
    is AttentionItem.Unschedulable -> {
      // What a node autoscaler said of it: a node on its way, or why none comes.
      val scaleUp = item.scaleUp?.let { ScaleUpEvents.said(it) }?.said?.text()
      // The autoscaler's words come before the scheduler's, which run long and are cut.
      val said = listOfNotNull(scaleUp, item.message ?: stringResource(R.string.now_unschedulable)).joinToString("\n")
      SimpleRow(health, nested, item.workload.name, "${item.workload.kind} · ${item.workload.namespace} · $said", note = note, onSnooze = onSnooze) {
        open()
      }
    }
  }
}

/**
 * What is wrong with an Argo CD app: each of its health and sync that is not the good one (for
 * how long when it stays Progressing), a sync that has run for long, and under them the error Argo
 * CD reports, with its message.
 */
@Composable
private fun argoDetail(item: AttentionItem.GitOpsApp, now: Instant): String {
  // A sync that runs long is what keeps an app Progressing: its time is told once, on the sync.
  val syncing = instant(item.syncingSince)?.let { stringResource(R.string.now_argo_syncing, ago(it, now)) }
  val health = instant(item.progressingSince)?.takeIf { syncing == null }?.let { stringResource(R.string.now_argo_progressing, ago(it, now)) } ?: argoHealthLabel(item.health)
  val states = listOfNotNull(stringResource(R.string.now_argo_app), syncing, health, argoSyncLabel(item.sync)).joinToString(" · ")
  val error = item.condition?.let { type -> listOfNotNull(type, item.message?.let(ArgoConditions::cause)).joinToString(": ") }
  return listOfNotNull(states, error).joinToString("\n")
}

/** The glyph of an item or a group: red for what fails, amber for a look, the blue ring for what is under way. */
private fun healthOf(severity: Severity): Health =
  when (severity) {
    Severity.FAIL -> Health.FAIL
    Severity.WARN -> Health.WARN
    Severity.UNDER_WAY -> Health.PENDING
  }

/**
 * An Argo CD app with something under way: its name, and how far its sync is or for how long it
 * is Progressing, the time moving each second. Gray, with no snooze: it asks nothing yet. A tap
 * opens the app, whose page tells the sync in full.
 */
@Composable
private fun UnderWayRow(item: AttentionItem.ArgoUnderWay, nested: Boolean, open: () -> Unit) {
  val now = argoClock(running = true)
  val line = argoUnderWayLine(item.stage, item.synced, item.total, item.step, item.wave, instant(item.since), now)
  // A compact list draws it as its other rows, and marks it when its app shows beside the list.
  if (LocalPane.current.compact) {
    CompactRow(Health.PENDING, nested, item.name, line, open)
    return
  }
  Row(
    Modifier.heightIn(min = 56.dp).flatRow(nested, end = 8.dp, onClick = open),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    RowLines(Health.PENDING) {
      CheckedText(breakable(item.name), fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
      CheckedText(listOf(stringResource(R.string.now_argo_app), line).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** A time an item carries as text, null when it does not read. */
private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

/** What the items of [group] have in common, as the title of its card. */
@Composable
private fun groupTitle(group: AttentionEntry.Group): String {
  val n = group.items.size
  return when (group.reasonClass) {
    ReasonClass.FAILING ->
      when (group.trouble) {
        Reason.IMAGE -> stringResource(R.string.now_group_image, n)
        Reason.CONFIG -> stringResource(R.string.now_group_config, n)
        Reason.JOB -> stringResource(R.string.now_group_jobs, n)
        else -> stringResource(R.string.now_group_crash, n)
      }
    ReasonClass.FAILED_RUNS -> stringResource(R.string.now_group_cronjobs, n)
    ReasonClass.UNSCHEDULABLE -> stringResource(R.string.now_group_unschedulable, n)
    ReasonClass.NOT_READY -> stringResource(R.string.now_group_nodes, n)
    ReasonClass.PRESSURE -> stringResource(R.string.now_group_pressure, n, group.trouble.replace("+", ", "))
    ReasonClass.CORDONED -> stringResource(R.string.now_group_cordoned, n)
    ReasonClass.STUCK_DELETION -> stringResource(R.string.now_group_stuck_deletion, n)
    ReasonClass.STUCK_STARTING -> stringResource(R.string.now_group_stuck_starting, n)
    ReasonClass.PODS_NOT_READY -> stringResource(R.string.now_group_not_ready, n)
    ReasonClass.SHORT -> stringResource(R.string.now_group_short, n)
    ReasonClass.CLAIM -> stringResource(if (group.trouble == Reason.NO_CLASS) R.string.now_group_claims_no_class else R.string.now_group_claims, n)
    ReasonClass.VOLUME -> stringResource(if (group.trouble == Reason.FULL) R.string.now_group_volumes_full else R.string.now_group_volumes, n)
    ReasonClass.ALERT -> stringResource(R.string.now_group_alerts, n)
    ReasonClass.TALOS_SERVICE -> stringResource(R.string.now_group_talos_services, n, group.trouble.replace("+", ", "))
    ReasonClass.TALOS_TIME -> stringResource(R.string.now_group_talos_time, n)
    ReasonClass.TALOS_STAGE -> stringResource(R.string.now_group_talos_stage, n, group.trouble)
    ReasonClass.FLUX -> stringResource(if (group.trouble == Reason.FAILING) R.string.now_group_flux_failing else R.string.now_group_flux_suspended, n)
    ReasonClass.CROSSPLANE ->
      stringResource(
        when (group.trouble) {
          Reason.PACKAGE -> R.string.now_group_crossplane_packages
          Reason.FAILING -> R.string.now_group_crossplane_failing
          else -> R.string.now_group_crossplane_look
        },
        n,
      )
    ReasonClass.VELERO ->
      stringResource(
        when (group.trouble) {
          VeleroTrouble.BACKUP_FAILED -> R.string.now_group_velero_backup_failed
          VeleroTrouble.BACKUP_PARTIAL -> R.string.now_group_velero_backup_partial
          VeleroTrouble.LOCATION -> R.string.now_group_velero_location
          VeleroTrouble.SCHEDULE_INVALID -> R.string.now_group_velero_schedule_invalid
          VeleroTrouble.SCHEDULE_LATE -> R.string.now_group_velero_schedule_late
          VeleroTrouble.LAST_FAILED -> R.string.now_group_velero_last_failed
          VeleroTrouble.RESTORE_STUCK -> R.string.now_group_velero_restore_stuck
          else -> R.string.now_group_velero_restore_failed
        },
        n,
      )
    ReasonClass.KOPIUR ->
      stringResource(
        when (group.trouble) {
          KopiurTrouble.SNAPSHOT_FAILED -> R.string.now_group_kopiur_snapshot_failed
          KopiurTrouble.SNAPSHOT_WAITING -> R.string.now_group_kopiur_snapshot_waiting
          KopiurTrouble.REPOSITORY -> R.string.now_group_kopiur_repository
          KopiurTrouble.SCHEDULE_BLOCKED -> R.string.now_group_kopiur_schedule_blocked
          KopiurTrouble.SCHEDULE_LATE -> R.string.now_group_kopiur_schedule_late
          KopiurTrouble.RESTORE_STUCK -> R.string.now_group_kopiur_restore_stuck
          KopiurTrouble.MAINTENANCE -> R.string.now_group_kopiur_maintenance
          else -> R.string.now_group_kopiur_restore_failed
        },
        n,
      )
    ReasonClass.HELM -> stringResource(if (group.trouble == Reason.FAILING) R.string.now_group_helm_failed else R.string.now_group_helm_pending, n)
    ReasonClass.GITOPS ->
      when {
        group.trouble == Reason.HEALTH_UNKNOWN -> stringResource(R.string.now_group_apps_unknown, n)
        group.trouble == Reason.PROGRESSING -> stringResource(R.string.now_group_apps_progressing, n)
        group.trouble == Reason.SYNC_RUNNING -> stringResource(R.string.now_group_apps_syncing, n)
        group.items.all { it is AttentionItem.GitOpsApp && it.condition == group.trouble } -> stringResource(R.string.now_group_apps_error, n, group.trouble)
        else -> stringResource(R.string.now_group_apps, n, group.trouble)
      }
    ReasonClass.ARGO_UNDER_WAY -> stringResource(if (group.trouble == Reason.SYNC_RUNNING) R.string.now_group_argo_syncing else R.string.now_group_argo_progressing, n)
    ReasonClass.CERTIFICATE -> stringResource(if (group.trouble == Reason.FAILING) R.string.now_group_certificates_failing else R.string.now_group_certificates_expiring, n)
    ReasonClass.DATABASE -> stringResource(if (group.trouble == Reason.FAILING) R.string.now_group_databases_failing else R.string.now_group_databases_degraded, n)
    ReasonClass.NODE_POOL -> stringResource(R.string.now_group_node_pools, n)
    ReasonClass.NODE_CLAIM -> stringResource(R.string.now_group_node_claims, n, group.trouble)
    ReasonClass.NODE_GROUP -> stringResource(R.string.now_group_node_groups, n)
    ReasonClass.OOM_BELOW_TARGET -> stringResource(R.string.now_group_oom_below_target, n)
    ReasonClass.SCRAPE ->
      stringResource(
        when (group.trouble) {
          Reason.SELECTS_NOTHING -> R.string.now_group_scrapes_nothing
          Reason.FAILING -> R.string.now_group_scrapes_failing
          else -> R.string.now_group_scrapes_down
        },
        n,
      )
    ReasonClass.WEBHOOK -> stringResource(if (group.trouble == Reason.BLOCKED) R.string.now_group_webhooks_closed else R.string.now_group_webhooks_open, n)
    else -> stringResource(R.string.now_group_other, n, group.trouble)
  }
}

/**
 * Similar items as one entry, a flat row under a hairline when [divider]: what they share,
 * where they are, and a tap to show each of them.
 */
@Composable
private fun GroupRow(group: AttentionEntry.Group, title: String, open: Boolean, divider: Boolean, onSnooze: (() -> Unit)?, onToggle: () -> Unit) {
  val namespaces = group.namespaces
  val where =
    if (namespaces.isEmpty()) group.items.joinToString(limit = SHOWN_IN_GROUP) { it.id.name }
    else stringResource(R.string.now_group_in, namespaces.joinToString(limit = SHOWN_IN_GROUP))
  val state = stringResource(if (open) R.string.now_group_open else R.string.now_group_closed)
  val checking = LocalNowChecking.current
  CompositionLocalProvider(LocalChecked provides checkedShare(group.items.any(checking::of))) { GroupLines(group, title, where, state, divider, onSnooze, open, onToggle) }
}

@Composable
private fun GroupLines(group: AttentionEntry.Group, title: String, where: String, state: String, divider: Boolean, onSnooze: (() -> Unit)?, open: Boolean, onToggle: () -> Unit) {
  if (LocalPane.current.compact) {
    Box(Modifier.semantics { stateDescription = state }) { CompactRow(if (group.severity == Severity.FAIL) Health.FAIL else Health.WARN, nested = false, title, where, onToggle) }
    return
  }
  Column(Modifier.joinAbove(divider, listGap(LocalPane.current.compact))) {
    if (divider) RowHairline(nested = false)
    // Without Snooze the chevron takes the column of the other rows' Snooze.
    Row(Modifier.semantics { stateDescription = state }.flatRow(nested = false, end = if (onSnooze == null) 12.dp else 0.dp, onClick = onToggle), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      val icons = MaterialTheme.colorScheme.onSurfaceVariant
      RowLines(healthOf(group.severity)) {
        CheckedText(title, style = MaterialTheme.typography.titleMedium)
        CheckedText(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
      // Snooze keeps the right edge, where every row has it.
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = icons, modifier = Modifier.align(Alignment.CenterVertically).size(20.dp).rotate(if (open) 270f else 90f))
      onSnooze?.let { SnoozeButton(icons, it, Modifier.align(Alignment.CenterVertically)) }
    }
  }
}

/** Opens the choice of how long to set an item aside: on its right edge, under the thumb. */
@Composable
private fun SnoozeButton(tint: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
  IconButton(onClick = onClick, modifier = modifier) { Icon(painterResource(R.drawable.ic_snooze), contentDescription = stringResource(R.string.now_snooze), tint = tint) }
}

/** A group names this many namespaces or objects, then counts the rest. */
private const val SHOWN_IN_GROUP = 3

private val PILL_WIDTH = 264.dp
private val PILL_HEIGHT = 56.dp

@Composable
private fun ClusterPill(name: String, server: String?, demo: Boolean, actAs: String?, onClick: () -> Unit) {
  // Two lines at the font scale in use, whether this cluster has a second one or not.
  val lines = with(LocalDensity.current) { MaterialTheme.typography.titleSmall.lineHeight.toDp() + MaterialTheme.typography.labelSmall.lineHeight.toDp() }
  Surface(
    onClick = onClick,
    shape = Corners.pill,
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    // One size for every cluster, one line per text: switching cluster never resizes it.
    modifier = Modifier.padding(start = 16.dp, top = 12.dp).size(width = PILL_WIDTH, height = maxOf(PILL_HEIGHT, lines + 16.dp)),
  ) {
    Row(Modifier.padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      // The circle takes the cluster's color, the one of the status bar.
      val fill = inUseFill()
      Surface(shape = Corners.pill, color = fill ?: MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(36.dp)) {
        Box(contentAlignment = Alignment.Center) {
          Icon(painterResource(R.drawable.ic_fleet), contentDescription = null, tint = if (fill != null) LookoutTheme.colors.onClusterFill else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
      }
      Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
          if (demo) DemoTag()
        }
        if (demo) Text(stringResource(R.string.demo_where), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        // Who it acts as comes first: the server is cut before it is.
        else if (server != null || actAs != null) Text(listOfNotNull(actAs, server?.removePrefix("https://")).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
      }
    }
  }
}

/** The most tiles on one row: a third of the width each, where every label fits on two lines. */
private const val TILES_PER_ROW = 3

/** The least width of a tile whose label still fits on two lines, and the gap between two tiles. */
private val TILE_MIN_WIDTH = 104.dp
private val TILE_GAP = 8.dp

/**
 * How many tiles a row of a pane [width] wide holds: three on a phone and in a list as wide as
 * one (null: no pane, a phone), more in a list the person dragged wider, seven at most. In a
 * [short] window a tile takes its narrowest, one line for its label, so the first item shows.
 * Of [tiles] in all, the last row never holds one alone where one more a row fits at the
 * narrowest.
 */
internal fun tilesPerRow(width: Dp?, short: Boolean = false, tiles: Int = 0): Int {
  if (width == null) return TILES_PER_ROW
  val fits = { tile: Dp -> ((width - 32.dp + TILE_GAP) / (tile + TILE_GAP)).toInt() }
  val perRow = fits(if (short) TILE_SHORT_WIDTH else TILE_MIN_WIDTH).coerceIn(TILES_PER_ROW, 7)
  return if (tiles > perRow && tiles % perRow == 1 && perRow < 7 && fits(TILE_SHORT_WIDTH) > perRow) perRow + 1 else perRow
}

/** The least size of a tile's count, as a share of its own: still read at a glance. */
private const val TILE_COUNT_LEAST = 0.7f

/** The width of a tile in a short window: its count and a label of one word or two. */
private val TILE_SHORT_WIDTH = 84.dp

/** Under this height a window gives its tiles the least room: a foldable unfolded, a tablet on its side in a split screen. */
internal val SHORT_WINDOW = 800.dp

/**
 * Karpenter's NodePools that can launch (Ready, under their limits) of all, amber while a pool
 * or a NodeClaim has an item on Now ([items], Now's list). It opens the one pool those items
 * flag, else the NodePools in Search.
 */
@Composable
private fun NodePoolsTile(m: NowSummary, items: List<AttentionItem>, modifier: Modifier, navigate: (NavKey) -> Unit) {
  val flagged = Karpenter.flagged(items)
  Tile(fraction(m.nodePoolsOk, m.nodePools), pluralStringResource(R.plurals.now_tile_node_pools, m.nodePools ?: 0), modifier, warn = flagged.isNotEmpty(), checking = LocalNowChecking.current.of(NowPart.KARPENTER)) {
    navigate(flagged.singleOrNull()?.let { ObjectKey("NodePool", null, it, Karpenter.GROUP) } ?: SearchKey(Search.withKind("", "NodePool")))
  }
}

/**
 * One number and what it counts. The label takes a second line where one does not hold it (a
 * narrow phone, a larger font); the tiles of a row take the height of the tallest. A [refused]
 * tile says its list may not be read in place of the number; one still [checking] keeps its last
 * number, without its state.
 */
@Composable
private fun Tile(value: String, label: String, modifier: Modifier, warn: Boolean = false, fail: Boolean = false, refused: Boolean = false, checking: Boolean = false, onClick: () -> Unit) {
  val much = checkedShare(checking && value != PENDING)
  CompositionLocalProvider(LocalChecked provides much) { TileFace(value, label, modifier, warn, fail, refused, onClick) }
}

@Composable
private fun TileFace(value: String, label: String, modifier: Modifier, warn: Boolean, fail: Boolean, refused: Boolean, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    shape = Corners.card,
    color = if (warn || fail) lerp(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainer, LocalChecked.current) else MaterialTheme.colorScheme.surfaceContainer,
    modifier = modifier.fillMaxHeight().heightIn(min = 64.dp),
  ) {
    // In a short window of a large screen a tile keeps low: less padding, a smaller label.
    val large = LocalPane.current.large
    val short = large && with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < SHORT_WINDOW
    Column(Modifier.padding(horizontal = if (short) 8.dp else 12.dp, vertical = if (short) 8.dp else 12.dp)) {
      val ink = checkedColor(if (fail) LookoutTheme.colors.healthFail else if (warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurface)
      // A narrow tile, or one at a large font, sets its count smaller rather than cut it; past the smallest size it ends in an ellipsis, never another number.
      if (refused) {
        Text(stringResource(R.string.now_tile_not_allowed), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      } else {
        val style = MaterialTheme.typography.number
        // The smallest is the same on screen whatever the font scale.
        val least = TILE_COUNT_LEAST / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val skeleton = rememberSkeleton()
        BasicText(value, skeleton.behind(), onTextLayout = { skeleton.lines = it }, style = style.copy(color = ink), overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * least, maxFontSize = style.fontSize))
      }
      // A short window sets the label smaller and closer, so most hold on one line; a longer one still wraps whole.
      val labelStyle = if (short) MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp) else MaterialTheme.typography.labelMedium
      Text(label, style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
  }
}

/**
 * The first failing workload, told in full on the columns of the rows under it: what is wrong
 * and when it is tried again, the error, how the last run ended, then its owner and its Logs. A
 * tap opens the workload; a tap on an error read from the log opens that log.
 */
@Composable
private fun OpenFailingRow(item: AttentionItem.FailingWorkload, log: String?, note: String?, owner: Owner?, logsOff: (NavKey) -> ActionsOff?, navigate: (NavKey) -> Unit, onSnooze: () -> Unit) {
  val pod = item.pods.first()
  val failure = remember(pod) { PodFailure.of(pod) }
  val cause = FailingWords.cause(item, failure, log)
  val logs = podLogs(pod, preferPrevious = true)
  val off = logsOff(logs)
  val soft = MaterialTheme.colorScheme.onSurfaceVariant
  Column(Modifier.rowTap { navigate(ObjectKey(item.workload.kind, item.workload.namespace, item.workload.name)) }) {
    Row(Modifier.padding(start = rowStart(nested = false), top = ROW_PAD, end = ROW_INSET), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      RowLines(Health.FAIL) {
        CheckedText(breakable(item.workload.name), fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
        // Red is under 4.5:1 on the mark of a selected row in dark: there the line takes the mark's own content color.
        val state = if (LocalRowSelected.current) LocalContentColor.current else checkedColor(MaterialTheme.colorScheme.error)
        CheckedText(FailingWords.headline(item, failure, rememberNow(RETRY_TICK)).text(), style = MaterialTheme.typography.labelLarge, color = state)
      }
      SnoozeButton(soft, onSnooze)
    }
    if (cause != null) {
      val tap = if (cause.fromLog && off == null) Modifier.clickable(onClickLabel = stringResource(R.string.now_logs)) { navigate(logs) }.heightIn(min = 48.dp) else Modifier
      UnderName(tap.padding(vertical = 4.dp)) {
        CheckedText(cause.text, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
      }
    }
    UnderName {
      CheckedText(FailingWords.facts(item, failure).text(), style = MaterialTheme.typography.bodySmall, color = soft)
      removalLine(item.removal)?.let { CheckedText(it, style = MaterialTheme.typography.bodySmall, color = soft) }
      if (note != null) CheckedText(note, style = MaterialTheme.typography.bodySmall)
      // As over an action bar, one line says why Logs is dimmed.
      if (failure.hasLog) off?.let { Text(it.reason(), style = MaterialTheme.typography.bodySmall, color = soft) }
    }
    if (owner == null && !failure.hasLog) Spacer(Modifier.height(ROW_PAD))
    else
      UnderName {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.weight(1f)) { owner?.let { OwnerLine(it, soft, navigate) } }
          if (failure.hasLog)
            TextButton(onClick = { navigate(logs) }, enabled = off == null, contentPadding = PaddingValues(start = 12.dp, end = 0.dp)) {
              Text(stringResource(R.string.now_logs))
              Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
      }
  }
}

/** Lines of the open row under its name, on the name's column, the glyph's left empty. */
@Composable
private fun UnderName(modifier: Modifier = Modifier, lines: @Composable ColumnScope.() -> Unit) {
  Row(modifier.fillMaxWidth().padding(start = rowStart(nested = false), end = ROW_INSET + ROW_CONTENT), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    GlyphRoom(14.dp)
    Column(Modifier.weight(1f), content = lines)
  }
}

/** A failing workload under the first one or in an open group: what is wrong, its error when its log was read, and Logs within reach. A tap opens the workload. */
@Composable
private fun FailingRow(item: AttentionItem.FailingWorkload, log: String?, note: String?, owner: Owner?, nested: Boolean, logsOff: (NavKey) -> ActionsOff?, navigate: (NavKey) -> Unit, onSnooze: () -> Unit) {
  val pod = item.pods.first()
  val failure = remember(pod) { PodFailure.of(pod) }
  val cause = log?.let { FailingWords.cause(item, failure, it) }
  val logs = podLogs(pod, preferPrevious = true)
  val off = logsOff(logs)
  // A row has no room for the line a card shows: the dimmed button tells why to who cannot see it.
  val why = off?.reason()
  Row(
    Modifier.flatRow(nested, end = 0.dp) { navigate(ObjectKey(item.workload.kind, item.workload.namespace, item.workload.name)) },
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    RowLines(Health.FAIL) {
      CheckedText(breakable(item.workload.name), fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
      CheckedText(
        FailingWords.line(item).text(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      removalLine(item.removal)?.let { CheckedText(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      if (note != null) CheckedText(note, style = MaterialTheme.typography.bodySmall, color = checkedColor(MaterialTheme.colorScheme.error), maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (cause != null) CheckedText(cause.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
      owner?.let { OwnerLine(it, MaterialTheme.colorScheme.onSurfaceVariant, navigate) }
    }
    if (failure.hasLog) TextButton(onClick = { navigate(logs) }, enabled = off == null, modifier = Modifier.align(Alignment.CenterVertically).semantics { why?.let { stateDescription = it } }) { Text(stringResource(R.string.now_logs)) }
    SnoozeButton(MaterialTheme.colorScheme.onSurfaceVariant, onSnooze, Modifier.align(Alignment.CenterVertically))
  }
}

/** The app of a failing workload, as the item names it: the item's owner. */
private fun NowUiState.Ready.ownerOf(item: AttentionItem): Owner? = (item as? AttentionItem.FailingWorkload)?.let { owners[it.workload] }?.takeIf { it.target != null }

/**
 * The owner of a failing workload on its item ("Argo CD app shop"), in [color], a chevron at
 * its end: a tap opens the owner straight from Now. Its own 48 dp target, apart from the tap
 * that opens the workload.
 */
@Composable
private fun OwnerLine(owner: Owner, color: Color, navigate: (NavKey) -> Unit) {
  val target = owner.target ?: return
  val name = owner.label.text()
  Row(
    Modifier.clip(Corners.inset).ownerLink(name, stringResource(R.string.owner_open, name)) { navigate(target) }.heightIn(min = 48.dp).padding(end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(name, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.weight(1f, fill = false))
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
  }
}

/** An item as a flat row: its health, what it is about, what is wrong, and Snooze. A tap opens what it is about. */
@Composable
private fun SimpleRow(health: Health, nested: Boolean, title: String, detail: String, note: String? = null, onSnooze: () -> Unit, onClick: () -> Unit) {
  if (LocalPane.current.compact) {
    CompactRow(health, nested, title, compactLine(detail, LocalRowNamespace.current), onClick)
    return
  }
  Row(Modifier.flatRow(nested, end = 0.dp, onClick = onClick), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    RowLines(health) {
      CheckedText(breakable(title), fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
      CheckedText(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
      if (note != null) CheckedText(note, style = MaterialTheme.typography.bodySmall, color = checkedColor(MaterialTheme.colorScheme.error), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    SnoozeButton(MaterialTheme.colorScheme.onSurfaceVariant, onSnooze, Modifier.align(Alignment.CenterVertically))
  }
}

/**
 * The health glyph by the first line of a flat row, then its [lines]: the two centred together
 * in the row's height, which a button at its end may set, so the text sits midway between the
 * row's hairlines.
 */
@Composable
private fun RowScope.RowLines(health: Health, lines: @Composable ColumnScope.() -> Unit) {
  Row(Modifier.weight(1f).align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    RowGlyph(health, Modifier.padding(top = 4.dp), size = 14.dp)
    Column(Modifier.weight(1f), content = lines)
  }
}

/** The room between two items of the list; a flat row that follows another takes it ([joinAbove]). */
private val ITEM_GAP = 12.dp

/** The room between two items of a list, none in a compact one, whose rows follow each other. */
private fun listGap(compact: Boolean): Dp = if (compact) 0.dp else ITEM_GAP

/** How far from the end of the list a flat row's content ends: Snooze, or the chevron, sits there. */
private val ROW_INSET = 12.dp

/** Where a flat row's content and hairlines start past [ROW_INSET], on the glyph column of the list. */
private val ROW_CONTENT = 8.dp

/** How often the open row looks at the clock for its next try, in ms: it is told in minutes. */
private const val RETRY_TICK = 10_000L

/** The room over and under the text of a flat row, between its hairlines. */
private val ROW_PAD = 12.dp
