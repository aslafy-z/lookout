package casa.nerds.lookout.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.theme.Mono

/** [onBack] is null when Search is a tab, with nothing behind it. */
@Composable
fun SearchScreen(initial: String, onBack: (() -> Unit)?, navigate: (NavKey) -> Unit, active: Boolean = true) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val viewModel: SearchViewModel = viewModel { SearchViewModel(app).apply { query.value = initial } }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val recents by app.recents.recents.collectAsStateWithLifecycle()
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val focus = remember { FocusRequester() }
  // Text set by a chip or handed over by another screen puts the cursor at its end.
  var field by remember { mutableStateOf(TextFieldValue(state.query, TextRange(state.query.length))) }
  LaunchedEffect(state.query) { if (field.text != state.query) field = TextFieldValue(state.query, TextRange(state.query.length)) }
  // As a tab, the field takes the keyboard only once the swipe has settled on Search.
  val focusManager = LocalFocusManager.current
  LaunchedEffect(active) { if (active) focus.requestFocus() else focusManager.clearFocus() }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
        else Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.padding(start = 16.dp, end = 4.dp))
        TextField(
          value = field,
          onValueChange = {
            field = it
            viewModel.query.value = it.text
          },
          placeholder = { Text(stringResource(R.string.search_placeholder)) },
          singleLine = true,
          colors =
            TextFieldDefaults.colors(
              focusedContainerColor = Color.Transparent,
              unfocusedContainerColor = Color.Transparent,
              focusedIndicatorColor = Color.Transparent,
              unfocusedIndicatorColor = Color.Transparent,
            ),
          modifier = Modifier.weight(1f).focusRequester(focus),
        )
      }
    }
    if (state.indexing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    state.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }

    if (state.query.isBlank()) {
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
          Text(
            if (state.indexing) stringResource(R.string.search_indexing, state.cluster.orEmpty())
            else stringResource(R.string.search_indexed, state.indexed, state.cluster.orEmpty()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (pins.isNotEmpty()) item { Text(stringResource(R.string.search_pinned), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        items(pins, key = { "p-$it" }) { key -> Row1(key.kind, key.name, key.namespace) { navigate(key) } }
        if (recents.isNotEmpty()) item { Text(stringResource(R.string.search_recent), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        items(recents.filter { it !in pins }, key = { "r-$it" }) { key -> Row1(key.kind, key.name, key.namespace) { navigate(key) } }
        item { Text(stringResource(R.string.search_narrow), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp)) }
        item {
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("is:failing", "on:", "ns:", "deploy/", "pod/", "svc/", "app=", "kind:").forEach { token ->
              AssistChip(onClick = { viewModel.query.value = token }, label = { Text(token, fontFamily = Mono) })
            }
          }
        }
        item { Text(stringResource(R.string.search_paste_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
      }
    } else {
      if (state.completions.isNotEmpty()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(state.completions, key = { "c-$it" }) { token ->
            AssistChip(onClick = { viewModel.query.value = Search.complete(state.query, token) }, label = { Text(token, fontFamily = Mono) })
          }
        }
      }
      if (state.kindCounts.size > 1) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item { FilterChip(selected = state.kindFilter == null, onClick = { viewModel.kindFilter.value = null }, label = { Text(stringResource(R.string.search_all, state.kindCounts.sumOf { it.second })) }) }
          items(state.kindCounts, key = { it.first }) { (kind, count) ->
            FilterChip(selected = state.kindFilter == kind, onClick = { viewModel.kindFilter.value = if (state.kindFilter == kind) null else kind }, label = { Text("$kind $count") })
          }
        }
      }
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!state.indexing && state.hits.isEmpty()) item { Text(stringResource(R.string.search_none), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        state.hits.firstOrNull()?.let { best -> item(key = "best") { BestHit(best, navigate) } }
        items(state.hits.drop(1), key = { "${it.obj.kind}/${it.obj.namespace}/${it.obj.name}" }) { hit ->
          Row1(hit.obj.kind, hit.obj.name, hit.obj.namespace, hit) { navigate(ObjectKey(hit.obj.kind, hit.obj.namespace, hit.obj.name)) }
        }
      }
    }
  }
}

@Composable
private fun highlighted(name: String, hit: SearchHit?) = buildAnnotatedString {
  val r = hit?.matched
  if (r == null || r.last >= name.length) {
    append(name)
    return@buildAnnotatedString
  }
  append(name.substring(0, r.first))
  withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)) { append(name.substring(r.first, r.last + 1)) }
  append(name.substring(r.last + 1))
}

@Composable
private fun BestHit(hit: SearchHit, navigate: (NavKey) -> Unit) {
  val o = hit.obj
  val key = ObjectKey(o.kind, o.namespace, o.name)
  Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Surface(onClick = { navigate(key) }, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
          Text(highlighted(o.name, hit), fontFamily = Mono, style = MaterialTheme.typography.titleLarge)
          Text(listOfNotNull(o.kind, o.namespace, o.node?.let { "on $it" }, o.problem).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = { navigate(key) }, label = { Text(stringResource(R.string.now_open)) })
        if (o.kind == "Pod" && o.namespace != null) AssistChip(onClick = { navigate(LogsKey(o.namespace, o.name)) }, label = { Text(stringResource(R.string.now_logs)) })
      }
    }
  }
}

@Composable
private fun Row1(kind: String, name: String, namespace: String?, hit: SearchHit? = null, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
    Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(SHORT[kind] ?: kind.lowercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
      Column(Modifier.weight(1f)) {
        Text(highlighted(name, hit), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        val where = listOfNotNull(namespace, hit?.obj?.node?.let { "on $it" }).joinToString(" · ")
        if (where.isNotEmpty()) Text(where, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      hit?.obj?.problem?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
    }
  }
}

private val SHORT =
  mapOf("Namespace" to "ns", "Deployment" to "deploy", "StatefulSet" to "sts", "DaemonSet" to "ds", "Service" to "svc", "ConfigMap" to "cm", "PersistentVolumeClaim" to "pvc", "HTTPRoute" to "route", "CronJob" to "cronjob")
