package casa.nerds.lookout.ui.logs

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ContainerRole
import casa.nerds.lookout.kube.LogContainer
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** The last part of a pod name (`jclkh`, or the ordinal of a StatefulSet pod), which tells replicas apart. */
internal fun shortPod(pod: String) = pod.substringAfterLast('-')

/** The word a container carries after its name when it is not a regular container. */
private fun roleLabel(role: ContainerRole): Int? =
  when (role) {
    ContainerRole.REGULAR -> null
    ContainerRole.SIDECAR -> R.string.container_sidecar
    ContainerRole.INIT -> R.string.container_init
    ContainerRole.DEBUG -> R.string.container_debug
  }

/**
 * The color of the [i]th source of a log (a pod, or a container of a pod's log): the one place a
 * log picks its sources' colors, for its lines, its markers and the marks of its selector.
 */
@Composable
internal fun podColor(i: Int): Color = LookoutTheme.colors.series.let { it[i.coerceAtLeast(0) % it.size] }

/** The mark a source leads with: a glyph for one whose streams are down, else its color. */
@Composable
internal fun SourceMark(state: TailState?, color: Color) {
  when (state) {
    is TailState.Failed -> HealthGlyph(Health.WARN)
    // A container that ended well (a Job's run) is no failure: it keeps its color.
    is TailState.Ended -> if (endedWell(state.end)) Dot(color) else HealthGlyph(Health.FAIL)
    else -> Dot(color)
  }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(8.dp).background(color, Corners.pill))

/**
 * What a log reads, for its selector: the pods [shown] (followed, or found in a [history]) of
 * [all] its pods, [only] the one shown alone, why fewer are followed ([capped]), the containers
 * with the [choice] among them (null for All containers) and those [read], whether it is a pod's
 * own log ([podLog]: its containers take the colors), and how each stream stands ([states]).
 */
data class LogPicks(
  val shown: List<String>,
  val all: List<String>,
  val only: String?,
  val history: Boolean,
  val capped: String?,
  val containers: List<LogContainer>,
  val allContainers: List<String>,
  val choice: String?,
  val read: Set<String>,
  val podLog: Boolean,
  val states: Map<String, TailState>,
  val onPod: (String?) -> Unit,
  val onReadPod: (String) -> Unit,
  val onContainer: (String?) -> Unit,
)

/**
 * The pods and containers of a log, as [selector] says: the pods behind one chip, then the
 * containers, a chip each while they all fit the row ([ContainerPick.CHIPS]), else one chip that
 * opens their menu. No chip is ever cut by the edge. The list of pods and the menu are held here,
 * not by a chip: the row is laid out twice to find what fits, and one that stops fitting keeps
 * them open.
 */
@Composable
fun SourcePicker(selector: LogSelector, sources: LogPicks, modifier: Modifier = Modifier) {
  if (!selector.shown) return
  var pods by rememberSaveable { mutableStateOf(false) }
  val menu = remember { mutableStateOf(false) }
  val openPods = { pods = true }
  if (selector.containers != ContainerPick.CHIPS) PickerRow(selector, sources, openPods, menu, modifier)
  else
    SubcomposeLayout(modifier) { constraints ->
      val chips = subcompose("chips") { PickerRow(selector, sources, openPods, menu) }.single().measure(Constraints())
      // Whether they fit is decided on the chips at rest (all read, each with its mark) and room for a check, so a tap on one never turns the row into the menu.
      val rest = subcompose("rest") { PickerRow(selector, sources.copy(choice = null, read = sources.allContainers.toSet()), {}, menu) }.single().measure(Constraints())
      val row = if (rest.width + CHECK_ROOM.roundToPx() <= constraints.maxWidth) chips else subcompose("menu") { PickerRow(selector.copy(containers = ContainerPick.MENU), sources, openPods, menu) }.single().measure(constraints.copy(minWidth = 0))
      layout(row.width.coerceIn(constraints.minWidth, constraints.maxWidth), row.height) { row.placeRelative(0, 0) }
    }
  if (pods) PodsSheet(sources) { pods = false }
}

@Composable
private fun PickerRow(selector: LogSelector, s: LogPicks, openPods: () -> Unit, menu: MutableState<Boolean>, modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (selector.pods) PodsChip(s, openPods)
    when (selector.containers) {
      ContainerPick.NONE -> {}
      // At a large font the row is short of room even for two chips: the menu's chip gives way, with an ellipsis.
      ContainerPick.MENU -> ContainersChip(s, menu, Modifier.weight(1f, fill = false))
      ContainerPick.CHIPS -> {
        // No chip filled is all of them: a chip shows its container alone, a second tap all of them again.
        val several = s.allContainers.size > 1
        s.containers.forEach { c ->
          val selected = s.choice == c.name
          BarChip(
            selected = selected,
            onClick = { s.onContainer(if (selected && several) null else c.name) },
            // In a pod's log, read with the others: its color, or a glyph when its stream is down; with one shown alone, the glyph only. A workload's log colors its pods.
            mark = containerMark(s, c, several),
            // "Not checked" would say hidden while all of them show.
            state = if (!several) null else stringResource(if (s.choice == null) R.string.logs_container_shown else if (selected) R.string.logs_container_alone else R.string.logs_container_hidden),
            label = { ContainerLabel(c) },
          )
        }
      }
    }
  }
}

/** The mark of a container's chip in a pod's log of all its containers: its color while its lines are tagged, its glyph while its stream is down. */
private fun containerMark(s: LogPicks, c: LogContainer, several: Boolean): (@Composable () -> Unit)? {
  if (!s.podLog || c.name !in s.read || !several) return null
  val state = s.shown.singleOrNull()?.let { pod -> s.states[LogStream(pod, c.name).key] }
  val down = state is TailState.Failed || state is TailState.Ended && !endedWell(state.end)
  if (s.choice != null && !down) return null
  return { SourceMark(state, podColor(s.containers.indexOf(c))) }
}

/** The room a filled chip's check takes: its icon and the gap after it. */
private val CHECK_ROOM = 28.dp

@Composable
private fun ContainerLabel(c: LogContainer) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(c.name, fontFamily = Mono, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    roleLabel(c.role)?.let { Text(stringResource(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false) }
  }
}

/** The pods as one chip: how many are read with the mark of the worst, or the one shown alone. A tap opens their list. */
@Composable
private fun PodsChip(s: LogPicks, open: () -> Unit) {
  val worst = remember(s.states, s.shown) { s.shown.mapNotNull { podState(s.states, it) }.firstOrNull { it is TailState.Failed || it is TailState.Ended && !endedWell(it.end) } }
  // A pod deleted keeps its row and its color, and is not counted.
  val followed = if (s.history) s.shown.size else s.shown.count { it in s.all }
  val count = if (followed < s.all.size && !s.history) stringResource(R.string.logs_pods_followed, followed, s.all.size) else pluralStringResource(R.plurals.logs_pods_count, followed, followed)
  BarChip(
    selected = s.only != null,
    onClick = open,
    opens = stringResource(R.string.logs_pick_pods),
    // A screen reader hears the whole name of the pod shown alone.
    state = s.only ?: count,
    mark = worst?.let { { SourceMark(it, Color.Unspecified) } },
    label = { Text(s.only?.let(::shortPod) ?: count, fontFamily = if (s.only != null) Mono else null, maxLines = 1, softWrap = false) },
  )
}

/** Every pod with its mark, the one shown alone checked, then the pods not followed and why: a tap shows one alone, or follows it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PodsSheet(s: LogPicks, close: () -> Unit) {
  Sheet(onDismissRequest = close, sheetState = rememberSheetState()) {
    Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
      Text(stringResource(R.string.logs_pods_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
      s.capped?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp)) }
      val others = if (s.history) emptyList() else s.all.filter { it !in s.shown }
      LazyColumn(Modifier.padding(top = 8.dp)) {
        item(key = "all") {
          PodRow(pluralStringResource(if (others.isEmpty()) R.plurals.logs_pods_all else R.plurals.logs_pods_all_followed, s.shown.size, s.shown.size), mono = false, selected = s.only == null) {
            close()
            s.onPod(null)
          }
        }
        items(s.shown, key = { "pod-$it" }) { pod ->
          PodRow(pod, mono = true, selected = s.only == pod, mark = { SourceMark(podState(s.states, pod), podColor(s.shown.indexOf(pod))) }) {
            close()
            s.onPod(pod)
          }
        }
        if (others.isNotEmpty()) {
          item(key = "others") { SectionTitle(stringResource(R.string.logs_pods_not_followed), Modifier.padding(horizontal = 16.dp)) }
          items(others, key = { "other-$it" }) { pod ->
            PodRow(pod, mono = true, selected = false) {
              close()
              s.onReadPod(pod)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PodRow(name: String, mono: Boolean, selected: Boolean, mark: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
  ListRow(
    onClick = onClick,
    selected = selected,
    // The marks stand in one column, an empty one where a row has none.
    leading = { Box(Modifier.size(12.dp * LocalDensity.current.fontScale), contentAlignment = Alignment.Center) { mark?.invoke() } },
    trailing = if (selected) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.padding(end = 8.dp).size(20.dp)) } } else null,
  ) {
    Text(name, fontFamily = if (mono) Mono else null, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
  }
}

/** The containers as one chip, named by the one shown or All containers, that opens a short menu of them ([open]). */
@Composable
private fun ContainersChip(s: LogPicks, open: MutableState<Boolean>, modifier: Modifier) {
  val several = s.allContainers.size > 1
  val shown = s.choice ?: stringResource(R.string.logs_all_containers)
  // A menu of a row laid out again as chips closes: it is not reopened by the next turn to the menu.
  DisposableEffect(Unit) { onDispose { open.value = false } }
  Box(modifier) {
    BarChip(
      selected = s.choice != null && several,
      onClick = { open.value = true },
      opens = stringResource(R.string.logs_pick_containers),
      state = shown,
      label = { Text(shown, fontFamily = if (s.choice != null) Mono else null, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
    )
    DropdownMenu(expanded = open.value, onDismissRequest = { open.value = false }) {
      if (several) ContainerItem({ Text(stringResource(R.string.logs_all_containers)) }, selected = s.choice == null) {
        open.value = false
        s.onContainer(null)
      }
      s.containers.forEach { c ->
        ContainerItem({ ContainerLabel(c) }, selected = s.choice == c.name) {
          open.value = false
          s.onContainer(c.name)
        }
      }
    }
  }
}

@Composable
private fun ContainerItem(text: @Composable () -> Unit, selected: Boolean, onClick: () -> Unit) {
  DropdownMenuItem(
    text = text,
    onClick = onClick,
    trailingIcon = if (selected) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
  )
}
