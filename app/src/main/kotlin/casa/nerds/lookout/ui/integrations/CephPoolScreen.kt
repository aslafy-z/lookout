package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Ceph
import casa.nerds.lookout.integrations.CephCondition
import casa.nerds.lookout.integrations.CephPoolKind
import casa.nerds.lookout.integrations.CephPoolPage
import casa.nerds.lookout.integrations.CephPoolRow
import casa.nerds.lookout.integrations.CephPoolUsage
import casa.nerds.lookout.integrations.CephPools
import casa.nerds.lookout.integrations.CephReads
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.navigation.CephClusterKey
import casa.nerds.lookout.navigation.CephPoolKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.machines.Note
import casa.nerds.lookout.ui.machines.StateLine
import casa.nerds.lookout.ui.machines.loaded
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.ui.objects.LinkChip
import casa.nerds.lookout.ui.theme.Mono
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private const val STORAGE_GROUP = "storage.k8s.io"

/** What one read of a pool object gives the page: its spec and status in rows, and its line of the Ceph screen. */
private class PoolView(val page: CephPoolPage, val row: CephPoolRow)

/**
 * The page of a CephBlockPool, a CephFilesystem or a CephObjectStore: what Rook says is wrong
 * with it, its spec, what its Ceph pools hold when a metrics store tells, the StorageClasses
 * that provision from it, and its conditions. Each part has its own read and its own line of
 * state.
 */
@Composable
fun CephPoolScreen(key: CephPoolKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val kind = CephPoolKind.of(key.kind)
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.name, key.kind + " · " + key.namespace, onBack, titleIsData = true, subtitleIsData = true)
    WhenOn(IntegrationKind.ROOK_CEPH) {
      if (kind == null) {
        Note(stringResource(R.string.ceph_pool_unknown_kind, key.kind), Modifier.padding(16.dp))
        return@WhenOn
      }
      LoadContent(rememberRead("ceph-pool|${key.kind}|${key.namespace}|${key.name}") { CephReads.pool(kube(), KnownVersions.needed(kind.kind, versionOf(Ceph.GROUP, kind.kind)), kind, key.namespace, key.name) }) { obj ->
        val view by produceState<PoolView?>(null, obj) { value = withContext(Dispatchers.Default) { PoolView(CephPools.page(kind, obj), CephPools.row(kind, obj)) } }
        view?.let { PoolContent(key, kind, obj, it, navigate) }
      }
    }
  }
}

@Composable
private fun PoolContent(key: CephPoolKey, kind: CephPoolKind, obj: JsonObject, view: PoolView, navigate: (NavKey) -> Unit) {
  val page = view.page
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters = app.clusters.selected.collectAsStateWithLifecycle().value?.let { loaded(app.data(it).cephClusters).value }
  val series = rememberCephSeries()
  val derived = rememberCephMetrics(series, key.namespace, alone = clusters?.size == 1)
  val classes = loaded(rememberRead("ceph-storage-classes") { CephReads.storageClasses(kube()) })
  val users by produceState<List<String>?>(null, classes.value, obj) { value = classes.value?.let { withContext(Dispatchers.Default) { CephPools.storageClasses(kind, obj, it) } } }
  val bottom = 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottom)) {
    if (page.troubled) {
      item(key = "state") {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          page.phase?.let { StatusPill(it, healthOf(it)) }
          page.problem?.let { Selectable { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
        }
      }
    }
    item(key = "links") { Row(Modifier.padding(horizontal = 4.dp)) { LinkChip(Link(txt(R.string.ceph_pool_cluster), key.namespace, CephClusterKey(key.namespace))) { navigate(CephClusterKey(key.namespace)) } } }
    if (page.rows.isNotEmpty()) {
      item(key = "spec") {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          page.rows.forEach { (label, value) ->
            Column {
              Text(label.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Selectable { Text(value.text(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
            }
          }
        }
      }
    }

    item(key = "usage-title") { CephSection(stringResource(R.string.ceph_pool_usage)) }
    val store = series.store
    val held = derived?.metrics?.pools?.filter { CephPools.holds(view.row, it.name) }
    when {
      store == null -> item(key = "usage-none") { Note(stringResource(R.string.ceph_pool_no_store), Modifier.padding(horizontal = 4.dp)) }
      series.state.value == null -> item(key = "usage-state") { Column(Modifier.padding(horizontal = 4.dp)) { StateLine(series.state, stringResource(R.string.ceph_metrics_reading, store.kind.title)) } }
      derived == null -> Unit
      held.isNullOrEmpty() -> item(key = "usage-empty") { Note(stringResource(R.string.ceph_pool_no_series, store.kind.title), Modifier.padding(horizontal = 4.dp)) }
      else ->
        itemsIndexed(held, key = { _, u -> "usage-" + u.name }) { i, u ->
          Column {
            if (i > 0) Hairline()
            UsageRow(u, named = kind != CephPoolKind.BLOCK)
          }
        }
    }

    item(key = "classes-title") { CephSection(stringResource(R.string.ceph_pool_classes)) }
    val names = users
    when {
      classes.value == null -> item(key = "classes-state") { Column(Modifier.padding(horizontal = 4.dp)) { StateLine(classes, stringResource(R.string.ceph_pool_classes_reading)) } }
      names == null -> Unit
      names.isEmpty() -> item(key = "classes-none") { Note(stringResource(R.string.ceph_pool_classes_none), Modifier.padding(horizontal = 4.dp)) }
      else ->
        itemsIndexed(names, key = { _, name -> "class-$name" }) { i, name ->
          Column {
            if (i > 0) Hairline()
            CephRow(name = name, onClick = { navigate(ObjectKey("StorageClass", null, name, STORAGE_GROUP)) })
          }
        }
    }

    if (page.conditions.isNotEmpty()) {
      item(key = "conditions-title") { CephSection(stringResource(R.string.object_conditions)) }
      itemsIndexed(page.conditions, key = { i, _ -> "condition-$i" }) { i, c ->
        Column {
          if (i > 0) Hairline()
          ConditionRow(c)
        }
      }
    }
  }
}

/** What one Ceph pool holds: bytes stored and free, how full it is, its objects, and its placement groups when some are not active and clean. */
@Composable
private fun UsageRow(u: CephPoolUsage, named: Boolean) {
  Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Selectable(Modifier.padding(horizontal = 4.dp)) {
      Column {
        if (named) Text(u.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
        val parts =
          listOfNotNull(
            if (u.stored != null && u.maxAvailable != null) stringResource(R.string.ceph_pool_usage_line, bytes(u.stored), bytes(u.maxAvailable)) else u.stored?.let { stringResource(R.string.ceph_stored, bytes(it)) },
            u.fill?.let { stringResource(R.string.ceph_pool_fill, (it * 100).roundToInt()) },
            u.objects?.toInt()?.let { pluralStringResource(R.plurals.ceph_objects, it, it) },
          )
        Text(parts.joinToString(" · "), style = if (named) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium, color = if (named) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
      }
    }
    u.fill?.let { fill -> ProgressBar({ fill.toFloat() }, Modifier.padding(horizontal = 4.dp), warnFrom = USAGE_WARN) }
    u.pgs?.takeIf { it.states.isNotEmpty() }?.let { PgLines(it) }
  }
}

/** A condition as Rook wrote it: its type and status, then its reason and message. */
@Composable
private fun ConditionRow(c: CephCondition) {
  Selectable {
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(c.type, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(c.status, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      listOfNotNull(c.reason, c.message).joinToString(": ").takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}
