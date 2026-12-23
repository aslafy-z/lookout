package casa.nerds.lookout.kube

/**
 * Where to go from an object that is not in the cluster any more, worked out from what the app
 * holds of the others: what made it, and the one that took its place.
 */
object GoneWays {
  /**
   * The workload of the pod [name] of [namespace], told by the name of one of its other [pods]:
   * controllers name a pod after what makes it. The longest name wins, `web-api` over `web`.
   */
  fun workload(namespace: String, name: String, pods: List<KubePod>): WorkloadRef? =
    pods.asSequence().filter { it.metadata.namespace == namespace }.map { it.workload }.filter { it.kind != "Pod" && name.startsWith(it.name + "-") }.maxByOrNull { it.name.length }

  /**
   * The pod of [workload] that took the place of the one called [gone], made at [made]: null with
   * several, as nothing says which, and for one that was there already. A StatefulSet makes its
   * pod again under the same name, and the pods of a DaemonSet each keep to a machine.
   */
  fun replacement(workload: WorkloadRef, gone: String, made: String?, pods: List<KubePod>): KubePod? =
    if (made == null || workload.kind in IN_PLACE) null
    else pods.filter { it.workload == workload && it.metadata.creationTimestamp.orEmpty() > made && it.metadata.name != gone && it.metadata.deletionTimestamp == null && it.status.phase != "Succeeded" && it.status.phase != "Failed" }.singleOrNull()

  /** The CronJob of a Job or the Deployment of a ReplicaSet, told by its name among [objects]: the name of its maker, a dash and a word. */
  fun maker(kind: String, namespace: String, name: String, objects: List<IndexedObject>): IndexedObject? {
    val maker = MAKERS[kind] ?: return null
    val stem = name.substringBeforeLast('-', "")
    return objects.firstOrNull { it.kind == maker && it.namespace == namespace && it.name == stem }
  }

  private val IN_PLACE = setOf("StatefulSet", "DaemonSet")

  private val MAKERS = mapOf("Job" to "CronJob", "ReplicaSet" to "Deployment")
}
