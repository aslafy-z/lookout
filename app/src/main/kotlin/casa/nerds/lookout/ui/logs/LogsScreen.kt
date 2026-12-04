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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Color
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

/** The last part of a pod name (`jclkh`, or the ordinal of a StatefulSet pod), which tells replicas apart. */
private fun shortPod(pod: String) = pod.substringAfterLast('-')

@Composable
private fun podColor(i: Int): Color = LookoutTheme.colors.series.let { it[i.coerceAtLeast(0) % it.size] }

@Composable
fun LogsScreen(key: LogsKey, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val viewModel: LogsViewModel = viewModel(key = key.toString()) { LogsViewModel(app, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
      Column(Modifier.weight(1f)) {
        Text(key.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        val what = if (state.pods.size > 1) pluralStringResource(R.plurals.logs_pods, state.pods.size, key.kind, state.pods.size) else null
        Text(listOfNotNull(what, key.namespace, state.container).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
      if (state.pods.size > 1) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item { FilterChip(selected = state.onlyPod == null, onClick = { viewModel.onlyPod(null) }, label = { Text(stringResource(R.string.logs_all_pods)) }) }
          items(state.pods, key = { it }) { pod ->
            FilterChip(
              selected = state.onlyPod == pod,
              onClick = { viewModel.onlyPod(if (state.onlyPod == pod) null else pod) },
              leadingIcon = { Box(Modifier.size(8.dp).background(podColor(state.pods.indexOf(pod)), CircleShape)) },
              label = { Text(shortPod(pod), fontFamily = Mono) },
            )
          }
        }
      }
      if (state.containers.size > 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          state.containers.forEach { c -> TextButton(onClick = { viewModel.pickContainer(c) }) { Text(c, fontFamily = Mono, color = if (c == state.container) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
      }
    }
    LogPane(
      lines = state.fromPod,
      filter = state.filter,
      onFilter = viewModel::setFilter,
      loading = state.loading,
      error = state.error,
      follow = state.follow,
      onFollow = viewModel::toggleFollow,
      followEnabled = !state.previous,
      sources = if (state.pods.size > 1 && state.onlyPod == null) LogSources(::shortPod) { podColor(state.pods.indexOf(it)) } else null,
      modifier = Modifier.weight(1f),
    )
  }
}
