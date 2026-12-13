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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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
 * The one way to choose a span of time, for the charts of a panel and for a log's history: a
 * button that names the window, its menu of the last 5 min to 7 d, and "Pick a window…" for a
 * day and its clock times. A chart narrows it further by a long press and a drag across it.
 * While a window with an end is shown, [back] returns to the last window picked before it.
 */
@Composable
fun RangeBar(window: MetricWindow, onPick: (MetricWindow) -> Unit, back: MetricWindow?, modifier: Modifier = Modifier, hint: Boolean = true) {
  var open by remember { mutableStateOf(false) }
  var picking by rememberSaveable { mutableStateOf(false) }
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Box {
      FilledTonalButton(onClick = { open = true }, contentPadding = RANGE_PADDING) {
        Icon(painterResource(R.drawable.ic_history), contentDescription = null, modifier = Modifier.size(20.dp))
        Text(windowName(window), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp).widthIn(max = 220.dp))
        Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(20.dp).rotate(90f))
      }
      DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        RangeItems(window, close = { open = false }, onPick = onPick, onPickWindow = { picking = true })
        if (hint) Text(stringResource(R.string.range_zoom_hint), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 240.dp))
      }
    }
    if (!window.last && back != null) TextButton(onClick = { onPick(back) }) { Text(stringResource(R.string.range_back, back.label), maxLines = 1, overflow = TextOverflow.Ellipsis) }
  }
  if (picking) PickWindowDialog(window, onDismiss = { picking = false }) { onPick(it) }
}

/** The choices of a window, in a menu: the last ones, then "Pick a window…". */
@Composable
fun RangeItems(window: MetricWindow?, close: () -> Unit, onPick: (MetricWindow) -> Unit, onPickWindow: () -> Unit) {
  MetricWindow.entries.forEach { w ->
    DropdownMenuItem(
      text = { Text(stringResource(R.string.logs_history_window, w.label)) },
      onClick = {
        close()
        onPick(w)
      },
      trailingIcon = if (window == w) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
    )
  }
  HorizontalDivider()
  DropdownMenuItem(
    text = { Text(if (window != null && !window.last) stringResource(R.string.range_picked, window.label) else stringResource(R.string.range_pick)) },
    onClick = {
      close()
      onPickWindow()
    },
    trailingIcon = if (window != null && !window.last) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
  )
}

/**
 * A day and two clock times, from and to, in the zone of the phone. A "to" at or before "from"
 * ends on the next day, so a night can be picked. The window never ends past now.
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
  PaneDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        onClick = {
          val date = LocalDate.ofEpochDay(day)
          val a = date.atTime(LocalTime.of(from.hour, from.minute)).atZone(zone).toInstant()
          var b = date.atTime(LocalTime.of(to.hour, to.minute)).atZone(zone).toInstant()
          if (!b.isAfter(a)) b = b.plus(Duration.ofDays(1))
          onDismiss()
          onPick(MetricWindow.between(a, b))
        }
      ) {
        Text(stringResource(R.string.range_show))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.range_cancel)) } },
    title = { Text(stringResource(R.string.range_pick_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.range_day), style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 56.dp))
          OutlinedButton(onClick = { choosingDay = true }) { Text(DAY.format(LocalDate.ofEpochDay(day))) }
        }
        Text(stringResource(R.string.range_from), style = MaterialTheme.typography.labelLarge)
        TimeInput(from)
        Text(stringResource(R.string.range_to), style = MaterialTheme.typography.labelLarge)
        TimeInput(to)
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

private val RANGE_PADDING = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp)
