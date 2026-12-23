package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.RookCephModule
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.CephPoolKind
import casa.nerds.lookout.integrations.CephPoolUsage
import casa.nerds.lookout.integrations.CephPools
import casa.nerds.lookout.integrations.CephReads
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.machines.Note
import casa.nerds.lookout.ui.machines.StateLine
import casa.nerds.lookout.ui.machines.loaded
import casa.nerds.lookout.ui.objects.rowList
import casa.nerds.lookout.ui.theme.Mono
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val STORAGE_GROUP = "storage.k8s.io"

/**
 * The Overview of the page of a CephBlockPool, a CephFilesystem or a CephObjectStore, above its
 * spec and the sections every object has: what its Ceph pools hold when a metrics store tells,
 * and the StorageClasses that provision from it. Each part has its own read and its own line of
 * state.
 */
@Composable
internal fun cephPoolOverview(pool: DesignedObject.CephPool, navigate: (NavKey) -> Unit): DesignedOverview {
  val kind = pool.kind
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters = app.clusters.selected.collectAsStateWithLifecycle().value?.let { loaded(app.data(it).cephRead).value?.of(RookCephModule) }
  val series = rememberCephSeries()
  val derived = rememberCephMetrics(series, pool.row.namespace, alone = clusters?.size == 1)
  val classesRead = rememberRead("ceph-storage-classes") { CephReads.storageClasses(kube()) }
  val classes = loaded(classesRead)
  val users by produceState<List<String>?>(null, classes.value, pool.obj) { value = classes.value?.let { withContext(Dispatchers.Default) { CephPools.storageClasses(kind, pool.obj, it) } } }
  return DesignedOverview(
    items = {
      item(key = "ceph-usage-title") { CephSection(stringResource(R.string.ceph_pool_usage)) }
      val store = series.store
      val held = derived?.metrics?.pools?.filter { CephPools.holds(pool.row, it.name) }
      when {
        store == null -> item(key = "ceph-usage-none") { Note(stringResource(R.string.ceph_pool_no_store), Modifier.padding(horizontal = 4.dp)) }
        series.state.value == null -> item(key = "ceph-usage-state") { Column(Modifier.padding(horizontal = 4.dp)) { StateLine(series.state, stringResource(R.string.ceph_metrics_reading, store.kind.title), fixes = clusterFixes(navigate, series.retry)) } }
        derived == null -> Unit
        held.isNullOrEmpty() -> item(key = "ceph-usage-empty") { Note(stringResource(R.string.ceph_pool_no_series, store.kind.title), Modifier.padding(horizontal = 4.dp)) }
        else -> rowList("ceph-usage", held) { u -> UsageRow(u, named = kind != CephPoolKind.BLOCK) }
      }

      item(key = "ceph-classes-title") { CephSection(stringResource(R.string.ceph_pool_classes)) }
      val names = users
      when {
        classes.value == null -> item(key = "ceph-classes-state") { Column(Modifier.padding(horizontal = 4.dp)) { StateLine(classes, stringResource(R.string.ceph_pool_classes_reading), fixes = clusterFixes(navigate, rememberPull(classesRead))) } }
        names == null -> Unit
        names.isEmpty() -> item(key = "ceph-classes-none") { EmptyNote(stringResource(R.string.ceph_pool_classes_none)) }
        else -> rowList("ceph-class", names) { name -> CephRow(name = name, onClick = { navigate(ObjectKey("StorageClass", null, name, STORAGE_GROUP)) }) }
      }
    },
  )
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
