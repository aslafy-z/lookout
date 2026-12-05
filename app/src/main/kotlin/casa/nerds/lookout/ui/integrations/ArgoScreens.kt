package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.IntegrationWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.launch

private fun ArgoApp.rank(): Int = when {
  health == "Degraded" || health == "Missing" -> 0
  sync == "OutOfSync" -> 1
  health == "Progressing" -> 2
  else -> 3
}

@Composable
fun ArgoAppsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val apps = app.data(cluster).argoApps
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.argo_title), null, onBack)
    WhenOn(IntegrationKind.ARGO_CD) { LoadContent(apps) { apps ->
      val sorted = apps.sortedWith(compareBy<ArgoApp> { it.rank() }.thenBy { it.metadata.name })
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text(stringResource(R.string.argo_summary, apps.size, apps.count { it.rank() < 3 }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(sorted, key = { it.metadata.namespace + "/" + it.metadata.name }) { a ->
          Surface(onClick = { navigate(ArgoAppKey(a.metadata.namespace, a.metadata.name)) }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(a.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
              StatusPill(a.sync, healthOf(a.sync))
              StatusPill(a.health, healthOf(a.health))
            }
          }
        }
      }
    } }
  }
}

@Composable
fun ArgoAppScreen(key: ArgoAppKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val argoApp =
    rememberRead("argo-app|${key.namespace}/${key.name}") {
      kube().get(IntegrationWrites.argoPath(key.namespace, key.name), ArgoApp.serializer())
    }
  val current = argoApp?.let { it.state.collectAsStateWithLifecycle().value.value }
  var pending by remember { mutableStateOf<WriteAction?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.name, stringResource(R.string.argo_app_subtitle), onBack)
    WhenOn(IntegrationKind.ARGO_CD) { Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f)) { ArgoAppContent(argoApp, navigate) }
    // The actions sit at the bottom, under the thumb.
    if (current != null) {
      notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp)) }
      Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (current.busy) {
          Button(onClick = { pending = WriteAction.ArgoTerminate(key.namespace, key.name) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.write_argo_terminate)) }
        } else {
          // An app with several sources has a revision per source: Argo CD takes each source's own.
          val revision = if (current.spec.sources.isEmpty()) current.spec.source?.targetRevision else null
          Button(onClick = { pending = WriteAction.ArgoSync(key.namespace, key.name, revision, current.spec.syncPolicy?.syncOptions.orEmpty()) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.write_argo_sync))
          }
        }
        OutlinedButton(onClick = { pending = WriteAction.ArgoRefresh(key.namespace, key.name, hard = false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.write_argo_refresh)) }
        OutlinedButton(onClick = { pending = WriteAction.ArgoRefresh(key.namespace, key.name, hard = true) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.write_argo_hard_refresh)) }
      }
    }
    } }
  }
  val action = pending
  // Every write goes through the cluster's data layer, which refuses it on a read-only cluster.
  val data = cluster?.let { app.data(it) }
  if (action != null && data != null) {
    ConfirmWrite(action, cluster.context, null, data::write) { message ->
      pending = null
      if (message != null) {
        notice = message
        scope.launch { argoApp?.refresh(Priority.USER) }
      }
    }
  }
}

@Composable
private fun ArgoAppContent(argoApp: Resource<ArgoApp>?, navigate: (NavKey) -> Unit) {
  LoadContent(argoApp) { a ->
    val now = Instant.now()
    val source = a.spec.source ?: a.spec.sources.firstOrNull()
    val resources = a.status.resources.sortedBy { r -> healthOf(r.health?.status).let { if (it == Health.OK) 2 else if (r.status == "OutOfSync") 1 else 0 } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          StatusPill(a.sync, healthOf(a.sync))
          StatusPill(a.health, healthOf(a.health))
          if (a.autoSync) StatusPill(stringResource(R.string.argo_auto_sync), Health.PENDING)
        }
      }
      if (source != null) {
        item {
          Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
              Text(source.repoURL, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
              Text(listOfNotNull(source.path ?: source.chart, source.targetRevision, a.status.sync.revision?.take(7)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
      a.status.operationState?.let { op ->
        item { Text(stringResource(R.string.argo_last_op, op.phase.orEmpty(), op.message.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      item { Text(stringResource(R.string.argo_resources, resources.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
      items(resources, key = { "${it.group}/${it.kind}/${it.namespace}/${it.name}" }) { r ->
        Surface(
          onClick = { navigate(ObjectKey(r.kind, r.namespace, r.name, r.group.ifEmpty { null })) },
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HealthGlyph(r.health?.status?.let(::healthOf) ?: if (r.status == "OutOfSync") Health.WARN else Health.OK)
            Text(r.kind, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(r.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            if (r.status == "OutOfSync") Text("OutOfSync", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
          }
        }
      }
      if (a.status.history.isNotEmpty()) {
        item { Text(stringResource(R.string.argo_history), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        items(a.status.history.sortedByDescending { it.id }.take(5), key = { "h-${it.id}" }) { h ->
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(h.revision?.take(7).orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
            Text(ago(h.deployedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      if (a.autoSync) item { Text(stringResource(R.string.argo_rollback_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)) }
    }
  }
}
