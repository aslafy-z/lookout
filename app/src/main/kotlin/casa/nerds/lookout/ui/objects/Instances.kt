package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.CustomKind
import casa.nerds.lookout.kube.CustomKinds
import casa.nerds.lookout.kube.Instance
import casa.nerds.lookout.kube.InstanceHealth
import casa.nerds.lookout.kube.InstanceList
import casa.nerds.lookout.navigation.KindKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.machines.Note
import casa.nerds.lookout.ui.machines.rememberClusterData
import java.time.Instant

/**
 * The Instances tab of the page of a CustomResourceDefinition defining [kind]; null on any other
 * page. Its count comes from the list once read, else from a list of one read while the page
 * shows; the list itself is read once the tab shows.
 */
@Composable
internal fun rememberInstancesTab(kind: CustomKind?, navigate: (NavKey) -> Unit): ObjectsTab? {
  val data = rememberClusterData()
  if (kind == null || data == null) return null
  val type = remember(kind, data) { kind.listed(data.catalog.last.value.value) }
  val list = remember(data, type) { type?.let(data::instances) }
  val held = list?.last?.collectAsStateWithLifecycle()?.value?.value
  val count =
    when {
      held != null -> held.total
      type != null -> remember(data, type) { data.instanceCount(type) }.collectOnPage().value.value
      else -> null
    }
  return ObjectsTab(
    label = count?.let { stringResource(R.string.object_instances, it) } ?: stringResource(R.string.object_instances_unknown),
    enabled = PageTab.enabled(count),
    refresh = { list?.refresh(Priority.USER) },
  ) {
    Instances(kind.kind, kind.group, list, kind.unserved, kind.webhook, navigate)
  }
}

/**
 * Every object of [kind] in [group], read by [read] (null when the cluster serves the kind at no
 * version, which [unserved] says): worst first, the namespace on each row only when they are in
 * several, each row opening its object. A list that fails while every list goes through a
 * conversion [webhook] says so: a webhook that does not answer fails every list of its kind.
 */
@Composable
internal fun Instances(kind: String, group: String, read: Resource<InstanceList>?, unserved: Txt?, webhook: String?, navigate: (NavKey) -> Unit) {
  val loaded: Loaded<InstanceList> = read?.collectOnPage()?.value ?: Loaded()
  val list = loaded.value
  val retry = { read?.refresh(Priority.USER); Unit }
  val summary = remember(list) { list?.let(CustomKinds::summary) }
  val glyphs = remember(list) { list?.rows?.any { it.health != null } == true }
  LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp)) {
    when {
      read == null || unserved != null -> item(key = "unserved") { EmptyNote((unserved ?: txt(R.string.instances_unknown_kind, kind)).text()) }
      list == null ->
        item(key = "state") {
          val error = loaded.error
          if (error == null) Reading(stringResource(R.string.instances_reading, kind))
          else
            Column {
              if (webhook != null && (error.kind == FailureKind.SERVER || error.kind == FailureKind.OTHER)) Note(stringResource(R.string.instances_webhook, kind, webhook), Modifier.padding(bottom = 8.dp))
              ReadFailed(error, onRetry = retry)
            }
        }
      else -> {
        loaded.error?.let { error -> item(key = "stale") { StaleStrip(error.toNotice().stale(Instant.ofEpochMilli(loaded.fetchedAt)), clusterFixes(navigate, retry)) } }
        summary?.let { line -> item(key = "summary") { Text(line.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)) } }
        if (list.rows.isEmpty()) item(key = "none") { EmptyNote(stringResource(R.string.instances_none, kind)) }
        val shared = list.sharedNamespace
        itemsIndexed(list.rows, key = { _, i -> "${i.namespace}/${i.name}" }) { index, i ->
          Column(Modifier.fillMaxWidth()) {
            if (index > 0) Hairline()
            InstanceRow(i, glyphs, showNamespace = shared == null) { navigate(ObjectKey(kind, i.namespace, i.name, group)) }
          }
        }
        CustomKinds.capped(list)?.let { line -> item(key = "capped") { Note(line.text(), Modifier.padding(top = 8.dp)) } }
      }
    }
  }
}

/** One object of a kind's list: its glyph when the list tells health, its name, its namespace when [showNamespace], and why it is not as expected. */
@Composable
private fun InstanceRow(i: Instance, glyphs: Boolean, showNamespace: Boolean, onClick: () -> Unit) {
  val health =
    when (i.health) {
      InstanceHealth.OK -> Health.OK
      InstanceHealth.FAIL -> Health.FAIL
      InstanceHealth.PENDING -> Health.PENDING
      null -> Health.PENDING.takeIf { glyphs }
    }
  ListRow(onClick = onClick, modifier = Modifier.bleed(), edge = BLEED, verticalAlignment = Alignment.Top, leading = health?.let { { RowGlyph(it) } }) {
    NameLine(i.name) { OpensChevron() }
    if (showNamespace) i.namespace?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    i.state?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = lineColor(health)) }
  }
}

/** The page of every object of a kind ([KindKey]), the list the Instances tab of its definition shows, for Search and links to open. */
@Composable
fun KindScreen(key: KindKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val found by produceState<Found?>(null, data, key) { value = data?.let { Found.of(it, key) } }
  val type = found?.kind?.type
  val read = remember(data, type) { type?.let { data?.instances(it) } }
  val total = read?.last?.collectAsStateWithLifecycle()?.value?.value?.total
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(found?.kind?.kind ?: key.kind, total?.let { stringResource(R.string.instances_subtitle, key.group.orEmpty(), it) } ?: key.group, onBack)
    PullToRead({ read?.refresh(Priority.USER) }, Modifier.weight(1f)) {
      val f = found
      when {
        data == null -> EmptyNote(stringResource(R.string.load_no_cluster), Modifier.padding(16.dp))
        f == null -> Reading(stringResource(R.string.instances_reading, key.kind), Modifier.padding(16.dp))
        f.failed != null -> ReadFailed(f.failed, Modifier.padding(16.dp))
        else -> Instances(f.kind?.kind ?: key.kind, f.kind?.type?.group ?: key.group.orEmpty(), read, null, null, navigate)
      }
    }
  }
}

/** The kind a [KindKey] names, as the catalog has it (null when the cluster serves no such kind), or why the catalog could not be read. */
private class Found(val kind: ApiKind?, val failed: ReadFailure? = null) {
  companion object {
    suspend fun of(data: ClusterData, key: KindKey): Found =
      try {
        Found(data.kindOf(key.kind, key.group))
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Found(null, data.failure(e))
      }
  }
}
