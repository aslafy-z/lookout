package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.navigation.isSelected
import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.FleetGroup
import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetLayout
import casa.nerds.lookout.kube.FleetLayoutChoice
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.Fold
import casa.nerds.lookout.kube.GroupKind
import casa.nerds.lookout.kube.MachineRank
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.talos.FindingLevel
import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.kube.NodeUsage
import kotlin.math.roundToInt
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.now.PressureWords
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant

/** The glyph of a machine, and of a group by its worst machine. */
internal val MachineRank.health: Health
  get() =
    when (this) {
      MachineRank.DOWN,
      MachineRank.ALERT -> Health.FAIL
      MachineRank.LOOK -> Health.WARN
      MachineRank.REBOOTING,
      MachineRank.JOINING -> Health.PENDING
      MachineRank.FINE -> Health.OK
    }

/** The side of a cell of the grid, and the room between two. A row of cells is as high as a finger needs. */
private val CELL = 32.dp
private val CELL_GAP = 4.dp

/** How many cells of the grid fit in [width]. */
internal fun gridColumns(width: Dp): Int = ((width + CELL_GAP) / (CELL + CELL_GAP)).toInt().coerceAtLeast(1)

/**
 * The menu at the end of the summary line: while the machines are rows ([compact]), what they
 * are grouped by; how they are drawn, among [layouts]; and the label
 * that names the cluster's pools, which [onLabel] asks for. The choices in use are checked, and
 * all are kept for the cluster.
 */
@Composable
internal fun ViewMenu(compact: Boolean, grouping: FleetGrouping, layouts: List<FleetLayoutChoice>, layout: FleetLayoutChoice, onGroup: (FleetGrouping) -> Unit, onLayout: (FleetLayoutChoice) -> Unit, onLabel: () -> Unit) {
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }, modifier = Modifier.size(48.dp)) {
      Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.fleet_view_menu), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      if (compact) {
        MenuTitle(stringResource(R.string.fleet_group_by))
        FleetGrouping.entries.forEach { g ->
          val name =
            when (g) {
              FleetGrouping.POOL -> R.string.fleet_group_pool
              FleetGrouping.ZONE -> R.string.fleet_group_zone
              FleetGrouping.ROLE -> R.string.fleet_group_role
              FleetGrouping.NONE -> R.string.fleet_group_none
            }
          CheckedItem(stringResource(name), g == grouping) {
            open = false
            onGroup(g)
          }
        }
        HorizontalDivider()
      }
      MenuTitle(stringResource(R.string.fleet_show_as))
      layouts.forEach { c ->
        val name =
          when (c) {
            FleetLayoutChoice.AUTOMATIC -> R.string.fleet_layout_automatic
            FleetLayoutChoice.CARDS -> R.string.fleet_layout_cards
            FleetLayoutChoice.ROWS -> R.string.fleet_rows
            FleetLayoutChoice.GRID -> R.string.fleet_grid
          }
        CheckedItem(stringResource(name), c == layout) {
          open = false
          onLayout(c)
        }
      }
      HorizontalDivider()
      DropdownMenuItem(
        text = { Text(stringResource(R.string.fleet_pool_label_menu)) },
        leadingIcon = { Spacer(Modifier.size(20.dp)) },
        onClick = {
          open = false
          onLabel()
        },
      )
    }
  }
}

@Composable
private fun MenuTitle(text: String) {
  Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
}

/** An item of the menu, checked when [chosen]: every item keeps the room of the mark, so the names stay in one column. */
@Composable
private fun CheckedItem(text: String, chosen: Boolean, onClick: () -> Unit) {
  DropdownMenuItem(
    text = { Text(text) },
    leadingIcon = { if (chosen) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) else Spacer(Modifier.size(20.dp)) },
    modifier = Modifier.semantics { selected = chosen },
    onClick = onClick,
  )
}

/**
 * The machines of a large cluster: each of [groups] under its header, as much of it as its fold
 * shows, a machine being a row of one line or, as a [grid], a cell of [columns] to a line. One
 * group of every machine has no header.
 */
internal fun LazyListScope.compactFleet(
  groups: List<FleetGroup>,
  machines: Int,
  folds: Map<String, Fold>,
  grid: Boolean,
  columns: Int,
  talos: Boolean,
  onFold: (String, Fold?) -> Unit,
  navigate: (NavKey) -> Unit,
) {
  groups.forEach { group ->
    val byItself = FleetLayout.fold(group, machines, grid)
    val fold = folds[group.key] ?: byItself
    if (group.kind != GroupKind.ALL) {
      // A group folded by hand goes back to what it shows by itself; one that folds by itself opens.
      val next = if (fold != Fold.FOLDED) Fold.FOLDED else if (byItself == Fold.FOLDED) Fold.OPEN else null
      item(key = "g-" + group.key, contentType = "group") { GroupHeader(group, fold) { onFold(group.key, next) } }
    }
    val target: (FleetMachine) -> MachineKey = { m -> MachineKey(m.address.takeIf { talos && m.runsTalos }, m.name) }
    val open: (FleetMachine) -> Unit = { m -> navigate(target(m)) }
    val shown = FleetLayout.shown(group, if (grid && fold == Fold.TROUBLE) Fold.OPEN else fold)
    if (grid) {
      itemsIndexed(shown.chunked(columns), key = { i, _ -> "c-${group.key}-$i" }, contentType = { _, _ -> "cells" }) { _, cells -> CellRow(cells, { isSelected(target(it)) }, open) }
    } else {
      itemsIndexed(shown, key = { _, m -> "m-" + m.name }, contentType = { _, _ -> "machine" }) { i, m ->
        Column {
          if (i > 0) Hairline()
          MachineLine(m.name, m.rank.health, why(m), isSelected(target(m))) { open(m) }
        }
      }
      val rest = group.machines.size - shown.size
      if (fold == Fold.TROUBLE && rest > 0) item(key = "r-" + group.key, contentType = "rest") { RestRow(rest) { onFold(group.key, Fold.OPEN) } }
    }
  }
}

/**
 * The header of a group: the glyph of its worst machine, its name, how many of its machines are
 * ready, and under the name how many need a look, by rank. A tap folds or unfolds it. In a compact
 * list it is the glyph, the name and the count on one line: the glyph says the worst.
 */
@Composable
private fun GroupHeader(group: FleetGroup, fold: Fold, onClick: () -> Unit) {
  val compact = LocalPane.current.compact
  val counts = group.machines.groupingBy { it.rank }.eachCount()
  val trouble =
    listOfNotNull(
        counts[MachineRank.DOWN]?.let { stringResource(R.string.fleet_group_down, it) },
        counts[MachineRank.ALERT]?.let { stringResource(R.string.fleet_group_alert, it) },
        counts[MachineRank.LOOK]?.let { stringResource(R.string.fleet_group_look, it) },
        counts[MachineRank.REBOOTING]?.let { stringResource(R.string.fleet_group_rebooting, it) },
        counts[MachineRank.JOINING]?.let { stringResource(R.string.fleet_group_joining, it) },
      )
      .joinToString(" · ")
  ListRow(
    onClick = onClick,
    modifier = Modifier.padding(top = 8.dp),
    edge = listEdge(),
    leading = { HealthGlyph(group.worst.health) },
    trailing = {
      if (compact) {
        Text(stringResource(R.string.fleet_ready_count, group.ready, group.machines.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(end = 4.dp))
      } else {
        Text(stringResource(R.string.fleet_ready, group.ready, group.machines.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp).size(20.dp).rotate(if (fold == Fold.FOLDED) 90f else -90f))
      }
    },
  ) {
    val name = group.name
    Text(
      name
        ?: stringResource(
          when (group.kind) {
            GroupKind.CONTROL_PLANE -> R.string.fleet_control_plane
            GroupKind.POOL -> R.string.fleet_group_no_pool
            GroupKind.ZONE -> R.string.sites_no_zone
            GroupKind.ROLE, GroupKind.ALL -> R.string.fleet_worker
          }
        ),
      fontFamily = if (name != null) Mono else null,
      style = MaterialTheme.typography.titleSmall,
      maxLines = 1,
      softWrap = false,
      // A name of the cluster is cut in its middle, where names differ; words at their end.
      overflow = if (compact && name != null) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
    )
    if (trouble.isNotEmpty() && !compact) Text(trouble, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
  }
}

/** The machines of a group in trouble that are as expected, in one line: a tap lists them. */
@Composable
private fun RestRow(count: Int, onClick: () -> Unit) {
  Column {
    Hairline()
    ListRow(
      onClick = onClick,
      edge = listEdge(),
      leading = { GlyphRoom() },
      trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp).size(20.dp).rotate(90f)) },
    ) {
      Text(pluralStringResource(R.plurals.fleet_group_rest, count, count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/**
 * One machine: its glyph, its [name], cut in its middle as the machines of a cloud differ by their
 * end, and the one thing to know of it when there is one ([why]): at the end of the line, or under
 * the name when the two do not fit. A tap opens its page, which has the rest.
 */
@Composable
internal fun MachineLine(name: String, health: Health, why: Why?, selected: Boolean, onClick: () -> Unit) {
  // In a narrow pane the one thing to know is always under the name, which keeps the width.
  val narrow = LocalPane.current.compact
  ListRow(onClick = onClick, selected = selected, edge = listEdge(), leading = { HealthGlyph(health) }) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically, maxItemsInEachRow = if (narrow) 1 else Int.MAX_VALUE) {
      Text(
        name,
        fontFamily = Mono,
        style = if (narrow) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.MiddleEllipsis,
        modifier = Modifier.padding(end = 12.dp),
      )
      if (why != null)
        Text(
          why.text,
          style = if (narrow) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelMedium,
          color = if (why.failing) MaterialTheme.colorScheme.error else if (why.look && !narrow) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
        )
    }
  }
}

/** How far the edges of the Machines list are past its rows: its side padding, narrower in a compact pane. */
@Composable
private fun listEdge(): Dp = if (LocalPane.current.compact) 4.dp else 16.dp

/**
 * What a compact row says of its machine: [failing] for the words of a machine that is down, [look] for what makes it need a look.
 * [services] when it tells the unhealthy services, [finding] when it is one of the health rules': the page lists the others.
 */
internal class Why(val text: String, val failing: Boolean = false, val look: Boolean = true, val services: Boolean = false, val finding: FleetFinding? = null)

/** The line of a machine on its way back from a reboot sent from here at [sent]. */
@Composable internal fun rebooting(sent: Instant) = Why(stringResource(R.string.now_talos_rebooting, ObjectFacts.age(Duration.between(sent, Instant.now()))), look = false)

/** The line of a machine that joins the cluster since [made]. */
@Composable internal fun joining(made: Instant) = Why(stringResource(R.string.fleet_joining, ObjectFacts.age(Duration.between(made, Instant.now()))), look = false)

/**
 * The one thing to know of [m], the worst first: that it reboots, asked here, or joins the cluster, which explains the rest, that it is down, then a critical alert, then what is said of the
 * machine itself, then of its pods, then a usage that nears its room. Null for a machine as
 * expected: its row is its name.
 */
@Composable
internal fun why(m: FleetMachine): Why? {
  val finding = m.findings.firstOrNull { it.level == FindingLevel.WARN }
  val cpu = m.cpuPercent
  val memory = m.memoryPercent
  return when {
    m.rebooting != null -> rebooting(m.rebooting)
    m.joining != null -> joining(m.joining)
    !m.ready -> Why(stringResource(R.string.fleet_not_ready_for, m.notReadyFor?.let(ObjectFacts::age) ?: "?"), failing = true)
    m.talosError != null -> Why(m.talosError.text(), failing = true)
    m.criticalAlerts.isNotEmpty() -> Why(m.criticalAlerts.joinToString(", "))
    m.pressures.isNotEmpty() -> Why(m.pressures.joinToString(", "))
    m.cordoned -> Why(stringResource(R.string.fleet_cordoned))
    m.nodePods.isNotEmpty() -> Why(stringResource(R.string.fleet_node_pods_failing, m.nodePods.joinToString(", ")))
    // Behind a pod that fails on it, which is most often what was to take the taint away.
    m.closed != null -> Why(stringResource(R.string.now_node_closed, ObjectFacts.age(Duration.between(m.closed.since, Instant.now())), m.closed.taint))
    m.unhealthyServices.isNotEmpty() -> Why(stringResource(R.string.fleet_services_unhealthy, m.unhealthyServices.joinToString(", ")), services = true)
    m.link != null && m.link != "up" -> Why(stringResource(R.string.fleet_link_state, m.link))
    m.disk != null -> Why(PressureWords.fill(m.disk).text())
    finding != null -> Why(finding.line(Instant.now()).text(), finding = finding)
    m.load != LoadLevel.OK && m.load1 != null -> Why(stringResource(R.string.fleet_load_short, "%.1f".format(m.load1), m.cpus))
    (m.usage?.memoryPressure ?: 0.0) >= NodeUsage.PRESSURE_WARN -> Why(stringResource(R.string.fleet_memory_pressure, m.usage!!.memoryPressure!!.roundToInt()))
    m.otherFull != null -> Why(stringResource(R.string.fleet_disk_full, m.otherFull!!.roundToInt()))
    // Its pods are told, quietly: they do not make the machine need a look ([MachineRank]).
    m.failing > 0 -> Why(stringResource(R.string.fleet_failing, m.failing), look = false)
    m.degraded > 0 -> Why(stringResource(R.string.fleet_degraded, m.degraded), look = false)
    m.pending > 0 -> Why(stringResource(R.string.fleet_pending, m.pending), look = false)
    cpu != null && cpu >= USAGE_WARN * 100 -> Why(stringResource(R.string.fleet_cpu_short, cpu), look = false)
    memory != null && memory >= USAGE_WARN * 100 -> Why(stringResource(R.string.fleet_memory_short, memory), look = false)
    else -> null
  }
}

/** One line of the grid: a cell per machine, its glyph on a square. A tap on a cell opens its machine; the one whose page [shows] beside the list is marked, as its row is. */
@Composable
private fun CellRow(cells: List<FleetMachine>, shows: @Composable (FleetMachine) -> Boolean, open: (FleetMachine) -> Unit) {
  Row(Modifier.padding(bottom = CELL_GAP), horizontalArrangement = Arrangement.spacedBy(CELL_GAP)) {
    cells.forEach { m ->
      val health = m.rank.health
      val described = m.name + ", " + stringResource(health.label)
      val shown = shows(m)
      Box(
        Modifier.size(CELL)
          .clip(Corners.inset)
          .background(if (shown) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
          .clickable { open(m) }
          .clearAndSetSemantics {
            contentDescription = described
            if (shown) selected = true
          },
        contentAlignment = Alignment.Center,
      ) {
        HealthGlyph(health, describe = false)
      }
    }
  }
}
