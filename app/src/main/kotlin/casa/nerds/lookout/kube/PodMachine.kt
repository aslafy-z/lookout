package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** The machine a pod is on, when it is what holds that pod: the pod itself says nothing of it. */
object PodMachine {
  /** Whether the machine of [pod] may be why it is still there past its grace period, or why it is no longer ready. */
  fun suspect(pod: KubePod, now: Instant): Boolean = pod.spec.nodeName != null && (pod.notReadySince != null || PodDeletion.ends(pod)?.isBefore(now) == true)

  /** For how long the machine of [pod] has not answered, or has not been ready, read now, and the way out of a pod asked to go; null when it is ready or cannot be read. */
  suspend fun said(kube: KubeClient, pod: KubePod, now: Instant): Txt? {
    val name = pod.spec.nodeName?.takeIf { suspect(pod, now) } ?: return null
    val node =
      try {
        kube.get("/api/v1/nodes/${ApiPath.segment(name)}", KubeNode.serializer())
      } catch (_: IOException) {
        return null
      }
    val since = ObjectFacts.age(Duration.between(node.notReadySince ?: return null, now))
    if (!node.isSilent) return txt(R.string.pod_machine_not_ready, name, since)
    return joined("\n", txt(R.string.pod_machine_silent, name, since), txt(R.string.pod_machine_way, name).takeIf { pod.metadata.deletionTimestamp != null })
  }
}
