package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.store.HelmSnapshot
import casa.nerds.lookout.store.Snapshots

/**
 * What the revisions of the Helm releases of [cluster] store beyond their labels. Every read of
 * a payload goes through here. [read] keeps one under its key while a page asks for it, in
 * memory only: values may hold credentials.
 */
class HelmPayloads(
  cluster: String,
  queue: FetchQueue,
  snapshots: Snapshots<HelmSnapshot>,
  private val connect: suspend () -> KubeClient,
  private val read: (key: String, fetch: suspend () -> HelmPayload) -> Resource<HelmPayload>,
) {
  /**
   * The chart of every revision of the releases, for their histories: the older revisions of a
   * release are read once, behind every other read, and only their chart is kept, in memory and
   * in the cluster's Helm snapshot.
   */
  val history = HelmHistory(queue, load = { snapshots.read(cluster)?.charts }, save = { snapshots.write(cluster, HelmSnapshot(it)) }, read = { HelmReads.payload(connect(), it) })

  /** What [revision] of a release stores (chart, notes, objects, values), read when a page asks for it. Its chart goes to [history]. */
  fun of(revision: HelmRevision): Resource<HelmPayload> =
    read("helm|${revision.storage}|${revision.namespace}|${revision.name}|${revision.revision}") { HelmReads.payload(connect(), revision).also { history.learned(revision, it) } }
}
