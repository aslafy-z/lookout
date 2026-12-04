package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** How a source (a pod of a workload) is tagged on its lines. */
class LogSources(val label: (String) -> String, val color: @Composable (String) -> Color)

/**
 * The one log view of the app, for kubelet logs, Talos service logs and kernel messages alike:
 * a filter (regex allowed) that counts errors, lines with their time and source, error lines
 * highlighted, and Follow when the source can stream. It opens on the newest line, at the
 * bottom, and new lines keep it there; a reader scrolled up keeps the lines they read in place.
 */
@Composable
fun LogPane(
  lines: List<LogLine>,
  filter: String,
  onFilter: (String) -> Unit,
  loading: Boolean,
  error: String?,
  follow: Boolean,
  onFollow: (() -> Unit)?,
  modifier: Modifier = Modifier,
  sources: LogSources? = null,
  followEnabled: Boolean = true,
) {
  var errorsOnly by rememberSaveable { mutableStateOf(false) }
  // JSON and logfmt lines are read into level, message and fields unless the reader asks for raw.
  var raw by rememberSaveable { mutableStateOf(false) }
  val structured = remember(lines) { lines.takeLast(200).any { StructuredLog.parse(it.text) != null } }
  val readable = remember(lines, raw, structured) { if (structured && !raw) lines.map(StructuredLog::apply) else lines }
  val matching = LogLine.filter(readable, filter)
  val errors = matching.count { it.isError }
  val shown = if (errorsOnly) matching.filter { it.isError } else matching
  val newestFirst = shown.asReversed()
  val list = rememberLazyListState()
  // The list is laid out from the bottom, so item 0 is the newest line. Lines coming in while
  // the reader is scrolled up shift the indexes by as many: the position is moved with them.
  val newest = remember { mutableStateOf<LogLine?>(null) }
  LaunchedEffect(shown) {
    val before = newest.value
    newest.value = shown.lastOrNull()
    if (before == null || list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
    val at = shown.lastIndexOf(before)
    val added = if (at < 0) 0 else shown.lastIndex - at
    if (added > 0) list.scrollToItem(list.firstVisibleItemIndex + added, list.firstVisibleItemScrollOffset)
  }
  LaunchedEffect(follow) { if (follow && shown.isNotEmpty()) list.scrollToItem(0) }

  Column(modifier) {
    OutlinedTextField(
      value = filter,
      onValueChange = onFilter,
      label = { Text(stringResource(R.string.logs_filter)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FilterChip(
        selected = errorsOnly,
        onClick = { errorsOnly = !errorsOnly },
        label = { Text(if (errors > 0) pluralStringResource(R.plurals.logs_errors_only, errors, errors) else stringResource(R.string.logs_errors_none)) },
        enabled = errors > 0 || errorsOnly,
      )
      if (structured) FilterChip(selected = !raw, onClick = { raw = !raw }, label = { Text(stringResource(R.string.logs_structured)) })
      Spacer(Modifier.weight(1f))
      // The lines as filtered on screen, oldest first, as a terminal would print them.
      CopyButton(stringResource(R.string.logs_lines)) { shown.joinToString("\n") { l -> listOfNotNull(l.time, l.source, l.text).joinToString(" ") } }
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
      when {
        error != null && shown.isEmpty() -> Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        loading && shown.isEmpty() -> LinearProgressIndicator(Modifier.fillMaxWidth())
        shown.isEmpty() -> Text(stringResource(R.string.logs_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        else ->
          LazyColumn(state = list, modifier = Modifier.fillMaxSize(), reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
            itemsIndexed(newestFirst) { _, line ->
              Row(
                Modifier.fillMaxWidth().background(if (line.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLowest).padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                if (line.time != null) Text(line.time, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.width(64.dp))
                if (line.source != null && sources != null) {
                  Text(sources.label(line.source), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = sources.color(line.source), maxLines = 1, modifier = Modifier.width(56.dp))
                }
                Text(line.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = if (line.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
              }
            }
          }
      }
      // A failure after lines arrived (a dropped stream) stays readable above them.
      if (error != null && shown.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (onFollow != null) {
      Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
        Button(onClick = onFollow, enabled = followEnabled) { Text(stringResource(if (follow) R.string.logs_stop else R.string.logs_follow)) }
      }
    }
  }
}
