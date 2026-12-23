package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoManaged
import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.ArgoOrphans
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * The orphans of [app] as Lookout finds them, only while Argo CD warns of some: the names and
 * owners of every kind an orphan may be in the app's namespace ([ArgoManaged.orphanKinds]),
 * every app and the app's AppProject (its ignore list) are read for them then, and not on the
 * page of an app without the warning. Null while any of them is read, or without the warning. Worked
 * out again when what they depend on changes, not at each change of the app's status.
 */
@Composable
fun rememberArgoOrphans(app: ArgoApp?): ArgoOrphans? {
  if (app == null || !ArgoManaged.warnsOfOrphans(app)) return null
  val namespace = Argo.localNamespace(app) ?: return ArgoOrphans(emptyList(), ignoresRead = true)
  val lookout = LocalContext.current.applicationContext as LookoutApplication
  val cluster = lookout.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val data = lookout.data(cluster)
  val index = rememberRead("argo-orphan-index|$namespace", ClusterData.SLOW_POLL) { namespaceIndex(namespace) }?.collectOnPage()?.value?.value
  val apps = data.argoRead.collectOnPage().value.value?.of(ArgoModule)?.apps
  // The same read as the Overview's project row: one request for both.
  val projectName = app.spec.project
  val project: Loaded<JsonObject?> =
    rememberRead("argo-project|$projectName") { if (projectName.isEmpty()) null else versionOf(ArgoProjects.GROUP, ArgoProjects.KIND)?.let { kube().raw(ArgoProjects.namedPath(it, projectName)) } }
      ?.collectOnPage()
      ?.value ?: Loaded()
  // Null until the project read answers: ignored objects are not orphans meanwhile.
  val ignores = ArgoProjects.orphanIgnores(project, projectName, app.metadata.namespace)
  // What the orphans depend on in the app: what it manages, not how its sync goes.
  val owned = app.status.resources.map { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }
  val orphans by
    produceState<ArgoOrphans?>(null, namespace, owned, index, apps, ignores) {
      value =
        if (index == null || apps == null || ignores == null) null
        else withContext(Dispatchers.Default) { ArgoOrphans(ArgoManaged.orphans(app, apps, index, ignores.entries), ignoresRead = ignores.read) }
    }
  return orphans
}

/** The objects of [namespace] of every kind an orphan may be; a kind the cluster does not serve, or that the credentials may not list there, is left out. */
private suspend fun Clients.namespaceIndex(namespace: String): List<IndexedObject> {
  val kube = kube()
  // A built-in kind of an integration is read at the version Lookout knows that the cluster serves.
  val kinds = ArgoManaged.orphanKinds.mapNotNull { t -> if (KnownVersions.of(t.group, t.kind) == null) t else runCatching { versionOf(t.group, t.kind) }.getOrNull()?.let { t.copy(version = it) } }
  val results = coroutineScope { kinds.map { type -> async { runCatching { kube.listMetadata(type, namespace) } } }.awaitAll() }
  // Every list failing is a failure of the read, not a namespace without orphans.
  if (results.isNotEmpty() && results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
  return results.flatMap { it.getOrDefault(emptyList()) }
}
