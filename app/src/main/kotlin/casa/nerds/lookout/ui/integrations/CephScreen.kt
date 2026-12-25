package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.ModuleRead
import casa.nerds.lookout.integrations.RookCephModule
import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Ceph
import casa.nerds.lookout.integrations.CephCheck
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.CephMetrics
import casa.nerds.lookout.integrations.CephOsd
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.objects.ObjectScreen
import casa.nerds.lookout.ui.objects.rowList
import casa.nerds.lookout.integrations.CephPoolKind
import casa.nerds.lookout.integrations.CephPoolRow
import casa.nerds.lookout.integrations.CephPools
import casa.nerds.lookout.integrations.CephReads
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.machines.Note
import casa.nerds.lookout.ui.machines.StateLine
import casa.nerds.lookout.ui.machines.loaded
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.UnreadLine
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.Scope

/** Past this many OSDs, the ones without trouble wait behind a row. */
private const val OSD_FOLD = 12

private const val HEALTH_OK = "HEALTH_OK"
private const val HEALTH_ERR = "HEALTH_ERR"

/** What the metrics say of one cluster, with the answer of the store it was worked out from. */
internal class CephDerived(val from: List<Series>, val metrics: CephMetrics?)

/** The metrics of the cluster in [namespace] out of [series], worked out off the main thread; null until that is done for the latest answer. */
@Composable
internal fun rememberCephMetrics(series: CephSeries, namespace: String, alone: Boolean): CephDerived? {
  val answer = series.state.value
  val derived by produceState<CephDerived?>(null, answer, namespace, alone) { value = answer?.let { withContext(Dispatchers.Default) { CephDerived(it, CephMetrics.of(it, namespace, alone)) } } }
  return derived?.takeIf { it.from === answer }
}

/** The CephClusters as Now reads them: Now and the pages of Ceph share one read. */
internal val ClusterData.cephRead: Resource<ModuleRead>
  get() = moduleTrouble.getValue(IntegrationKind.ROOK_CEPH)

/**
 * The Ceph view: the page of a CephCluster of the cluster in use, the one that needs a look
 * first. With several, chips under its header choose another. Without one, a line says so.
 */
@Composable
fun CephScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val clusters = cluster?.let { app.data(it).cephRead }
  val read = loaded(clusters).value
  val all = read?.of(RookCephModule)
  val ordered = remember(all) { all?.let(Ceph::byTrouble) }
  var chosen by rememberSaveable { mutableStateOf<String?>(null) }
  val shown = ordered?.let { list -> list.firstOrNull { it.metadata.namespace == chosen } ?: list.firstOrNull() }
  if (ordered == null || shown == null || !integrationOn(IntegrationKind.ROOK_CEPH)) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
      ScreenHeader(stringResource(R.string.ceph_title), stringResource(R.string.ceph_subtitle), onBack)
      WhenOn(IntegrationKind.ROOK_CEPH) {
        // In a list, so the pull that reads again still works.
        LoadContent(clusters, navigate) { LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) { item { EmptyNote(stringResource(R.string.ceph_no_cluster)) } } }
      }
    }
    return
  }
  // Each cluster has its own page, with its own reads and scroll position.
  key(shown.metadata.namespace, shown.metadata.name) {
    ObjectScreen(
      ObjectKey("CephCluster", shown.metadata.namespace, shown.metadata.name, Ceph.GROUP),
      onBack = onBack,
      navigate = navigate,
      openTab = openTab,
      above = {
        UnreadLine(read)
        if (ordered.size > 1) ClusterChips(ordered, shown) { chosen = it }
      },
    )
  }
}

/** One chip per CephCluster, named by its namespace, with a glyph on the ones that are not healthy. */
@Composable
private fun ClusterChips(clusters: List<CephCluster>, shown: CephCluster?, onChoose: (String) -> Unit) {
  Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    clusters.forEach { c ->
      val health = c.status.ceph.health
      FilterChip(
        selected = c === shown,
        onClick = { onChoose(c.metadata.namespace) },
        label = { Text(c.metadata.namespace) },
        leadingIcon = if (health == null || health == HEALTH_OK) null else ({ HealthGlyph(healthOf(health), size = 10.dp) }),
      )
    }
  }
}

/** What Ceph gives the page of a CephCluster: its Overview, and a shell in Rook's toolbox, where what a check asks for is run. */
@Composable
internal fun cephClusterPart(c: CephCluster, navigate: (NavKey) -> Unit): DesignedPart {
  val namespace = c.metadata.namespace
  val tools = loaded(rememberRead("ceph-tools|$namespace") { CephReads.tools(kube(), namespace) }).value
  return DesignedPart(cephClusterOverview(c, tools?.isEmpty() == true, navigate), shell = tools?.takeIf { it.isNotEmpty() }?.let { PartShell(stringResource(R.string.ceph_shell), it) })
}

/**
 * The Overview of a CephCluster's page, above the sections every object has: its version and
 * health, the checks Ceph reports, its capacity, its placement groups and recovery as the
 * metrics store tells them, its OSDs, and its pools, filesystems and object stores. Each part
 * has its own read and its own line of state. Under the checks, a line says when the cluster has
 * [noTools] to run commands in.
 */
@Composable
private fun cephClusterOverview(c: CephCluster, noTools: Boolean, navigate: (NavKey) -> Unit): DesignedOverview {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val namespace = c.metadata.namespace
  val poolsRead = rememberRead("ceph-pools|$namespace") { CephReads.pools(kube(), ::versionOf, namespace) }
  val partsRead = rememberRead("ceph-osds|$namespace") { CephReads.osdParts(kube(), namespace) }
  val pools = loaded(poolsRead)
  val parts = loaded(partsRead)
  val clusters = cluster?.let { loaded(app.data(it).cephRead).value?.of(RookCephModule) }
  val nodes = cluster?.let { loaded(app.data(it).nodes).value }
  val series = rememberCephSeries()
  val derived = rememberCephMetrics(series, namespace, alone = clusters?.size == 1)
  val osds by
    produceState<List<CephOsd>?>(null, parts.value, nodes, derived) {
      val of = parts.value
      value =
        if (of == null) null
        else withContext(Dispatchers.Default) { Ceph.osds(of.pods, of.deployments, nodes.orEmpty().filterNot { it.isReady }.map { it.metadata.name }.toSet(), derived?.metrics?.osds.orEmpty()) }
    }
  val checks = remember(c) { Ceph.checks(c.status.ceph.details) }
  val unfolded = rememberSaveable { mutableStateOf(false) }
  val status = c.status
  val capacity = status.ceph.capacity
  val now = rememberNow()
  val unchecked = Ceph.uncheckedSince(c, now)
  return DesignedOverview(
    items = {
      item(key = "ceph-identity") {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Selectable(Modifier.weight(1f)) {
              Text(listOfNotNull(c.metadata.name.takeIf { it != namespace }, namespace, status.version?.version?.let { "v$it" }).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
            }
            status.ceph.health?.takeIf { it != HEALTH_OK }?.let { StatusPill(it, healthOf(it)) }
          }
          // The operator's phase and message, never amber text: the first text color when it explains a pill that is not OK, else the second, as an under-way line.
          val stateColor = if (status.ceph.health?.let { it != HEALTH_OK } == true) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
          Ceph.failure(status)?.let { Selectable { Text(stringResource(R.string.ceph_not_configured, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) } }
          Ceph.state(status)?.let { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = stateColor) } }
          unchecked?.let { Text(stringResource(R.string.now_ceph_unchecked, agoPhrase(Instant.parse(it), now)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
        }
      }
      rowList("ceph-checks", checks) { (code, check) -> CheckRow(code, check) }
      if (noTools && checks.isNotEmpty()) item(key = "ceph-tools-none") { Note(stringResource(R.string.ceph_tools_none), Modifier.padding(horizontal = 4.dp)) }
      if (capacity.bytesTotal > 0) {
        item(key = "ceph-capacity") {
          Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Selectable {
              Text(
                stringResource(R.string.ceph_capacity, bytes(capacity.bytesUsed.toDouble()), bytes(capacity.bytesTotal.toDouble()), bytes(capacity.bytesAvailable.toDouble())),
                style = MaterialTheme.typography.bodyMedium,
              )
            }
            ProgressBar({ capacity.bytesUsed.toFloat() / capacity.bytesTotal }, warnFrom = USAGE_WARN)
          }
        }
      }

      item(key = "ceph-pgs-title") { CephSection(stringResource(R.string.ceph_pgs)) }
      item(key = "ceph-pgs") { PgSection(series, derived, clusterFixes(navigate, series.retry)) }

      val listed = osds
      item(key = "ceph-osds-title") { CephSection(stringResource(R.string.ceph_osds), listed?.takeIf { it.isNotEmpty() }?.let { all -> stringResource(R.string.ceph_osd_count, all.count { !it.down }, all.size) }, warn = listed?.any { it.down } == true) }
      when {
        parts.value == null -> item(key = "ceph-osds-state") { StateLine(parts, stringResource(R.string.ceph_osds_reading), fixes = clusterFixes(navigate, rememberPull(partsRead))) }
        listed == null -> Unit
        listed.isEmpty() -> item(key = "ceph-osds-none") { EmptyNote(stringResource(R.string.ceph_osds_none)) }
        else -> {
          val fold = listed.size > OSD_FOLD
          val fine = listed.count { !it.needsLook }
          val open = unfolded.value
          val rows = if (fold && !open) listed.filter { it.needsLook } else listed
          rowList("ceph-osd", rows) { o -> OsdRow(o, namespace, navigate) }
          if (fold && fine > 0) {
            item(key = "ceph-osds-fold") {
              Column {
                if (rows.isNotEmpty()) Hairline()
                FoldRow(pluralStringResource(R.plurals.ceph_osds_fine, fine, fine), open) { unfolded.value = !open }
              }
            }
          }
        }
      }

      val rows = pools.value
      when {
        rows == null -> {
          item(key = "ceph-pools-title") { CephSection(stringResource(R.string.ceph_pools)) }
          item(key = "ceph-pools-state") { StateLine(pools, stringResource(R.string.ceph_pools_reading), fixes = clusterFixes(navigate, rememberPull(poolsRead))) }
        }
        rows.isEmpty() -> {
          item(key = "ceph-pools-title") { CephSection(stringResource(R.string.ceph_pools)) }
          item(key = "ceph-pools-none") { EmptyNote(stringResource(R.string.ceph_pools_none)) }
        }
        else ->
          CephPoolKind.entries.forEach { kind ->
            val ofKind = rows.filter { it.kind == kind }
            if (ofKind.isEmpty()) return@forEach
            item(key = "ceph-title-$kind") {
              CephSection(
                stringResource(
                  when (kind) {
                    CephPoolKind.BLOCK -> R.string.ceph_pools
                    CephPoolKind.FILESYSTEM -> R.string.ceph_filesystems
                    CephPoolKind.OBJECT_STORE -> R.string.ceph_object_stores
                  }
                )
              )
            }
            rowList("ceph-$kind", ofKind) { p -> PoolRow(p, derived?.metrics) { navigate(ObjectKey(kind.kind, namespace, p.name, Ceph.GROUP)) } }
          }
      }
    },
  )
}

/** One health check as Ceph words it, with its code: data to read, nothing to open. */
@Composable
private fun CheckRow(code: String, check: CephCheck) {
  Selectable {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      HealthGlyph(if (check.severity == HEALTH_ERR) Health.FAIL else Health.WARN)
      Column {
        Text(check.message, style = MaterialTheme.typography.bodyMedium)
        Text(code, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

/** The placement groups and the recovery the metrics report, or the one line that says why there is none to show. */
@Composable
private fun PgSection(series: CephSeries, derived: CephDerived?, fixes: Map<Fix, () -> Unit>) {
  val store = series.store
  Column(Modifier.padding(horizontal = if (derived?.metrics?.pgs == null) 4.dp else 0.dp)) {
    when {
      store == null -> Note(stringResource(R.string.ceph_pgs_no_store))
      series.state.value == null -> StateLine(series.state, stringResource(R.string.ceph_metrics_reading, store.kind.title), fixes = fixes)
      derived == null -> Unit
      derived.metrics?.pgs == null -> Note(stringResource(R.string.ceph_pgs_no_series, store.kind.title))
      else -> {
        PgLines(derived.metrics.pgs)
        derived.metrics.recovery?.takeIf { !it.idle }?.let { r ->
          Selectable(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
            Column {
              if (r.objectsPerSecond > 0 || r.bytesPerSecond > 0) {
                Text(stringResource(R.string.ceph_recovering, "%.0f".format(Locale.ROOT, r.objectsPerSecond), bytes(r.bytesPerSecond)), style = MaterialTheme.typography.bodyMedium)
              }
              if (r.degraded + r.misplaced + r.unfound > 0) {
                Text(stringResource(R.string.ceph_recovery_objects, r.degraded, r.misplaced, r.unfound), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
        series.state.error?.let { e ->
          NoticeView(e.toNotice(Scope.SECTION, txt(R.string.metrics_not_read)).stale(Instant.ofEpochMilli(series.state.fetchedAt)), Modifier.padding(horizontal = 4.dp), fixes, rememberNow())
        }
      }
    }
  }
}

/** The glyph of an OSD's row: red when it is down, amber when it is out, nearly full or has another reason, else the green check. */
internal fun osdHealth(o: CephOsd): Health = if (o.down) Health.FAIL else if (o.needsLook) Health.WARN else Health.OK

/** An OSD: its machine and device class next to its name, and under it why it is down, or how full it is. */
@Composable
private fun OsdRow(o: CephOsd, namespace: String, navigate: (NavKey) -> Unit) {
  val target = o.opens(namespace)?.let { ObjectKey(it.kind, it.namespace, it.name) }
  CephRow(
    name = o.name,
    note = listOfNotNull(o.node, o.deviceClass).joinToString(" · ").ifEmpty { null },
    detail = listOfNotNull(o.why?.text(), o.fill?.let { stringResource(R.string.ceph_osd_full, (it * 100).toInt()) }).joinToString(" · ").ifEmpty { null },
    bad = o.down,
    health = osdHealth(o),
    onClick = target?.let { { navigate(it) } },
  )
}

/** A block pool, filesystem or object store: its layout and what it stores, and its phase only when that is not a settled one. */
@Composable
private fun PoolRow(p: CephPoolRow, metrics: CephMetrics?, onClick: () -> Unit) {
  val stored = metrics?.pools?.filter { CephPools.holds(p, it.name) }?.mapNotNull { it.stored }?.takeIf { it.isNotEmpty() }?.sum()
  CephRow(
    name = p.name,
    detail = listOfNotNull(p.summary?.text(), stored?.let { stringResource(R.string.ceph_stored, bytes(it)) }).joinToString(" · ").ifEmpty { null },
    pill = p.phase?.takeIf { p.troubled }?.let { it to healthOf(it) },
    onClick = onClick,
  )
}

/** The row that shows or folds the rows it counts. */
@Composable
private fun FoldRow(label: String, unfolded: Boolean, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.inset, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      // The room of a row's glyph, so the label starts where the names of the rows start.
      GlyphRoom()
      Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp).rotate(if (unfolded) 270f else 90f))
    }
  }
}
