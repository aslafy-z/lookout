package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Keeps a window across a configuration change: its length, and its end when it has one. */
val WindowSaver: Saver<MetricWindow, List<Long>> =
  Saver(save = { listOf(it.duration.seconds, it.end?.epochSecond ?: -1L) }, restore = { (seconds, end) -> MetricWindow(Duration.ofSeconds(seconds), end.takeIf { it >= 0 }?.let(Instant::ofEpochSecond)) })

/** The window as a choice names it: "Last 1 h", or its clock times. */
@Composable
fun windowName(window: MetricWindow): String = if (window.last) stringResource(R.string.logs_history_window, window.label) else window.label

/** The window inside a sentence: "the last 1 h", or its clock times. */
@Composable
fun windowPhrase(window: MetricWindow): String = if (window.last) stringResource(R.string.window_the_last, window.label) else window.label

/**
 * The one way to choose a span of time, for the charts of a panel and for a log's history: the
 * windows of [MetricWindow.chips] one tap away, as many as the width holds, and a menu beside
 * them with the rest (5 and 30 min) and "Pick a window…" for a day and its clock times. The
 * menu's chip is selected, and names the window, while the window shown is one of its own. A
 * chart narrows the window further by a long press and a drag across it ([hint]). While a window
 * with an end is shown, [back] returns to the last window up to now picked before it.
 */
@Composable
fun RangeBar(window: MetricWindow, onPick: (MetricWindow) -> Unit, back: MetricWindow?, modifier: Modifier = Modifier, hint: Boolean = true) {
  var picking by rememberSaveable { mutableStateOf(false) }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    SubcomposeLayout { constraints ->
      val loose = constraints.copy(minWidth = 0, minHeight = 0)
      val gap = 8.dp.roundToPx()
      val chips = subcompose("chips") { MetricWindow.chips.forEach { w -> FilterChip(selected = w == window, onClick = { onPick(w) }, label = { Text(w.label, maxLines = 1) }) } }.map { it.measure(loose) }
      // The menu's chip measured as it will be with every chip held, then with none: the room it takes either way.
      val probe = subcompose("probe") { MoreChip(window, MetricWindow.entries.filter { it !in MetricWindow.chips }, onPick, hint) { picking = true } }.first().measure(loose)
      val room = constraints.maxWidth - probe.width - gap
      // The chips in their order while they fit; the longest windows go to the menu first.
      var used = 0
      val shown = mutableListOf<Int>()
      for (i in chips.indices) {
        val width = used + (if (shown.isEmpty()) 0 else gap) + chips[i].width
        if (width > room) break
        used = width
        shown += i
      }
      val hidden = MetricWindow.chips.filterIndexed { i, _ -> i !in shown }
      val rest = MetricWindow.entries.filter { it !in MetricWindow.chips || it in hidden }
      val more = subcompose("more") { MoreChip(window, rest, onPick, hint) { picking = true } }.first().measure(loose.copy(maxWidth = (constraints.maxWidth - used - if (shown.isEmpty()) 0 else gap).coerceAtLeast(0)))
      val height = (shown.map { chips[it].height } + more.height).max()
      layout(constraints.maxWidth.takeIf { it != Constraints.Infinity } ?: (used + gap + more.width), height) {
        var x = 0
        shown.forEach { i ->
          chips[i].placeRelative(x, (height - chips[i].height) / 2)
          x += chips[i].width + gap
        }
        more.placeRelative(x, (height - more.height) / 2)
      }
    }
    if (!window.last && back != null) TextButton(onClick = { onPick(back) }) { Text(stringResource(R.string.range_back, back.label), maxLines = 1, overflow = TextOverflow.Ellipsis) }
  }
  if (picking) PickWindowDialog(window, onDismiss = { picking = false }) { onPick(it) }
}

/**
 * The chip that opens the menu of the windows not on a chip of their own ([rest]) and "Pick a
 * window…". It is selected and names the window when the window shown is not on a chip.
 */
@Composable
private fun MoreChip(window: MetricWindow, rest: List<MetricWindow>, onPick: (MetricWindow) -> Unit, hint: Boolean, onPickWindow: () -> Unit) {
  var open by remember { mutableStateOf(false) }
  val own = window !in MetricWindow.chips || window in rest
  Box {
    // It opens a menu: told as one, not as a chip to toggle.
    FilterChip(
      selected = own,
      onClick = { open = true },
      modifier = Modifier.semantics { role = Role.DropdownList },
      label = { Text(if (own) window.label else stringResource(R.string.range_more), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) },
      trailingIcon = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(20.dp).rotate(90f)) },
    )
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      RangeItems(window, rest, close = { open = false }, onPick = onPick, onPickWindow = onPickWindow)
      if (hint) Text(stringResource(R.string.range_zoom_hint), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 240.dp))
    }
  }
}

/** The choices of a window, in a menu: [offered] (all of them by default), then "Pick a window…". */
@Composable
fun RangeItems(window: MetricWindow?, offered: List<MetricWindow> = MetricWindow.entries, close: () -> Unit, onPick: (MetricWindow) -> Unit, onPickWindow: () -> Unit) {
  val picked = window != null && !window.last
  offered.forEach { w ->
    DropdownMenuItem(
      text = { Text(stringResource(R.string.logs_history_window, w.label)) },
      onClick = {
        close()
        onPick(w)
      },
      trailingIcon = if (window == w) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
    )
  }
  if (offered.isNotEmpty()) HorizontalDivider()
  DropdownMenuItem(
    text = { Text(if (picked) stringResource(R.string.range_picked, window!!.label) else stringResource(R.string.range_pick)) },
    onClick = {
      close()
      onPickWindow()
    },
    trailingIcon = if (picked) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
  )
}

/**
 * A day and two clock times, from and to, in the zone of the phone ([MetricWindow.picked]: a
 * "to" at or before "from" ends on the next day). The window never ends past now, and one that
 * starts later cannot be shown: Show waits, with why under the times.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickWindowDialog(window: MetricWindow, onDismiss: () -> Unit, onPick: (MetricWindow) -> Unit) {
  val zone = ZoneId.systemDefault()
  val now = remember { Instant.now() }
  val start = window.startAt(now).atZone(zone)
  val end = window.endAt(now).atZone(zone)
  var day by rememberSaveable { mutableStateOf(start.toLocalDate().toEpochDay()) }
  var choosingDay by remember { mutableStateOf(false) }
  val from = rememberTimePickerState(start.hour, start.minute, is24Hour = true)
  val to = rememberTimePickerState(end.hour, end.minute, is24Hour = true)
  val chosen = MetricWindow.picked(LocalDate.ofEpochDay(day), LocalTime.of(from.hour, from.minute), LocalTime.of(to.hour, to.minute), zone)
  PaneDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        enabled = chosen != null,
        onClick = {
          onDismiss()
          chosen?.let(onPick)
        },
      ) {
        Text(stringResource(R.string.range_show))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.range_cancel)) } },
    title = { Text(stringResource(R.string.range_pick_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
          OutlinedButton(onClick = { choosingDay = true }) { Text(stringResource(R.string.range_day, DAY.format(LocalDate.ofEpochDay(day)))) }
        }
        Text(stringResource(R.string.range_from), style = MaterialTheme.typography.labelLarge)
        TimeInput(from)
        Text(stringResource(R.string.range_to), style = MaterialTheme.typography.labelLarge)
        TimeInput(to)
        if (chosen == null) Text(stringResource(R.string.range_starts_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    },
  )
  if (choosingDay) {
    val today = now.atZone(zone).toLocalDate()
    val picker =
      rememberDatePickerState(
        initialSelectedDateMillis = LocalDate.ofEpochDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates =
          object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean = !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isAfter(today)
          },
      )
    DatePickerDialog(
      onDismissRequest = { choosingDay = false },
      confirmButton = {
        TextButton(
          onClick = {
            picker.selectedDateMillis?.let { day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
            choosingDay = false
          }
        ) {
          Text(stringResource(R.string.range_show))
        }
      },
      dismissButton = { TextButton(onClick = { choosingDay = false }) { Text(stringResource(R.string.range_cancel)) } },
    ) {
      DatePicker(picker)
    }
  }
}

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
