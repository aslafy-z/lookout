package casa.nerds.lookout.ui.resources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import casa.nerds.lookout.data.deleteIndex
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.machines.rememberClusterData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lookout's index of the selected cluster (every listed kind with its owners and the problems
 * found through pods), as Search builds it, or null while it is read. The managed resources of a
 * page are found and hydrated from it.
 */
@Composable
fun rememberManagedIndex(): List<IndexedObject>? {
  val data = rememberClusterData() ?: return null
  val pods by data.pods.collectOnPage()
  val metadata by data.metadata.collectOnPage()
  val index by produceState<List<IndexedObject>?>(null, pods, metadata) { value = withContext(Dispatchers.Default) { deleteIndex(pods, metadata) } }
  return index
}

/** Every Argo CD app of the selected cluster, for what counts as an orphan; null while they are read. */
@Composable
fun rememberArgoApps(): List<ArgoApp>? {
  val data = rememberClusterData() ?: return null
  val apps by data.argoApps.collectOnPage()
  return apps.value
}
