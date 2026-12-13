package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoManaged
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * The orphans of [app] as Lookout finds them, only while Argo CD warns of some: the cluster's
 * metadata index (Search's), every app and the app's AppProject (its ignore list) are read for
 * them then, and not on the page of an app without the warning. Null while they are read, or
 * without the warning.
 */
@Composable
fun rememberArgoOrphans(app: ArgoApp?): List<IndexedObject>? {
  if (app == null || !ArgoManaged.warnsOfOrphans(app)) return null
  val lookout = LocalContext.current.applicationContext as LookoutApplication
  val cluster = lookout.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val data = lookout.data(cluster)
  val index = data.metadata.collectOnPage().value.value?.objects
  val apps = data.argoApps.collectOnPage().value.value
  // The same read as the Overview's project row: one request for both.
  val projectName = app.spec.project
  val projects: JsonObject? =
    rememberRead("argo-project|$projectName") { if (projectName.isEmpty()) null else versionOf(ArgoProjects.GROUP, ArgoProjects.KIND)?.let { kube().raw(ArgoProjects.namedPath(it, projectName)) } }
      ?.let { it.collectOnPage().value.value }
  val orphans by
    produceState<List<IndexedObject>?>(null, app, index, apps, projects) {
      value =
        if (index == null || apps == null) null
        else withContext(Dispatchers.Default) { ArgoManaged.orphans(app, apps, index, ArgoProjects.orphanIgnores(projects?.let { ArgoProjects.pick(it, projectName, app.metadata.namespace) })) }
    }
  return orphans
}
