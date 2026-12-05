package casa.nerds.lookout.ui.now

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.integrations.View
import casa.nerds.lookout.ui.integrations.ViewRow
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.ui.settings.rememberConfigImports
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

/** [sheet] says whether the cluster sheet is open: the pill opens it, and so does whoever holds it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowScreen(openTab: (TopLevel) -> Unit, navigate: (NavKey) -> Unit, sheet: Boolean, onSheet: (Boolean) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val viewModel: NowViewModel = viewModel { NowViewModel(app) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Box(Modifier.weight(1f)) {
      when (val s = state) {
        NowUiState.NoCluster ->
          Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(stringResource(R.string.now_welcome), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
              IconButton(onClick = { navigate(SettingsKey) }) { Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_title)) }
            }
            Text(stringResource(R.string.now_no_cluster), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(onClick = imports.pickKubeconfig) { Text(stringResource(R.string.settings_add_file)) }
              OutlinedButton(onClick = { imports.paste(null) }) { Text(stringResource(R.string.fleet_paste)) }
            }
            notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        NowUiState.Starting -> Unit
        is NowUiState.Ready -> {
          val pulling by viewModel.pulling.collectAsStateWithLifecycle()
          PullToRefreshBox(isRefreshing = pulling, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize()) {
            NowContent(s, openTab, navigate, onSwitch = { onSheet(true) })
          }
        }
      }
    }
  }
  if (sheet && state is NowUiState.Ready) ClusterSheet(onDismiss = { onSheet(false) }, navigate = navigate)
}

/**
 * The cluster in use without leaving Now: its views with what each shows, its settings page, then
 * the clusters to switch to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClusterSheet(onDismiss: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val views = rememberViews()
  val open: (NavKey) -> Unit = {
    onDismiss()
    navigate(it)
  }
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      selected?.let { cluster ->
        Text(cluster.context, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
        views.forEach { view -> ViewRow(view) { open(view.key) } }
        ViewRow(View(stringResource(R.string.now_cluster_settings), ClusterKey(cluster.key))) { open(ClusterKey(cluster.key)) }
      }
      Text(stringResource(R.string.now_switch), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 12.dp))
      clusters.filter { it.problem == null }.forEach { c ->
        Row(
          Modifier.fillMaxWidth().clickable {
            app.clusters.select(c)
            onDismiss()
          }.padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          RadioButton(selected = c == selected, onClick = {
            app.clusters.select(c)
            onDismiss()
          })
          Column {
            Text(c.context, style = MaterialTheme.typography.titleMedium)
            Text(c.server.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    }
  }
}

@Composable
private fun NowContent(s: NowUiState.Ready, openTab: (TopLevel) -> Unit, navigate: (NavKey) -> Unit, onSwitch: () -> Unit) {
  val now = Instant.now()
  val app = LocalContext.current.applicationContext as LookoutApplication
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }
  LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    item {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { ClusterPill(s.cluster, s.server, onSwitch) }
        IconButton(onClick = { navigate(SettingsKey) }, modifier = Modifier.padding(top = 12.dp, end = 8.dp)) {
          Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_title))
        }
      }
    }
    item {
      val items = s.items
      Text(
        when {
          items == null -> stringResource(R.string.now_checking)
          items.isEmpty() -> stringResource(R.string.now_quiet)
          else -> pluralStringResource(R.plurals.now_need_you, items.size, items.size)
        },
        style = MaterialTheme.typography.displaySmall,
        color = if (items == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
      )
      s.savedAt?.let {
        val at = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()))
        Text(stringResource(R.string.now_saved_at, at), style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(horizontal = 20.dp))
      }
      s.problem?.let { Text(stringResource(R.string.events_failed, it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp)) }
    }
    item {
      Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val m = s.summary
        Tile(fraction(m.nodesReady, m.nodes), stringResource(R.string.now_tile_machines), Modifier.weight(1f)) { openTab(TopLevel.ORBIT) }
        Tile(fraction(m.podsRunning, m.pods), stringResource(R.string.now_tile_pods), Modifier.weight(1f)) {
          navigate(SearchKey(if ((m.podsRunning ?: 0) < (m.pods ?: 0)) "is:failing " else "pod/"))
        }
        val alerts = s.summary.firingAlerts
        if (alerts != null) {
          Tile("$alerts", stringResource(R.string.now_tile_alerts), Modifier.weight(1f), warn = alerts > 0) { navigate(AlertsKey) }
        } else {
          Tile(s.summary.warningsLastHour?.toString() ?: PENDING, stringResource(R.string.now_tile_warnings), Modifier.weight(1f), warn = (s.summary.warningsLastHour ?: 0) > 0) {
            openTab(TopLevel.EVENTS)
          }
        }
      }
    }
    // One tile per integration in use, each a third of the row like the tiles above.
    val more = listOf(s.argo, s.ceph, s.etcd != null).count { it }
    if (more > 0) {
      item {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          val m = s.summary
          if (s.argo) Tile(fraction(m.appsSynced, m.apps), stringResource(R.string.now_tile_apps), Modifier.weight(1f), warn = m.appsWarn) { navigate(ArgoAppsKey) }
          if (s.ceph) {
            val label = m.cephFill?.let { stringResource(R.string.now_tile_ceph_fill, it) } ?: stringResource(R.string.now_tile_ceph)
            Tile(m.cephHealth ?: PENDING, label, Modifier.weight(1f), warn = m.cephHealth != null && m.cephHealth != "OK") {
              navigate(CephKey)
            }
          }
          s.etcd?.let { key -> Tile(m.etcdMembers?.toString() ?: PENDING, stringResource(R.string.now_tile_etcd), Modifier.weight(1f)) { navigate(key) } }
          repeat(3 - more) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
    if (pins.isNotEmpty()) {
      item {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(pins, key = { "pin-$it" }) { pin ->
            AssistChip(
              onClick = { navigate(pin) },
              leadingIcon = { Icon(painterResource(R.drawable.ic_pin_filled), contentDescription = null, modifier = Modifier.size(16.dp)) },
              label = { Text(pin.name, fontFamily = Mono, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
            )
          }
        }
      }
    }
    val firstFailing = s.core?.firstOrNull { it is AttentionItem.FailingWorkload }
    s.entries.orEmpty().forEach { entry ->
      when (entry) {
        is AttentionEntry.One ->
          item(key = entry.item.id.key) { Box(Modifier.padding(horizontal = 16.dp)) { ItemCard(entry.item, s.firstFailureLog.takeIf { entry.item == firstFailing }, now, navigate) } }
        is AttentionEntry.Group -> {
          val open = entry.key in expanded
          item(key = "group|${entry.key}") {
            Box(Modifier.padding(horizontal = 16.dp)) { GroupCard(entry, open) { expanded = if (open) expanded - entry.key else expanded + entry.key } }
          }
          // The items of an open group follow it, set in from its edge.
          if (open) {
            items(entry.items, key = { it.id.key }) { item ->
              Box(Modifier.padding(start = 32.dp, end = 16.dp)) { ItemCard(item, s.firstFailureLog.takeIf { item == firstFailing }, now, navigate) }
            }
          }
        }
      }
    }
    if (s.recent.isNotEmpty()) {
      item {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.now_last_hour), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
          TextButton(onClick = { openTab(TopLevel.EVENTS) }) { Text(stringResource(R.string.now_all_events)) }
        }
      }
      items(s.recent, key = { "recent-" + it.key }) { row ->
        Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(ago(row.lastSeen, now), style = MaterialTheme.typography.labelMedium, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(top = 2.dp))
          Text(
            "${row.reason} · ${row.objectName.orEmpty()}",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/** Shown in a tile until its call answers. */
private const val PENDING = "–"

private fun fraction(part: Int?, whole: Int?) = if (part == null || whole == null) PENDING else "$part/$whole"

@Composable
private fun ItemCard(item: AttentionItem, log: String?, now: Instant, navigate: (NavKey) -> Unit) {
  val health = if (item.severity == Severity.FAIL) Health.FAIL else Health.WARN
  when (item) {
    is AttentionItem.FailingWorkload -> FailingCard(item, log, navigate)
    is AttentionItem.FailingCronJob -> {
      val last = item.lastFailure?.let { runCatching { Instant.parse(it) }.getOrNull() }
      SimpleCard(health, item.name, pluralStringResource(R.plurals.now_cronjob_detail, item.failedRuns, item.failedRuns, item.reason, agoPhrase(last, now), item.namespace)) {
        navigate(ObjectKey("CronJob", item.namespace, item.name))
      }
    }
    is AttentionItem.NodeNotReady ->
      SimpleCard(health, item.node.metadata.name, stringResource(R.string.now_node_not_ready), machine = true) { navigate(ObjectKey("Node", null, item.node.metadata.name)) }
    is AttentionItem.GitOpsApp -> SimpleCard(health, item.name, stringResource(R.string.now_argo_detail, item.health, item.sync)) { navigate(ArgoAppKey(item.namespace, item.name)) }
    is AttentionItem.Storage -> SimpleCard(health, "Ceph ${item.health}", item.message ?: "") { navigate(CephKey) }
    is AttentionItem.Certificate ->
      SimpleCard(health, item.name, stringResource(R.string.now_certificate_detail, item.namespace, item.message)) {
        navigate(ObjectKey("Certificate", item.namespace, item.name, IntegrationPages.CERT_MANAGER))
      }
    is AttentionItem.Database ->
      SimpleCard(health, item.name, stringResource(R.string.now_database_detail, item.namespace, item.message)) {
        navigate(ObjectKey("Cluster", item.namespace, item.name, IntegrationPages.CNPG))
      }
    is AttentionItem.Unschedulable ->
      SimpleCard(health, item.workload.name, "${item.workload.kind} · ${item.workload.namespace} · ${item.message ?: "Unschedulable"}") {
        navigate(ObjectKey(item.workload.kind, item.workload.namespace, item.workload.name))
      }
  }
}

/** What the items of [group] have in common, as the title of its card. */
@Composable
private fun groupTitle(group: AttentionEntry.Group): String {
  val n = group.items.size
  return when (group.reasonClass) {
    ReasonClass.FAILING ->
      when (group.trouble) {
        Reason.IMAGE -> stringResource(R.string.now_group_image, n)
        Reason.CONFIG -> stringResource(R.string.now_group_config, n)
        else -> stringResource(R.string.now_group_crash, n)
      }
    ReasonClass.FAILED_RUNS -> stringResource(R.string.now_group_cronjobs, n)
    ReasonClass.UNSCHEDULABLE -> stringResource(R.string.now_group_unschedulable, n)
    ReasonClass.NOT_READY -> stringResource(R.string.now_group_nodes, n)
    ReasonClass.GITOPS -> stringResource(R.string.now_group_apps, n, group.trouble)
    ReasonClass.CERTIFICATE -> stringResource(if (group.trouble == Reason.FAILING) R.string.now_group_certificates_failing else R.string.now_group_certificates_expiring, n)
    ReasonClass.DATABASE -> stringResource(if (group.trouble == Reason.FAILING) R.string.now_group_databases_failing else R.string.now_group_databases_degraded, n)
    else -> stringResource(R.string.now_group_other, n, group.trouble)
  }
}

/** Similar items as one card: what they share, where they are, and a tap to show each of them. */
@Composable
private fun GroupCard(group: AttentionEntry.Group, open: Boolean, onToggle: () -> Unit) {
  val failing = group.reasonClass == ReasonClass.FAILING
  val content = if (failing) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
  val namespaces = group.namespaces
  val where =
    if (namespaces.isEmpty()) group.items.joinToString(limit = SHOWN_IN_GROUP) { it.id.name }
    else stringResource(R.string.now_group_in, namespaces.joinToString(limit = SHOWN_IN_GROUP))
  val state = stringResource(if (open) R.string.now_group_open else R.string.now_group_closed)
  Surface(
    onClick = onToggle,
    shape = RoundedCornerShape(24.dp),
    color = if (failing) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth().semantics { stateDescription = state },
  ) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      HealthGlyph(if (group.severity == Severity.FAIL) Health.FAIL else Health.WARN, Modifier.padding(top = 4.dp), size = 14.dp)
      Column(Modifier.weight(1f)) {
        Text(groupTitle(group), style = MaterialTheme.typography.titleMedium, color = content)
        Text(where, style = MaterialTheme.typography.bodySmall, color = if (failing) content else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = content, modifier = Modifier.align(Alignment.CenterVertically).rotate(if (open) 270f else 90f))
    }
  }
}

/** A group card names this many namespaces or objects, then counts the rest. */
private const val SHOWN_IN_GROUP = 3

@Composable
private fun ClusterPill(name: String, server: String?, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.padding(start = 16.dp, top = 12.dp),
  ) {
    Row(Modifier.padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Surface(shape = RoundedCornerShape(50), color = LookoutTheme.colors.machineContainer, modifier = Modifier.size(36.dp)) {
        Box(contentAlignment = Alignment.Center) {
          Icon(painterResource(R.drawable.ic_fleet), contentDescription = null, tint = LookoutTheme.colors.onMachineContainer, modifier = Modifier.size(18.dp))
        }
      }
      Column {
        Text(name, style = MaterialTheme.typography.titleSmall)
        if (server != null) Text(server.removePrefix("https://"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier, warn: Boolean = false, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(16.dp),
    color = if (warn) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
    modifier = modifier.heightIn(min = 64.dp),
  ) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
      Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFamily = casa.nerds.lookout.ui.theme.SpaceGrotesk), color = if (warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
private fun FailingCard(item: AttentionItem.FailingWorkload, log: String?, navigate: (NavKey) -> Unit) {
  val pod = item.pods.first()
  Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Surface(onClick = { navigate(ObjectKey(item.workload.kind, item.workload.namespace, item.workload.name)) }, color = MaterialTheme.colorScheme.errorContainer) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          HealthGlyph(Health.FAIL, Modifier.padding(top = 4.dp), size = 14.dp)
          Column {
            Text(item.workload.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(
              pluralStringResource(R.plurals.now_failing_detail, item.restarts, item.reason, item.restarts, item.workload.kind, item.workload.namespace),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
          }
        }
      }
      if (log != null) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
          Text(log, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 3, modifier = Modifier.padding(10.dp))
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = { navigate(LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name, previous = pod.restarts > 0)) },
          colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        ) {
          Text(stringResource(R.string.now_logs))
        }
        OutlinedButton(onClick = { navigate(ObjectKey(item.workload.kind, item.workload.namespace, item.workload.name)) }) {
          Text(stringResource(R.string.now_open), color = MaterialTheme.colorScheme.onErrorContainer)
        }
      }
    }
  }
}

@Composable
private fun SimpleCard(health: Health, title: String, detail: String, machine: Boolean = false, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      HealthGlyph(health, Modifier.padding(top = 4.dp), size = 14.dp)
      Column {
        Text(title, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = if (machine) LookoutTheme.colors.onMachineContainer else MaterialTheme.colorScheme.onSurface)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
      }
    }
  }
}
