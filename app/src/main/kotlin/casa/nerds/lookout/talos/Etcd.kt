package casa.nerds.lookout.talos

/** What one etcd member reports about itself through the Talos API. */
data class EtcdMemberStatus(
  val memberId: Long,
  val dbSize: Long,
  val dbSizeInUse: Long,
  val leader: Long,
  val raftIndex: Long,
  val raftTerm: Long,
  val raftAppliedIndex: Long,
  val errors: List<String>,
  val isLearner: Boolean,
  val protocolVersion: String,
)

/** One member as the screen shows it: its list entry, and its status and alarms when it answered. */
data class EtcdMemberView(val member: TalosEtcdMember, val status: EtcdMemberStatus?, val alarms: List<String>, val error: String?)

data class EtcdReading(
  val members: List<EtcdMemberView>,
  val quorum: Int,
  /** Voting members that can fail with the cluster still writing. */
  val tolerates: Int,
  val leader: String?,
  val findings: List<String>,
)

object Etcd {

  /** Entries applied behind the commit index past which a member is called lagging. */
  const val LAG = 1_000L

  /** Share of the database that is free pages, past which defragmenting gives space back. */
  const val FRAGMENTED = 0.5

  /** Reads quorum, leadership and the troubles worth a sentence from the members' answers. */
  fun read(members: List<EtcdMemberView>): EtcdReading {
    val voters = members.count { !it.member.isLearner }
    val quorum = voters / 2 + 1
    val answered = members.filter { it.status != null }
    val leaderId = answered.groupingBy { it.status!!.leader }.eachCount().maxByOrNull { it.value }?.key
    val leader = members.firstOrNull { it.member.id == leaderId }?.member?.hostname
    val findings = buildList {
      val down = members.filter { it.status == null && !it.member.isLearner }
      if (down.isNotEmpty()) {
        val left = voters - down.size
        add(
          if (left < quorum) "${down.size} of $voters voting members do not answer: below quorum, the Kubernetes API cannot write."
          else "${down.joinToString { it.member.hostname }} does not answer; ${left - quorum} more failure${if (left - quorum == 1) "" else "s"} would stop writes."
        )
      }
      if (answered.isNotEmpty() && leaderId == 0L) add("No member reports a leader: an election is under way or quorum is lost.")
      if (answered.map { it.status!!.leader }.distinct().size > 1) add("Members disagree on the leader.")
      if (answered.map { it.status!!.raftTerm }.distinct().size > 1) add("Raft terms differ between members: a recent election, or a member cut off.")
      members.filter { it.alarms.isNotEmpty() }.forEach { add("${it.member.hostname} raises ${it.alarms.joinToString()}: writes are refused until it is resolved and disarmed.") }
      members.forEach { m ->
        val s = m.status ?: return@forEach
        if (s.raftIndex - s.raftAppliedIndex > LAG) add("${m.member.hostname} applies ${s.raftIndex - s.raftAppliedIndex} entries behind its log.")
        if (s.dbSize > 0 && 1 - s.dbSizeInUse.toDouble() / s.dbSize > FRAGMENTED) {
          add("${m.member.hostname}: ${percent(1 - s.dbSizeInUse.toDouble() / s.dbSize)} of the database is free pages; a defragment would give the space back.")
        }
        s.errors.forEach { e -> add("${m.member.hostname}: $e") }
      }
      if (voters > 1 && voters % 2 == 0) add("$voters voting members tolerate no more failures than ${voters - 1}; an odd count is the usual choice.")
    }
    return EtcdReading(members, quorum, (voters - quorum).coerceAtLeast(0), leader, findings)
  }

  private fun percent(v: Double) = "${(v * 100).toInt()}%"
}
