package casa.nerds.lookout.talos

/** One machine the Talos API tells of, with Kubernetes left out. */
data class RosterMachine(
  /** Where the `node` header reaches it. */
  val address: String,
  val hostname: String?,
  /** True on a control plane, false on a worker; null while nothing told which. */
  val controlPlane: Boolean?,
  /** Whether etcd lists it as a member; null when the member list was not read. */
  val etcdMember: Boolean?,
)

/**
 * The machines of a cluster from the Talos API alone, for when its Kubernetes API does not
 * answer: the cluster members the endpoint discovered, etcd's members and the nodes the
 * talosconfig names, each machine once.
 */
object TalosRoster {

  /** [members] as the endpoint discovered them, [etcd] as etcd lists them (null when it did not answer), [configured] as the talosconfig names them. */
  fun of(members: List<MemberSpec>, etcd: List<TalosEtcdMember>?, configured: List<String>): List<RosterMachine> {
    val found = mutableListOf<Found>()
    members.forEach { m ->
      val address = address(m.addresses) ?: return@forEach
      found += Found(m.addresses.toSet() + address, address, m.hostname.ifEmpty { null }, controlPlaneOf(m.machineType))
    }
    etcd.orEmpty().forEach { e ->
      val at = found.firstOrNull { (e.address != null && e.address in it.addresses) || (e.hostname.isNotEmpty() && e.hostname == it.hostname) }
      if (at != null) {
        at.inEtcd = true
        at.controlPlane = true
        at.hostname = at.hostname ?: e.hostname.ifEmpty { null }
      } else if (e.address != null) {
        found += Found(setOf(e.address), e.address, e.hostname.ifEmpty { null }, true).also { it.inEtcd = true }
      }
    }
    configured.map(::host).filter { it.isNotEmpty() }.forEach { a -> if (found.none { a in it.addresses }) found += Found(setOf(a), a, null, null) }
    return found
      .map { RosterMachine(it.address, it.hostname, it.controlPlane, if (etcd == null) null else it.inEtcd) }
      .sortedWith(compareBy<RosterMachine> { if (it.controlPlane == true) 0 else if (it.controlPlane == null) 1 else 2 }.thenBy { it.hostname ?: it.address })
  }

  /** Whether a member's machine type is a control plane's: `controlplane`, or `init` on clusters bootstrapped the old way. */
  fun controlPlaneOf(machineType: String): Boolean? =
    when (machineType) {
      "controlplane", "init" -> true
      "worker" -> false
      else -> null
    }

  /** Of a member's [addresses], the one the `node` header takes: the first IPv4 one, else the first. */
  fun address(addresses: List<String>): String? = addresses.firstOrNull { ':' !in it } ?: addresses.firstOrNull()

  /**
   * Where the machine a Node is named [name] after answers, as [roster] tells: its hostname is that
   * name, or starts with it before its domain. Null when none is, or when several could be.
   */
  fun addressOf(name: String, roster: List<RosterMachine>): String? =
    (roster.filter { it.hostname == name }.ifEmpty { roster.filter { it.hostname?.substringBefore('.') == name } }).singleOrNull()?.address

  /** A talosconfig node without the port it may carry. */
  private fun host(node: String): String = TalosClient.splitEndpoint(node.trim()).first

  private class Found(val addresses: Set<String>, val address: String, var hostname: String?, var controlPlane: Boolean?) {
    var inEtcd = false
  }
}
