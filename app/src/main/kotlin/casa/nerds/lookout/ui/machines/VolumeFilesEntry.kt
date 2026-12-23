package casa.nerds.lookout.ui.machines

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.flowOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.PersistentVolume
import casa.nerds.lookout.kube.VolumeFiles
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.objects.ClaimVolume

/** Files on a claim's page: the Files screen it [open]s, or the [reason] it cannot open one now. */
class VolumeFilesAction(val open: TalosFilesKey?, val reason: String?)

/**
 * The way from a PersistentVolumeClaim to its files, for a cluster with a talosconfig: the
 * Files screen of the node of a running pod that mounts the claim, at the directory the
 * kubelet holds the volume in. Nothing runs in the cluster for it, and what is read there
 * passes the same gate as any file of a machine. Null without a talosconfig or a bound
 * volume: the page then has no Files action.
 */
@Composable
fun rememberVolumeFiles(volume: ClaimVolume?): VolumeFilesAction? {
  val data = rememberClusterData()
  val name = volume?.name ?: return null
  val paired by produceState<Boolean?>(null, data) { (data?.talosPaired ?: flowOf(false)).collect { value = it } }
  if (paired != true) return null
  val nodes = loaded(data?.nodes).value.orEmpty()
  // The volume says where its files are; when it cannot be read, the pod's volumes directory is opened.
  val read = rememberRead("volume|$name") { runCatching { kube().get("/api/v1/persistentvolumes/$name", PersistentVolume.serializer()) }.getOrNull() }
  val found = loaded(read)
  val users = volume.users
  val user = users?.firstNotNullOfOrNull { u -> nodes.firstOrNull { it.metadata.name == u.node && it.runsTalos }?.address?.let { u to it } }
  return when {
    !VolumeFiles.hasFiles(found.value) -> VolumeFilesAction(null, stringResource(R.string.claim_files_block))
    users == null -> VolumeFilesAction(null, stringResource(R.string.claim_files_pods_refused))
    users.isEmpty() -> VolumeFilesAction(null, stringResource(R.string.claim_files_no_pod))
    user == null -> VolumeFilesAction(null, stringResource(R.string.claim_files_no_machine))
    found.fetchedAt == 0L && found.error == null -> VolumeFilesAction(null, null)
    else -> VolumeFilesAction(TalosFilesKey(user.second, user.first.node, VolumeFiles.path(name, found.value, user.first.uid)), null)
  }
}
