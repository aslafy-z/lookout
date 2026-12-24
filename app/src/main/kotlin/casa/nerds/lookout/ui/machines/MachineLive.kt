package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.talosFixes
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.talos.MachineStats
import casa.nerds.lookout.talos.ProcessSort
import casa.nerds.lookout.talos.TalosMachine
import casa.nerds.lookout.talos.TalosMount
import casa.nerds.lookout.talos.TalosProcess
import casa.nerds.lookout.talos.TalosSocket
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

private fun percent(fraction: Double): String = "%.0f %%".format(fraction * 100)

/** How many processes show before "Show all". */
private const val TOP_PROCESSES = 30

/**
 * The share of CPU time spent working between the last two readings of [stats]. The Talos API
 * gives counters since boot, so the first reading alone tells nothing: null until the second.
 */
@Composable
fun cpuUsage(stats: Loaded<MachineStats>): Double? {
  val readings = remember { ArrayDeque<Loaded<MachineStats>>() }
  return remember(stats.fetchedAt) {
    if (stats.value != null && readings.lastOrNull()?.fetchedAt != stats.fetchedAt) {
      readings.addLast(stats)
      if (readings.size > 2) readings.removeFirst()
    }
    if (readings.size == 2) readings[1].value?.cpuUsageSince(readings[0].value) else null
  }
}

/**
 * The title of a section that opens and closes; its rows are read only while it is open.
 * [copy] gives every row as text once there are rows.
 */
@Composable
fun FoldHeader(title: String, open: Boolean, onToggle: () -> Unit, count: Int?, copy: (() -> String)?) {
  Row(Modifier.fillMaxWidth().padding(top = 8.dp).clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
    Icon(
      painterResource(R.drawable.ic_chevron),
      contentDescription = stringResource(if (open) R.string.machine_fold else R.string.machine_unfold),
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(end = 8.dp).size(20.dp).rotate(if (open) 90f else 0f),
    )
    Text(if (count != null) "$title · $count" else title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
    if (copy != null) CopyButton(title, text = copy)
  }
}

@Composable
internal fun Choice(selected: Boolean, label: String, enabled: Boolean = true, onClick: () -> Unit) {
  FilterChip(
    selected = selected,
    enabled = enabled,
    onClick = onClick,
    label = { Text(label) },
    leadingIcon = if (selected) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) }) else null,
  )
}

/** The processes of the machine as [state] holds them, sorted by [sort]: [TOP_PROCESSES] of them until all are asked for. */
fun LazyListScope.processes(
  state: Loaded<List<TalosProcess>>,
  open: Boolean,
  onToggle: () -> Unit,
  sort: ProcessSort,
  onSort: (ProcessSort) -> Unit,
  all: Boolean,
  onAll: () -> Unit,
  retry: (() -> Unit)? = null,
) {
  val sorted = state.value
  item(key = "processes") {
    FoldHeader(stringResource(R.string.machine_processes), open, onToggle, sorted?.size.takeIf { open }, sorted.takeIf { open }?.let { list -> { list.joinToString("\n") { processLine(it) } } })
  }
  if (!open) return
  item(key = "processes-sort") {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Choice(sort == ProcessSort.MEMORY, stringResource(R.string.machine_sort_memory)) { onSort(ProcessSort.MEMORY) }
      Choice(sort == ProcessSort.CPU, stringResource(R.string.machine_sort_cpu)) { onSort(ProcessSort.CPU) }
    }
  }
  if (state.error != null || sorted == null) item(key = "processes-state") { StateLine(state, stringResource(R.string.machine_reading_processes), fixes = talosFixes(retry)) }
  val shown = if (all) sorted.orEmpty() else sorted.orEmpty().take(TOP_PROCESSES)
  items(shown, key = { "proc-" + it.pid }) { p ->
    Selectable(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Column {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(p.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
        // The number the list is sorted by stands out; the other one is in the line under the name.
        Text(if (sort == ProcessSort.MEMORY) memory(p) else TalosMachine.cpuTime(p.cpuSeconds), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
      }
      Text(
        if (sort == ProcessSort.MEMORY) stringResource(R.string.machine_process_cpu, p.pid, p.state, TalosMachine.cpuTime(p.cpuSeconds), p.threads)
        else stringResource(R.string.machine_process_memory, p.pid, p.state, memory(p), p.threads),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (p.args.isNotEmpty()) Text(p.args, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    } }
  }
  if (!all && sorted != null && sorted.size > TOP_PROCESSES) {
    item(key = "processes-all") { TextButton(onClick = onAll) { Text(stringResource(R.string.machine_show_all, sorted.size)) } }
  }
}

private fun memory(p: TalosProcess): String = bytes(p.residentBytes.toDouble())

private fun processLine(p: TalosProcess): String = listOf(p.pid, p.name, p.state, TalosMachine.cpuTime(p.cpuSeconds), memory(p), p.args).joinToString("\t")

/** The sockets of the machine: the listening ones, or every one when [all]. */
fun LazyListScope.sockets(state: Loaded<List<TalosSocket>>, open: Boolean, onToggle: () -> Unit, all: Boolean, onAll: (Boolean) -> Unit, retry: (() -> Unit)? = null) {
  val list = state.value
  item(key = "sockets") {
    FoldHeader(stringResource(R.string.machine_network), open, onToggle, list?.size.takeIf { open }, list.takeIf { open }?.let { l -> { l.joinToString("\n") { socketLine(it) } } })
  }
  if (!open) return
  item(key = "sockets-filter") {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Choice(!all, stringResource(R.string.machine_sockets_listening)) { onAll(false) }
      Choice(all, stringResource(R.string.machine_sockets_all)) { onAll(true) }
    }
  }
  if (state.error != null || list == null) item(key = "sockets-state") { StateLine(state, stringResource(R.string.machine_reading_sockets), fixes = talosFixes(retry)) }
  if (list?.isEmpty() == true) item(key = "sockets-none") { EmptyNote(stringResource(R.string.machine_no_sockets)) }
  // A socket has no id of its own, and two can share every field shown.
  items(list.orEmpty()) { s ->
    Selectable(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Row {
      Text(s.proto, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(48.dp))
      Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(s.local, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
          owner(s)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val detail = listOfNotNull(s.remote?.let { "→ $it" }, s.state.takeIf { it.isNotEmpty() }).joinToString(" · ")
        if (detail.isNotEmpty()) Text(detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary)
      }
    } }
  }
}

private fun owner(s: TalosSocket): String? = s.process?.let { name -> s.pid?.let { "$name ($it)" } ?: name }

private fun socketLine(s: TalosSocket): String = listOf(s.proto, s.local, s.remote ?: "", s.state, owner(s) ?: "").joinToString("\t")

/**
 * Mounts with their fill, the fullest first; one above 85 % is flagged. A mount opens its files. Those
 * in memory with room left ([TalosMount.idle]) come last, folded unless [memoryOpen].
 * A volume of Kubernetes is named by its claim, from [claims] (by volume name), else by its
 * volume: its kubelet path holds a pod UID and tells less.
 */
fun LazyListScope.mounts(state: Loaded<List<TalosMount>>, claims: Map<String, String>, memoryOpen: Boolean, onMemory: () -> Unit, retry: (() -> Unit)? = null, onOpen: (TalosMount) -> Unit) {
  val list = state.value
  val (memory, shown) = list.orEmpty().partition { it.idle }
  item(key = "mounts") {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.machine_mounts), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
      if (list != null) {
        CopyButton(stringResource(R.string.machine_mounts)) {
          list.joinToString("\n") { m -> listOfNotNull(m.mountedOn, m.filesystem, bytes(m.size.toDouble()), bytes(m.used.toDouble()), percent(m.fill), m.volume, claims[m.volume]).joinToString("\t") }
        }
      }
    }
  }
  if (state.error != null || list == null) item(key = "mounts-state") { StateLine(state, stringResource(R.string.machine_reading_mounts), fixes = talosFixes(retry)) }
  if (list?.isEmpty() == true) item(key = "mounts-none") { EmptyNote(stringResource(R.string.machine_no_mounts)) }
  items(shown, key = { "mount-" + it.mountedOn }) { m -> MountRow(m, claims[m.volume]) { onOpen(m) } }
  if (memory.isNotEmpty()) {
    item(key = "mounts-memory") { FoldHeader(stringResource(R.string.machine_mounts_memory), memoryOpen, onMemory, memory.size, copy = null) }
    if (memoryOpen) items(memory, key = { "mount-" + it.mountedOn }) { m -> MountRow(m, claim = null) { onOpen(m) } }
  }
}

@Composable
private fun MountRow(m: TalosMount, claim: String?, onOpen: () -> Unit) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(if (m.nearlyFull) Health.WARN else Health.OK)
    Column(Modifier.weight(1f)) {
      Text(claim ?: m.volume ?: m.mountedOn, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
      Text(
        listOfNotNull(m.volume.takeIf { claim != null }, m.filesystem, stringResource(R.string.machine_used_of, bytes(m.used.toDouble()), bytes(m.size.toDouble()))).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (m.nearlyFull) Text(stringResource(R.string.machine_mount_full), style = MaterialTheme.typography.bodySmall)
    }
    Text(percent(m.fill), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
  }
}
