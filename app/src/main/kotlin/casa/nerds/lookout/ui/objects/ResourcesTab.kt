package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedKind
import casa.nerds.lookout.kube.ManagedRow
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.page.Causes
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.ui.components.breakableKind
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.KindColumn
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.readableWidth
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Mono

/** What the Resources tab of a page keeps: its filter and its kind, which the Overview may set when it opens the tab. */
class ResourcesFilter(filter: ManagedFilter = ManagedFilter.ALL, kind: ManagedKind? = null) {
  var filter by mutableStateOf(filter)
  var kind by mutableStateOf(kind)
}

/** The filter of a page's Resources tab, kept across a rotation and a return to the page. */
@Composable
fun rememberResourcesFilter(): ResourcesFilter =
  rememberSaveable(
    saver =
      listSaver(
        save = { listOf(it.filter.name, it.kind?.group.orEmpty(), it.kind?.kind.orEmpty()) },
        restore = { ResourcesFilter(ManagedFilter.valueOf(it[0]), it[2].ifEmpty { null }?.let { k -> ManagedKind(it[1], k) }) },
      )
  ) {
    ResourcesFilter()
  }

@Composable
private fun ManagedFilter.label(count: Int): String =
  when (this) {
    ManagedFilter.ALL -> stringResource(R.string.managed_filter_all, count)
    ManagedFilter.LOOK -> stringResource(R.string.managed_filter_look, count)
    ManagedFilter.OUT_OF_SYNC -> stringResource(R.string.managed_filter_out_of_sync, count)
    ManagedFilter.SYNC_FAILED -> stringResource(R.string.managed_filter_sync_failed, count)
    ManagedFilter.CHANGED -> stringResource(R.string.managed_filter_changed, count)
    ManagedFilter.HOOKS -> stringResource(R.string.managed_filter_hooks, count)
    ManagedFilter.ORPHANED -> stringResource(R.string.managed_filter_orphaned, count)
  }

private fun RowHealth.glyph(): Health =
  when (this) {
    RowHealth.FAIL -> Health.FAIL
    RowHealth.WARN -> Health.WARN
    RowHealth.PENDING -> Health.PENDING
    RowHealth.OK -> Health.OK
  }

/**
 * The Resources tab of a page: a chip per filter that keeps a row of the kind picked, each with its count, and the
 * Kind chip, the counts within the kind it picks; a line that says how many are shown and where
 * their states come from, with Copy;
 * then the rows, worst first, each starting with its kind. [owner] is the namespace of the page's
 * object: a row in it does not say it again.
 */
@Composable
fun ResourcesPane(managed: Managed, state: ResourcesFilter, owner: String?, navigate: (NavKey) -> Unit) {
  val resources = LocalContext.current.resources
  // A filter left on a page whose rows changed keeps nothing: All again.
  val filter = state.filter.takeIf { it in managed.filters } ?: ManagedFilter.ALL
  val kind = state.kind?.takeIf { k -> managed.kinds(filter).any { it.first == k } }
  val shown = managed.shown(filter, kind)
  LazyColumn(Modifier.readableWidth().fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
    item(key = "filters") {
      LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(managed.chips(kind, filter), key = { it.name }) { f -> FilterChip(selected = filter == f, onClick = { state.filter = f }, label = { Text(f.label(managed.count(f, kind))) }) }
        item(key = "kind") { KindChip(managed.kinds(filter), kind) { state.kind = it } }
      }
    }
    item(key = "summary") {
      // Orphans are Lookout's own finding, not Argo CD's.
      val source = if (filter == ManagedFilter.ORPHANED) stringResource(R.string.managed_source_lookout) else managed.source.text()
      SectionTitle(stringResource(R.string.managed_summary, shown.size, source)) {
        if (shown.isNotEmpty()) CopyButton(stringResource(R.string.managed_copy)) { Managed.text(shown) { it.resolve(resources) } }
      }
    }
    // What an orphan is here, and Argo CD's count when it differs, with why it may.
    if (filter == ManagedFilter.ORPHANED) {
      item(key = "orphans") {
        Text(listOfNotNull(stringResource(R.string.managed_orphans_note), managed.orphanGap?.text()).joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
      }
    }
    if (shown.isEmpty()) {
      item(key = "none") {
        EmptyNote(stringResource(R.string.managed_none), action = stringResource(R.string.clear_filters)) {
          state.filter = ManagedFilter.ALL
          state.kind = null
        }
      }
    }
    itemsIndexed(shown, key = { _, r -> r.id }) { i, r ->
      Column(Modifier.fillMaxWidth()) {
        if (i > 0) Hairline()
        ManagedRowView(r, owner) { r.target?.let(navigate) }
      }
    }
  }
}

/**
 * The chip that narrows the rows to one kind: a menu of the kinds [kinds] holds, each with its
 * count, and every kind. A kind two groups name says its group.
 */
@Composable
private fun KindChip(kinds: List<Pair<ManagedKind, Int>>, kind: ManagedKind?, onKind: (ManagedKind?) -> Unit) {
  var open by remember { mutableStateOf(false) }
  val shared = kinds.groupingBy { it.first.kind }.eachCount().filterValues { it > 1 }.keys
  @Composable
  fun name(k: ManagedKind) = if (k.kind in shared) stringResource(R.string.managed_kind_group, k.kind, k.group.ifEmpty { stringResource(R.string.managed_kind_core) }) else k.kind
  Box {
    FilterChip(
      selected = kind != null,
      onClick = { open = true },
      label = { Text(kind?.let { name(it) } ?: stringResource(R.string.managed_filter_kind)) },
      trailingIcon = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(20.dp).rotate(90f)) },
    )
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      DropdownMenuItem(
        text = { Text(stringResource(R.string.managed_kind_every)) },
        onClick = {
          onKind(null)
          open = false
        },
      )
      kinds.forEach { (k, n) ->
        DropdownMenuItem(
          text = { Text(stringResource(R.string.managed_kind_count, breakableKind(name(k)), n)) },
          onClick = {
            onKind(k)
            open = false
          },
        )
      }
    }
  }
}

/**
 * One managed resource: its glyph, its kind, its name, and under it its namespace when it is not
 * the page's, the states that are not as expected and what its message says went wrong ([Causes];
 * the whole message when no page has it), in the failing color when it fails. A healthy row says nothing but where it is.
 */
@Composable
fun ManagedRowView(r: ManagedRow, owner: String?, onClick: () -> Unit) {
  val line = listOfNotNull(r.namespace?.takeIf { it != owner }) + r.states.map { it.text() } + listOfNotNull(r.message?.let { if (r.target != null) Causes.of(it) else it }?.text())
  ListRow(
    onClick = onClick,
    enabled = r.target != null,
    leading = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(r.health.glyph())
        KindColumn(r.kind)
      }
    },
    trailing = { if (r.target != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) },
  ) {
    Text(r.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    if (line.isNotEmpty()) {
      Text(
        line.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = if (r.health == RowHealth.FAIL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (r.states.isNotEmpty()) 3 else 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * The Overview's way to the Resources tab: the count of resources, how many need a look when
 * some do, a tap that opens the tab, on those when there are some; the note [none] when the
 * owner manages nothing.
 */
@Composable
fun ResourcesRow(managed: Managed, none: String, onOpen: (ManagedFilter) -> Unit) {
  val look = managed.look
  Column {
    SectionTitle(stringResource(R.string.managed_title))
    if (managed.owned.isEmpty()) {
      EmptyNote(none)
      return@Column
    }
    ListRow(
      onClick = { onOpen(if (look > 0) ManagedFilter.LOOK else ManagedFilter.ALL) },
      leading = { HealthGlyph(managed.owned.firstOrNull()?.health?.glyph() ?: Health.OK) },
      trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) },
    ) {
      Text(pluralStringResource(R.plurals.managed_count, managed.owned.size, managed.owned.size), style = MaterialTheme.typography.bodyMedium)
      // A list that is as expected says nothing more than its count.
      if (look > 0) Text(pluralStringResource(R.plurals.managed_look, look, look), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/**
 * The Resources tab of a page that manages [managed], counted by what it manages, disabled when it
 * has no row at all (open with hooks or orphans alone); null while they are read.
 */
@Composable
fun resourcesTab(managed: Managed?, filter: ResourcesFilter, owner: String?, navigate: (NavKey) -> Unit): ObjectsTab? {
  val m = managed ?: return null
  return ObjectsTab(stringResource(R.string.managed_tab, m.owned.size), PageTab.enabled(m.rows.size), refresh = {}) { ResourcesPane(m, filter, owner, navigate) }
}
