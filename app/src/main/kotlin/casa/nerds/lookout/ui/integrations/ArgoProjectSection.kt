package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoProjectScope
import casa.nerds.lookout.integrations.ArgoProjectView
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.objects.EntryRow
import casa.nerds.lookout.ui.objects.ObjectLists
import casa.nerds.lookout.ui.objects.SeeAll
import casa.nerds.lookout.ui.objects.bleed
import casa.nerds.lookout.ui.objects.rowList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The apps of the project of [scope], from the cluster's shared list of apps, read while the page shows them; null until it is read. */
@Composable
fun rememberProjectApps(scope: ArgoProjectScope): List<ArgoApp>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val all = app.data(cluster).argoApps.state.collectAsStateWithLifecycle().value.value
  val apps by produceState<List<ArgoApp>?>(null, all, scope) { value = all?.let { withContext(Dispatchers.Default) { ArgoProjects.apps(it, scope) } } }
  return apps
}

/**
 * What an AppProject's page lists below its sync windows: its apps, worst first, the first
 * [ObjectLists.CAP] until the rest is unfolded (Search cannot name the apps of a project), and its
 * roles. [apps] is null while the apps are read.
 */
internal fun LazyListScope.argoProjectSections(view: ArgoProjectView, apps: List<ArgoApp>?, unfolded: List<String>, onUnfold: (String) -> Unit, navigate: (NavKey) -> Unit, browse: (String) -> Unit) {
  if (view.scope != null && apps != null) {
    val open = "project-apps" in unfolded
    val more: (@Composable RowScope.() -> Unit)? = if (apps.size > ObjectLists.CAP) ({ SeeAll(apps.size, null, open, counted = true, { onUnfold("project-apps") }, navigate) }) else null
    item(key = "project-apps") { SectionTitle(stringResource(R.string.argo_project_apps, apps.size), trailing = more) }
    if (apps.isEmpty()) item(key = "project-no-apps") { Text(stringResource(R.string.argo_project_no_apps), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    rowList("project-app-rows", apps, if (open) apps.size else ObjectLists.CAP) { a ->
      AppRow(a, Modifier.bleed(), project = false, inset = 8.dp) { navigate(ArgoAppKey(a.metadata.namespace, a.metadata.name)) }
    }
  }
  if (view.roles.isNotEmpty()) {
    item(key = "project-roles") { SectionTitle(stringResource(R.string.argo_project_roles, view.roles.size)) }
    rowList("project-role-rows", view.roles) { e -> EntryRow(e, glyphs = false, navigate, browse) }
  }
}
