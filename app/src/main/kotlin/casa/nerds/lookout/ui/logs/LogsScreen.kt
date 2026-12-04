package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

@Composable
fun LogsScreen(key: LogsKey, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val viewModel: LogsViewModel = viewModel(key = key.toString()) { LogsViewModel(app, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val list = rememberLazyListState()
  val shown = state.shown

  LaunchedEffect(shown.size, state.follow) { if (shown.isNotEmpty()) list.scrollToItem(shown.lastIndex) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
      Column(Modifier.weight(1f)) {
        Text(key.pod, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Text("${key.namespace} · ${state.container.orEmpty()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(selected = !state.previous, onClick = { viewModel.setPrevious(false) }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
          Text(stringResource(R.string.logs_current))
        }
        SegmentedButton(selected = state.previous, onClick = { viewModel.setPrevious(true) }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
          Text(stringResource(R.string.logs_previous))
        }
      }
      if (state.containers.size > 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          state.containers.forEach { c -> TextButton(onClick = { viewModel.pickContainer(c) }) { Text(c, fontFamily = Mono, color = if (c == state.container) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
      }
      OutlinedTextField(
        value = state.filter,
        onValueChange = viewModel::setFilter,
        label = { Text(stringResource(R.string.logs_filter)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        trailingIcon = {
          val errors = shown.count { it.isError }
          if (errors > 0) Text(pluralStringResource(R.plurals.logs_errors, errors, errors), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(end = 12.dp))
        },
      )
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
      when {
        state.error != null -> Text(state.error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        !state.loading && shown.isEmpty() -> Text(stringResource(R.string.logs_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        else ->
          LazyColumn(state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
            itemsIndexed(shown) { _, line ->
              Row(
                Modifier.fillMaxWidth().background(if (line.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLowest).padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                if (line.time != null) Text(line.time, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.width(64.dp))
                Text(line.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = if (line.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
              }
            }
          }
      }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
      Button(onClick = viewModel::toggleFollow, enabled = !state.previous) {
        Text(stringResource(if (state.follow) R.string.logs_stop else R.string.logs_follow))
      }
    }
  }
}
