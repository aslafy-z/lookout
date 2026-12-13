package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.data.MetadataIndex
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.PodSummary
import kotlinx.serialization.builtins.ListSerializer

/**
 * The shared lists a cold start opens Machines and Search on, as each cluster last read them:
 * its nodes, its pods and Search's index. Encrypted on disk as every snapshot is.
 */
class HeldLists(context: Context) {
  val nodes = Snapshots(context, "nodes", ReadSnapshot.serializer(ListSerializer(KubeNode.serializer())))
  val pods = Snapshots(context, "pods", ReadSnapshot.serializer(ListSerializer(PodSummary.serializer())))
  val metadata = Snapshots(context, "metadata", ReadSnapshot.serializer(MetadataIndex.serializer()))

  fun forget(clusters: Collection<String>) = listOf(nodes, pods, metadata).forEach { it.forget(clusters) }
}
