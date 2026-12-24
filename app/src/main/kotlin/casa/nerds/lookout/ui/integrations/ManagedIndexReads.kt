package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.deleteIndex
import casa.nerds.lookout.integrations.ManagedIndex
import casa.nerds.lookout.ui.components.collectOnPage
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Search's index of [data]'s cluster, for the rows of a Resources tab that Lookout's own reads
 * fill ([ManagedIndex]): the pods and the metadata of every searchable kind, as Search and a
 * delete's sheet read them, kept on the device between reads. Null while either is read; not
 * complete while either is only what an earlier run kept, or its latest read failed.
 */
@Composable
fun rememberManagedIndex(data: ClusterData): ManagedIndex.Index? {
  val pods = data.pods.collectOnPage().value
  val metadata = data.metadata.collectOnPage().value
  val index by
    produceState<ManagedIndex.Index?>(null, pods, metadata) {
      value =
        withContext(Dispatchers.Default) {
          deleteIndex(pods, metadata)?.let { objects ->
            val held = metadata.value
            // What a cold start restored, or a read that failed since, may be older than the owner's last change.
            val read = !pods.held && !metadata.held && pods.error == null && metadata.error == null
            val complete = read && pods.value != null && held != null && held.refused.isEmpty() && held.unread.isEmpty()
            ManagedIndex.Index(objects, complete, Instant.ofEpochMilli(minOf(pods.fetchedAt, metadata.fetchedAt)), pods.value.orEmpty().map { it.asPod() })
          }
        }
    }
  return index
}
