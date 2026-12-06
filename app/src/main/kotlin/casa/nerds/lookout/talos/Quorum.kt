package casa.nerds.lookout.talos

/** What stopping one machine's etcd member for a while (a reboot, a restart of etcd) does to etcd's quorum. */
sealed interface QuorumVerdict {
  val reason: String

  /** etcd keeps quorum with room for another failure, or the machine takes nothing away from it. */
  data class Safe(override val reason: String) : QuorumVerdict

  /** etcd keeps quorum, with no member to spare while the machine is away. */
  data class NoMargin(override val reason: String) : QuorumVerdict

  /** The machine holds etcd's only member: everything stops while it is away, and comes back with it. */
  data class WholeCluster(override val reason: String) : QuorumVerdict

  /** etcd would lose quorum, or cannot be read: the action is not offered. */
  data class Refused(override val reason: String) : QuorumVerdict
}

/** The quorum arithmetic behind the guard of a control plane reboot and of a restart of etcd. */
object Quorum {

  /** A member counts toward quorum when it answers, follows a leader and reports no error. */
  fun healthy(v: EtcdMemberView): Boolean = v.status != null && v.status.leader != 0L && v.status.errors.isEmpty()

  /**
   * The member that runs on the machine reached through [node] and named [hostname], among
   * [members]: by the address its entry gives, else by name.
   */
  fun memberOf(members: List<EtcdMemberView>, node: String?, hostname: String?): EtcdMemberView? =
    members.firstOrNull { node != null && it.member.address == node } ?: members.firstOrNull { hostname != null && it.member.hostname == hostname }

  /** What taking [target] away for a while does, given every member's answer in [members]. Null: the machine runs no member. */
  fun verdict(members: List<EtcdMemberView>, target: EtcdMemberView?): QuorumVerdict {
    val voters = members.filter { !it.member.isLearner }
    val n = voters.size
    if (n == 0) return QuorumVerdict.Refused("etcd lists no voting member, so what this would do to its quorum cannot be told.")
    if (target == null || target.member.isLearner) return QuorumVerdict.Safe("This machine holds no voting etcd member: etcd's quorum does not depend on it.")
    val quorum = n / 2 + 1
    val healthyNow = voters.count(::healthy)
    if (!healthy(target)) return QuorumVerdict.Safe("etcd already counts without this member (${state(target)}): stopping it takes nothing more away. $healthyNow of $n voting members are healthy, quorum is $quorum.")
    val after = healthyNow - 1
    val others = voters.filter { it !== target && !healthy(it) }
    return when {
      n == 1 -> QuorumVerdict.WholeCluster("etcd has one member, and it is on this machine: until it is back the Kubernetes API does not answer and nothing in the cluster can change.")
      after < quorum ->
        QuorumVerdict.Refused(
          "etcd would lose quorum: $after of $n voting members would be left healthy, and it takes $quorum. " +
            (if (others.isEmpty()) "A cluster of $n members cannot lose one." else "Bring back ${others.joinToString { "${it.member.hostname} (${state(it)})" }} first.")
        )
      after == quorum -> QuorumVerdict.NoMargin("etcd keeps quorum with $after of $n voting members and nothing to spare: one more failure while this machine is away stops the Kubernetes API.")
      else -> QuorumVerdict.Safe("etcd keeps quorum with $after of $n voting members; ${after - quorum} more can fail.")
    }
  }

  private fun state(v: EtcdMemberView): String =
    when {
      v.status == null -> "does not answer"
      v.status.errors.isNotEmpty() -> v.status.errors.first()
      else -> "has no leader"
    }
}
