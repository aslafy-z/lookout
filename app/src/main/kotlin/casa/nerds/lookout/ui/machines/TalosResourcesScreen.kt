package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.navigation.TalosResourcesKey
import casa.nerds.lookout.navigation.TalosTypesKey
import casa.nerds.lookout.talos.TalosCatalog
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.talos.TalosPage
import casa.nerds.lookout.talos.TalosRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import casa.nerds.lookout.page.MASK
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.talos.TalosType
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ScrollEdge
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.NoticeView

/** The reads of the selected cluster, or null when none is selected. */
@Composable
fun rememberClusterData(): ClusterData? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  return remember(cluster.key) { app.data(cluster) }
}

/** Shortcuts to the types most worth reading on a machine, then the way to all of them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResourceShortcuts(catalog: TalosCatalog, onType: (TalosType) -> Unit, onAll: () -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    catalog.curated.forEach { type -> AssistChip(onClick = { onType(type) }, label = { Text(type.name, fontFamily = Mono) }) }
    AssistChip(onClick = onAll, label = { Text(stringResource(R.string.talos_all_types, catalog.types.size)) })
  }
}

/** Every resource type Lookout reads on a machine; a type opens its resources on that machine. */
@Composable
fun TalosTypesScreen(key: TalosTypesKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  TalosTypePicker(key.machine, onBack, navigate) { navigate(TalosResourcesKey(key.node, key.machine, it.type)) }
}

/**
 * The type picker: every resource type of the machines, the curated ones first, narrowed by the
 * field above the list. [scope] says what a picked type is read on. A type that holds secrets
 * carries the lock mark, so the unlock it takes is known before the tap.
 */
@Composable
fun TalosTypePicker(scope: String, onBack: () -> Unit, navigate: (NavKey) -> Unit, onType: (TalosType) -> Unit) {
  val data = rememberClusterData()
  var filter by rememberSaveable { mutableStateOf("") }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    ScreenHeader(stringResource(R.string.talos_types_title), scope, onBack)
    FilterField(filter, { filter = it }, stringResource(R.string.talos_types_filter))
    Column(Modifier.weight(1f)) {
      LoadContent(data?.talosCatalog, navigate, talos = true) { catalog ->
        val types = remember(catalog, filter) { catalog.matching(filter) }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
          items(types, key = { it.type }) { type ->
            Row(Modifier.fillMaxWidth().clickable { onType(type) }, verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(type.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
                Text("${type.type.substringAfter('.')} · ${catalog.token(type)}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TalosGate.locked(type)?.let { CredentialsMark(it, Modifier.padding(top = 2.dp)) }
              }
              CopyButton(type.type) { type.type }
            }
          }
          if (types.isEmpty()) item { Text(stringResource(R.string.talos_types_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
      }
    }
  }
}

/** A one-line field that narrows the list it sits next to as it is typed in. */
@Composable
fun FilterField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    TextField(
      value = value,
      onValueChange = onValueChange,
      placeholder = { Text(placeholder) },
      singleLine = true,
      colors =
        TextFieldDefaults.colors(
          focusedContainerColor = Color.Transparent,
          unfocusedContainerColor = Color.Transparent,
          focusedIndicatorColor = Color.Transparent,
          unfocusedIndicatorColor = Color.Transparent,
        ),
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

/**
 * The resources of one type on one machine: id and print columns, kept current by a watch where
 * the machine allows one. A row opens the page of its resource. A type that holds secrets is
 * read once, after the device unlock asked when the screen opens, and kept by this screen only.
 */
@Composable
fun TalosResourcesScreen(key: TalosResourcesKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val catalog = data?.talosCatalog
  val type = catalog?.collectOnPage()?.value?.value?.find(key.type)
  val locked = type?.let(TalosGate::locked)
  val resources = remember(data, key.node, type, locked) { if (data == null || type == null || locked != null) null else data.talosResources(key.node, type) }
  val listState = rememberLazyListState()
  // The same type on every machine, where the cluster has more than this one to read it on.
  val nodes = loaded(data?.nodes).value
  val several = remember(nodes) { nodes?.let { Fleet.talosMachines(it).size > 1 } == true }
  val everywhere = listOfNotNull(PageAction(stringResource(R.string.talos_on_every_machine), ActionRole.READ) { navigate(TalosFleetKey(key.type)) }.takeIf { several })

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.type.substringBefore('.'), "${key.machine} · ${key.type.substringAfter('.')}", onBack) { if (resources != null) LiveMarker(loaded(resources)) }
    ScrollEdge(listState)
    if (type == null) {
      // The catalog is still being read, could not be, or does not hold this type.
      LoadContent(catalog, navigate, talos = true) { NoticeView(Notice(Cause.INFO, txt(R.string.talos_type_refused), freshness = Freshness.Missing), Modifier.padding(16.dp)) }
    } else if (locked != null) {
      LockedResources(data, key, type, locked, listState, Modifier.weight(1f), everywhere, navigate)
    } else {
      Box(Modifier.weight(1f)) {
        LoadContent(resources, navigate, talos = true) { list ->
          // Each row reads its spec: built off the main thread, again at each update of the watch.
          val rows by produceState<List<TalosRow>?>(null, type, list) { value = withContext(Dispatchers.Default) { list.map { TalosPage.row(type, it) } } }
          LazyColumn(state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (list.isEmpty()) item { Text(stringResource(R.string.talos_resources_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(rows.orEmpty(), key = { it.resource.id }) { row -> ResourceRow(type, row) { navigate(TalosResourceKey(key.node, key.machine, type.type, row.resource.id)) } }
          }
        }
      }
      ActionBar(everywhere)
    }
  }
}

/**
 * The resources of [type], which holds secrets, on the machine of [key]: the unlock, then one
 * read held by this screen, shown behind [SecureWindow] with every copy flagged sensitive. Read
 * again asks the unlock again.
 */
@Composable
private fun LockedResources(data: ClusterData, key: TalosResourcesKey, type: TalosType, why: Txt, listState: LazyListState, modifier: Modifier, more: List<PageAction>, navigate: (NavKey) -> Unit) {
  val read = rememberLockedRead(key, type, key.machine, data.demo, data::failure) { unlock -> data.talosReveal(key.node, type, null, unlock) }
  val list = read.value
  Box(modifier) {
    if (list == null) LockedType(why, data.demo, read, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    else {
      val rows by produceState<List<TalosRow>?>(null, type, list) { value = withContext(Dispatchers.Default) { list.map { TalosPage.row(type, it) } } }
      SensitiveCopies {
        LazyColumn(state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          item { CredentialsMark(why, Modifier.padding(bottom = 8.dp)) }
          if (list.isEmpty()) item { Text(stringResource(R.string.talos_resources_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          items(rows.orEmpty(), key = { it.resource.id }) { row -> ResourceRow(type, row) { navigate(TalosResourceKey(key.node, key.machine, type.type, row.resource.id)) } }
        }
      }
    }
  }
  LockedActions(read, more)
}

/** Show before the unlock, Read again after it: each asks the unlock again. [more] follows them in the bar. */
@Composable
fun LockedActions(read: LockedRead<*>, more: List<PageAction> = emptyList()) {
  val shown = read.value != null
  ActionBar(listOf(PageAction(stringResource(if (shown) R.string.machines_refresh else R.string.object_show), ActionRole.READ, primary = !shown, enabled = read.openable && !read.opening) { read.open() }) + more)
}

/**
 * One resource, as Search lists an object: a health glyph where a status field of its spec says
 * something ([TalosPage.ok]), its id, then its print columns. Where the id is a key or a number,
 * what the spec calls the resource comes first and the id under it, cut in its middle. A tap
 * opens its page, and the copy menu copies the id, the column values or the YAML. The values of
 * a type [TalosGate] masks stay hidden until shown, the name taken from them too.
 */
@Composable
fun ResourceRow(type: TalosType, row: TalosRow, onOpen: () -> Unit) {
  val r = row.resource
  val masked = TalosGate.masked(type)
  var shown by rememberSaveable(r.id + "|shown") { mutableStateOf(!masked) }
  val title = row.name.takeIf { shown }
  val summary = row.summary
  val ok = row.ok
  ListRow(
    onOpen,
    leading = ok?.let { { HealthGlyph(if (it) Health.OK else Health.WARN, size = 10.dp) } },
    trailing = {
      if (masked) TextButton(onClick = { shown = !shown }) { Text(stringResource(if (shown) R.string.object_hide else R.string.object_show)) }
      CopyMenu(
        r.id,
        listOfNotNull(
          stringResource(R.string.copy_id) to { r.id },
          if (summary.isNotEmpty()) stringResource(R.string.copy_values) to { summary } else null,
          stringResource(R.string.copy_yaml) to { r.metadataYaml() + r.specYaml() },
        ),
        sensitive = masked,
      )
    },
  ) {
    Text(title ?: r.id, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    if (title != null) Text(r.id, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    val line = if (shown) summary else MASK
    if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
  }
}

/** How a read is kept current, in a page's header: by a watch, or by reading again. */
@Composable
fun LiveMarker(state: Loaded<*>) {
  Text(
    if (state.live) stringResource(R.string.talos_live) else stringResource(R.string.talos_polled, Resource.POLL / 1000),
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 8.dp),
  )
}
