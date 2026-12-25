package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.Txt

/** What stopping one machine's etcd member for a while (a reboot, a restart of etcd) does to etcd's quorum. */
sealed interface QuorumVerdict {
  val reason: Txt

  /** etcd keeps quorum with room for another failure, or the machine takes nothing away from it. */
  data class Safe(override val reason: Txt) : QuorumVerdict

  /** etcd keeps quorum, with no member to spare while the machine is away. */
  data class NoMargin(override val reason: Txt) : QuorumVerdict

  /** The machine holds etcd's only member: everything stops while it is away, and comes back with it. */
  data class WholeCluster(override val reason: Txt) : QuorumVerdict

  /** etcd would lose quorum, or cannot be read: the action is not offered. */
  data class Refused(override val reason: Txt) : QuorumVerdict
}

/** The quorum arithmetic behind the guard of a control plane reboot and of a restart of etcd. */
object Quorum {

  /** A member counts toward quorum when it answers, follows a leader and reports no error of its own: one goes on voting under an alarm. */
  fun healthy(v: EtcdMemberView): Boolean = v.status != null && v.status.leader != 0L && v.status.troubles.isEmpty()

  /**
   * The member that runs on the machine reached through [node] and named [hostname], among
   * [members]: by the [id] the machine's own etcd gives, else by the address its entry gives,
   * else by name.
   */
  fun memberOf(members: List<EtcdMemberView>, node: String?, hostname: String?, id: Long? = null): EtcdMemberView? =
    members.firstOrNull { id != null && id != 0L && it.member.id == id } ?: members.firstOrNull { node != null && it.member.address == node } ?: members.firstOrNull { hostname != null && it.member.hostname == hostname }

  /**
   * What taking [target] away for a while does, given every member's answer in [members]. Only
   * a machine that may run etcd is asked about: one whose member was not found (null) may hold a
   * vote, so it is refused.
   */
  fun verdict(members: List<EtcdMemberView>, target: EtcdMemberView?): QuorumVerdict {
    val voters = members.filter { !it.member.isLearner }
    val n = voters.size
    if (n == 0) return QuorumVerdict.Refused(txt(R.string.quorum_no_voter))
    if (target == null) return QuorumVerdict.Refused(txt(R.string.quorum_member_unknown))
    if (target.member.isLearner) return QuorumVerdict.Safe(txt(R.string.quorum_not_a_voter))
    val quorum = n / 2 + 1
    val healthyNow = voters.count(::healthy)
    if (!healthy(target)) return QuorumVerdict.Safe(txt(R.string.quorum_already_without, state(target), healthyNow, n, quorum))
    val after = healthyNow - 1
    val others = voters.filter { it !== target && !healthy(it) }
    return when {
      n == 1 -> QuorumVerdict.WholeCluster(txt(R.string.quorum_whole_cluster))
      after < quorum ->
        QuorumVerdict.Refused(
          listOf(
            txt(R.string.quorum_would_lose, after, n, quorum),
            if (others.isEmpty()) txt(R.string.quorum_cannot_lose_one, n)
            else bringBack(others),
          ).joined(" ")
        )
      after == quorum -> QuorumVerdict.NoMargin(txt(R.string.quorum_no_margin, after, n))
      else -> QuorumVerdict.Safe(txt(R.string.quorum_safe, after, n, after - quorum))
    }
  }

  /** Names [members], which do not count, with what each lacks. */
  fun bringBack(members: List<EtcdMemberView>): Txt = txt(R.string.quorum_bring_back, members.map { txt(R.string.quorum_member_state, it.member.hostname, state(it)) }.joined(", "))

  private fun state(v: EtcdMemberView): Txt =
    when {
      v.status == null -> txt(R.string.quorum_does_not_answer)
      v.status.troubles.isNotEmpty() -> raw(v.status.troubles.first())
      else -> txt(R.string.quorum_has_no_leader)
    }
}
