package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement

/**
 * What a pod shares with its machine, or its containers with each other, and whom it asks for a name, where that is not what most pods do: a pod of its
 * own network that asks the DNS of the cluster has no row.
 */
internal object PodNetwork {

  /** Whether the pod of this [spec] has the network of its machine: its address, its ports, its DNS. */
  fun onHost(spec: JsonElement?): Boolean = spec.says("hostNetwork")

  /** The address of [pod], one of each IP version when it has both; null on the network of its machine, whose address it is, before it has one, and once it ended, when another pod may have it. */
  fun address(pod: JsonElement?): Pair<Txt, Txt>? {
    if (onHost(pod?.at("spec")) || pod?.text("status", "phase") in ENDED) return null
    val ips = pod.list("status", "podIPs").mapNotNull { it.text("ip") }.ifEmpty { listOfNotNull(pod.text("status", "podIP")) }
    return if (ips.isEmpty()) null else row(R.string.label_address, ips.joinToString())
  }

  private val ENDED = setOf("Succeeded", "Failed")

  fun rows(spec: JsonElement?): List<Pair<Txt, Txt>> {
    val shared = listOfNotNull(txt(R.string.pod_shares_network).takeIf { onHost(spec) }, txt(R.string.pod_shares_processes).takeIf { spec.says("hostPID") }, raw("IPC").takeIf { spec.says("hostIPC") })
    val names = spec.list("hostAliases").mapNotNull { alias -> alias.at("ip")?.text()?.let { ip -> "$ip ${alias.list("hostnames").mapNotNull { it.text() }.joinToString(" ")}" } }
    return listOfNotNull(
      if (shared.isEmpty()) null else row(R.string.label_shares_machine, shared.joined(", ")),
      if (spec.says("shareProcessNamespace")) row(R.string.label_containers_share, txt(R.string.pod_shares_processes)) else null,
      dns(spec)?.let { row(R.string.label_pod_dns, it) },
      if (names.isEmpty()) null else row(R.string.label_hosts_file, names.joinToString()),
    )
  }

  /** The kubelet gives a pod on the network of its machine the DNS of the machine too, unless its policy is ClusterFirstWithHostNet. */
  private fun dns(spec: JsonElement?): Txt? {
    val policy = spec?.at("dnsPolicy")?.text() ?: "ClusterFirst"
    val ofMachine = policy == "Default" || (policy == "ClusterFirst" && onHost(spec))
    val config = spec?.at("dnsConfig")
    fun words(field: String) = config.list(field).mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.joinToString(" ")
    val options = config.list("options").mapNotNull { o -> o.at("name")?.text()?.let { name -> listOfNotNull(name, o.at("value")?.text()).joinToString(":") } }
    return listOfNotNull(
        txt(R.string.pod_dns_machine).takeIf { ofMachine },
        words("nameservers")?.let(::raw),
        words("searches")?.let { raw("search $it") },
        if (options.isEmpty()) null else raw("options " + options.joinToString(" ")),
      )
      .takeIf { it.isNotEmpty() }
      ?.joined(" · ")
  }

  private fun JsonElement?.says(field: String): Boolean = this?.at(field)?.text() == "true"
}
