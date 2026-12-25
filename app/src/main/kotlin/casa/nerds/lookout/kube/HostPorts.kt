package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt

/** The ports of a machine a pod asks for, and the pods that hold them: the scheduler puts no two pods with the same on one machine. */
object HostPorts {
  private const val ANY = "0.0.0.0"

  /** Whether a port is what [pod] waits for. */
  fun waits(pod: KubePod): Boolean = pod.isUnschedulable && Scheduling.lacksPort(pod.unschedulableMessage.orEmpty())

  /** The ports of its machine [pod] asks for, "80, 443", as numbers in order; null when it asks for none. */
  fun asked(pod: KubePod): String? = of(pod).map { it.hostPort }.distinct().sorted().joinToString().ifEmpty { null }

  /** The [others] that hold a port [pod] asks for, those of one workload on one row: its own workload first, then the rows that name the most machines. */
  fun holders(pod: KubePod, others: List<KubePod>): List<Entry> {
    val asked = of(pod)
    val held = others.filter { it.metadata.uid != pod.metadata.uid && it.status.phase !in OVER }.mapNotNull { o -> of(o).filter { p -> asked.any { clash(it, p) } }.map { it.hostPort }.distinct().sorted().takeIf { it.isNotEmpty() }?.let { o to it } }
    return held
      .groupBy { (o, ports) -> Held(o.workload, o.metadata.labels[HASH], o.metadata.deletionTimestamp != null, ports) }
      .entries
      .sortedWith(compareBy({ it.key.workload != pod.workload }, { -it.value.size }))
      .take(SHOWN)
      .map { (key, pods) ->
        val (workload, hash, leaving, ports) = key
        val machines = pods.mapNotNull { (o, _) -> o.spec.nodeName }.distinct().sorted()
        val named = machines.take(SHOWN).joinToString(", ") + if (machines.size > SHOWN) " +${machines.size - SHOWN}" else ""
        val kin: Txt? =
          when {
            leaving -> txt(R.string.host_port_leaving)
            workload.kind == "Pod" || workload != pod.workload -> null
            hash != pod.metadata.labels[HASH] -> txt(R.string.host_port_version)
            else -> txt(R.string.host_port_copy)
          }
        val one = pods.singleOrNull()?.first
        Entry(one?.metadata?.name ?: workload.name, listOfNotNull(txt(R.string.host_port_on, ports.joinToString(), named), kin).joined("\n"), target = one?.let { Ref("Pod", it.metadata.namespace, it.metadata.name) } ?: workload.takeIf { it.kind in KINDS }?.let { Ref(it.kind, it.namespace, it.name) })
      }
  }

  /** The [ports] held by pods of a [workload] made of one template ([hash]), which are [leaving] or not. */
  private data class Held(val workload: WorkloadRef, val hash: String?, val leaving: Boolean, val ports: List<Int>)

  private fun of(pod: KubePod): List<ContainerPort> = (pod.spec.containers + pod.spec.initContainers.filter { it.restartPolicy == "Always" }).flatMap { it.ports }.filter { it.hostPort > 0 }

  /** As the scheduler has it: the same port of the same protocol, on the same address or on any. */
  private fun clash(a: ContainerPort, b: ContainerPort): Boolean {
    val one = a.hostIP.ifEmpty { ANY }
    val other = b.hostIP.ifEmpty { ANY }
    return a.hostPort == b.hostPort && a.protocol == b.protocol && (one == other || one == ANY || other == ANY)
  }

  private const val HASH = "pod-template-hash"

  /** The phases of a pod whose ports are free again. */
  private val OVER = setOf("Succeeded", "Failed")

  /** How many rows are shown, and how many machines a row names. */
  private const val SHOWN = 3

  private val KINDS = setOf("Deployment", "ReplicaSet", "StatefulSet", "DaemonSet", "Job")
}
