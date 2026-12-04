package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** How a source (a pod of a workload) is tagged on its lines. */
class LogSources(val label: (String) -> String, val color: @Composable (String) -> Color)

/**
 * The one log view of the app, for kubelet logs, Talos service logs and kernel messages alike:
 * a filter (regex allowed) that counts errors, lines with their time and source, error lines
 * highlighted, kept scrolled to the end, and Follow when the source can stream.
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
  val shown = LogLine.filter(lines, filter)
  val list = rememberLazyListState()
  LaunchedEffect(shown.size, follow) { if (shown.isNotEmpty()) list.scrollToItem(shown.lastIndex) }

  Column(modifier) {
    OutlinedTextField(
      value = filter,
      onValueChange = onFilter,
      label = { Text(stringResource(R.string.logs_filter)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      trailingIcon = {
        val errors = shown.count { it.isError }
        if (errors > 0) Text(pluralStringResource(R.plurals.logs_errors, errors, errors), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(end = 12.dp))
      },
    )
    Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
      when {
        error != null && shown.isEmpty() -> Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        loading && shown.isEmpty() -> LinearProgressIndicator(Modifier.fillMaxWidth())
        shown.isEmpty() -> Text(stringResource(R.string.logs_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        else ->
          LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            itemsIndexed(shown) { _, line ->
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
