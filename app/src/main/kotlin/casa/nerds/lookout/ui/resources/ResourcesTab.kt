package casa.nerds.lookout.ui.resources

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.KindColumn
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Mono

/**
 * The looks of managed resources this design branch compares: [MAIN] is the app as it is on main,
 * [A] a Resources tab grouped by kind, [B] a flat Resources tab with filters, [C] that flat tab
 * with the resources that need a look repeated on the Overview.
 */
enum class Look(val label: String) {
  MAIN("Main"),
  A("A"),
  B("B"),
  C("C"),
}

/** The look in use, for every page at once, so a person compares them on the same objects. */
object ResourcesDesign {
  var look by mutableStateOf(Look.B)

  val on: Boolean
    get() = look != Look.MAIN
}

/** The picker of looks, a row of chips; it shows on every page that has managed resources. */
@Composable
fun LookPicker(modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.managed_design), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Look.entries.forEach { l -> FilterChip(selected = ResourcesDesign.look == l, onClick = { ResourcesDesign.look = l }, label = { Text(l.label) }) }
  }
}

/** The filter of a Resources tab, kept by its page so the Overview can open the tab on a filter. */
class ResourcesState(filter: ManagedFilter = ManagedFilter.ALL) {
  var filter by mutableStateOf(filter)
  var kind by mutableStateOf<String?>(null)
}

@Composable
fun rememberResourcesState(): ResourcesState = remember { ResourcesState() }

@Composable
private fun ManagedFilter.label(count: Int): String =
  when (this) {
    ManagedFilter.ALL -> stringResource(R.string.managed_filter_all, count)
    ManagedFilter.LOOK -> stringResource(R.string.managed_filter_look, count)
    ManagedFilter.OUT_OF_SYNC -> stringResource(R.string.managed_filter_out_of_sync, count)
    ManagedFilter.SYNC_FAILED -> stringResource(R.string.managed_filter_sync_failed, count)
    ManagedFilter.ORPHANED -> stringResource(R.string.managed_filter_orphaned, count)
  }

private fun RowHealth.glyph(): Health =
  when (this) {
    RowHealth.FAIL -> Health.FAIL
    RowHealth.WARN -> Health.WARN
    RowHealth.PENDING -> Health.PENDING
    RowHealth.OK, RowHealth.NONE -> Health.OK
  }

/**
 * The Resources tab of a page: chips that filter (each with its count), then the rows, grouped
 * by kind in [Look.A], flat with the kind column in [Look.B] and [Look.C]. [owner] is the
 * namespace of the page's object: a row in it does not say it again.
 */
@Composable
fun ResourcesPane(managed: Managed?, state: ResourcesState, owner: String?, navigate: (NavKey) -> Unit, modifier: Modifier = Modifier) {
  if (managed == null) {
    Box(modifier.fillMaxSize().padding(16.dp)) { Text(stringResource(R.string.managed_reading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    return
  }
  val folded = remember { mutableStateMapOf<String, Boolean>() }
  var kinds by remember { mutableStateOf(false) }
  val grouped = ResourcesDesign.look == Look.A
  val shown = managed.shown(state.filter).filter { state.kind == null || it.kind == state.kind }
  LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
    item(key = "filters") {
      LazyRow(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(managed.filters, key = { it.name }) { f ->
          FilterChip(selected = state.filter == f, onClick = { state.filter = f }, label = { Text(f.label(managed.counts[f] ?: 0)) })
        }
        if (!grouped) {
          item(key = "kind") {
            Box {
              val all = managed.shown(state.filter).groupingBy { it.kind }.eachCount().toSortedMap()
              FilterChip(
                selected = state.kind != null,
                onClick = { kinds = true },
                label = { Text(state.kind ?: stringResource(R.string.managed_filter_kind)) },
                trailingIcon = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(20.dp).rotate(90f)) },
              )
              DropdownMenu(expanded = kinds, onDismissRequest = { kinds = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.managed_kind_any)) }, onClick = { state.kind = null; kinds = false })
                all.forEach { (k, n) -> DropdownMenuItem(text = { Text("$k  $n") }, onClick = { state.kind = k; kinds = false }) }
              }
            }
          }
        }
      }
    }
    item(key = "source") {
      Text(
        stringResource(R.string.managed_summary, shown.size, managed.source.text()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
      )
    }
    if (shown.isEmpty()) item(key = "none") { EmptyNote(stringResource(R.string.managed_none), action = stringResource(R.string.managed_clear)) { state.filter = ManagedFilter.ALL; state.kind = null } }
    if (grouped) {
      val groups = shown.groupBy { it.kind }.entries.sortedWith(compareBy({ g -> g.value.minOf { it.health.ordinal } }, { it.key }))
      groups.forEach { (kind, rows) ->
        val troubled = rows.count { it.health == RowHealth.FAIL || it.health == RowHealth.WARN }
        val open = !(folded[kind] ?: (troubled == 0 && shown.size > UNFOLDED))
        item(key = "g-$kind") { KindHeader(kind, rows.size, troubled, open) { folded[kind] = open } }
        if (open) rows(key = "r-$kind", rows, owner, showKind = false, navigate)
      }
    } else {
      rows(key = "flat", shown, owner, showKind = true, navigate)
    }
  }
}

/** Kinds stay folded while nothing in them needs a look once a list is longer than this. */
private const val UNFOLDED = 30

private fun LazyListScope.rows(key: String, rows: List<ManagedRow>, owner: String?, showKind: Boolean, navigate: (NavKey) -> Unit) {
  itemsIndexed(rows, key = { i, r -> "$key|$i|${r.kind}|${r.namespace}|${r.name}" }) { i, r ->
    Column(Modifier.fillMaxWidth()) {
      if (i > 0) Hairline()
      ManagedRowView(r, owner, showKind) { r.target?.let(navigate) }
    }
  }
}

/** The header of a kind in the grouped look: its name, how many, how many need a look; a tap folds it. */
@Composable
private fun KindHeader(kind: String, count: Int, troubled: Int, open: Boolean, onClick: () -> Unit) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      if (troubled > 0) stringResource(R.string.managed_kind_troubled, kind, count, troubled) else stringResource(R.string.managed_kind, kind, count),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp).rotate(if (open) 270f else 90f))
  }
}

/**
 * One managed resource: its glyph, its kind when the list mixes kinds, its name, and under it its
 * namespace when not the page's, the states that are not as expected and the message that says
 * why, in the failing color when it fails.
 */
@Composable
fun ManagedRowView(r: ManagedRow, owner: String?, showKind: Boolean, onClick: () -> Unit) {
  val bad = r.health == RowHealth.FAIL
  val line = listOfNotNull(r.namespace?.takeIf { it != owner }) + r.states.map { it.text() } + listOfNotNull(r.message?.text())
  ListRow(
    onClick = onClick,
    enabled = r.target != null,
    leading = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(r.health.glyph())
        if (showKind) KindColumn(r.kind)
      }
    },
    trailing = { if (r.target != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) },
  ) {
    Text(r.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    if (line.isNotEmpty()) {
      Text(
        line.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (r.states.isNotEmpty()) 3 else 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * The Overview's way to the Resources tab ([Look.A], [Look.B]): one row that counts them and
 * says how many need a look; a tap opens the tab, on those when there are some.
 */
@Composable
fun ResourcesSummaryRow(managed: Managed, onOpen: (ManagedFilter) -> Unit) {
  val look = managed.look
  val orphans = managed.counts[ManagedFilter.ORPHANED] ?: 0
  ListRow(
    onClick = { onOpen(if (look > 0) ManagedFilter.LOOK else ManagedFilter.ALL) },
    leading = { HealthGlyph(if (managed.rows.any { it.health == RowHealth.FAIL }) Health.FAIL else if (look > 0) Health.WARN else Health.OK) },
    trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) },
  ) {
    Text(stringResource(R.string.managed_summary_title, managed.owned.size), style = MaterialTheme.typography.bodyMedium)
    val parts = listOfNotNull(stringResource(R.string.managed_summary_look, look).takeIf { look > 0 }, stringResource(R.string.managed_summary_orphans, orphans).takeIf { orphans > 0 })
    // A healthy list says nothing more than its count.
    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** The Overview's digest ([Look.C]): the resources that need a look, at most [DIGEST], then a row to all of them. */
fun LazyListScope.resourcesDigest(managed: Managed, owner: String?, navigate: (NavKey) -> Unit, onOpen: (ManagedFilter) -> Unit) {
  val troubled = managed.shown(ManagedFilter.LOOK)
  item(key = "managed-digest") {
    SectionTitle(
      if (troubled.isEmpty()) stringResource(R.string.managed_summary_title, managed.owned.size) else stringResource(R.string.managed_digest_title, troubled.size),
      trailing = {
        casa.nerds.lookout.ui.components.TextButton(onClick = { onOpen(if (troubled.isEmpty()) ManagedFilter.ALL else ManagedFilter.LOOK) }) { Text(stringResource(R.string.managed_see_all, managed.owned.size)) }
      },
    )
  }
  rows(key = "managed-digest-rows", troubled.take(DIGEST), owner, showKind = true, navigate)
}

private const val DIGEST = 3
