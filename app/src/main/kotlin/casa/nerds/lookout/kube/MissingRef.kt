package casa.nerds.lookout.kube

import java.io.IOException
import java.time.Instant

/** The object a pod waits for that the cluster does not have. */
object MissingRef {
  private val NOT_FOUND = Regex("""\b(secret|configmap|persistentvolumeclaim) "([^"]+)" not found""")

  private val KINDS = mapOf("secret" to "Secret", "configmap" to "ConfigMap", "persistentvolumeclaim" to "PersistentVolumeClaim")

  /**
   * Whether the cluster of [client] has [ref], which [of] found, by now: the words are of the last
   * try, some minutes old at most. False too when it cannot be read: the words then stand.
   */
  suspend fun isThere(client: KubeClient, ref: Ref): Boolean =
    try {
      val _ = client.metadataOf(KubeClient.collection("/api/v1", ref.kind.lowercase() + "s", ref.namespace) + "/" + ref.name)
      true
    } catch (_: IOException) {
      false
    }

  /** The one [pod] waits for, as the kubelet, the scheduler or the last of [events], those about it, names it; null when none does. */
  fun of(pod: KubePod, events: Collection<KubeEvent>): Ref? {
    val waits = (pod.status.initContainerStatuses + pod.status.containerStatuses).firstNotNullOfOrNull { named(it.state.waiting?.message) }
    val found = waits ?: named(pod.unschedulableMessage.takeIf { pod.isUnschedulable }) ?: if (pod.starting == null) null else named(lastMount(events))
    return found?.let { (kind, name) -> Ref(kind, pod.metadata.namespace, name) }
  }

  private fun lastMount(events: Collection<KubeEvent>): String? = events.filter { it.reason == "FailedMount" }.maxByOrNull { it.lastSeen ?: Instant.MIN }?.said

  private fun named(message: String?): Pair<String, String>? = message?.let(NOT_FOUND::find)?.let { KINDS.getValue(it.groupValues[1]) to it.groupValues[2] }
}
