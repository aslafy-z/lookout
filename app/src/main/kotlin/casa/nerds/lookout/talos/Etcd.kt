package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.Txt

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
) {
  /** What is wrong with this member itself: etcd repeats every alarm raised, whichever member did, among the errors of each. */
  val troubles: List<String>
    get() = errors.filterNot { ALARM.containsMatchIn(it) }

  /** The alarms among its errors, told as well when the call for their list fails: that one takes a leader, a status does not. */
  val alarms: List<EtcdAlarm>
    get() = errors.mapNotNull { ALARM.find(it) }.map { EtcdAlarm(it.groupValues[1].toULongOrNull()?.toLong() ?: 0, it.groupValues[2]) }

  private companion object {
    /** An alarm as etcd writes it: `memberID:10276657743932975437 alarm:NOSPACE`. */
    val ALARM = Regex("(?:memberID:(\\d+)\\s+)?alarm:(\\w+)")
  }
}

/** One member as the screen shows it: its list entry, and its status and alarms when it answered. */
data class EtcdMemberView(val member: TalosEtcdMember, val status: EtcdMemberStatus?, val alarms: List<String>, val error: Txt?)

/** An alarm of etcd ([name]: NOSPACE, CORRUPT), and the id of the [member] that raised it. */
data class EtcdAlarm(val member: Long, val name: String)

/**
 * etcd's members as read: from etcd's member list, or, when it does not answer (no leader), from
 * what each control plane says of its own member ([listed] false). [strays] are the alarms of
 * members that are not among them.
 */
data class EtcdMembers(val views: List<EtcdMemberView>, val listed: Boolean = true, val strays: List<String> = emptyList()) {
  /** The alarms raised, whichever member did. */
  val alarms: Set<String>
    get() = views.flatMap { it.alarms }.toSet() + strays
}

/** Now's etcd tile: how many [members] it counts, and whether etcd has no leader. */
data class EtcdTile(val members: Int, val noLeader: Boolean)

data class EtcdReading(
  val members: List<EtcdMemberView>,
  val quorum: Int,
  /** Voting members that can fail with the cluster still writing. */
  val tolerates: Int,
  val leader: String?,
  val findings: List<Txt>,
  /** Whether etcd's member list answered; else [members] are the control planes, each as its own member says. */
  val listed: Boolean = true,
  /** The alarms raised, whichever member did. */
  val alarms: Set<String> = emptySet(),
)

object Etcd {

  /** Entries applied behind the commit index past which a member is called lagging. */
  const val LAG = 1_000L

  /** Share of the database that is free pages, past which defragmenting gives space back. */
  const val FRAGMENTED = 0.5

  /**
   * Free pages under which a defragment is not worth a sentence whatever their share: a fresh
   * database of a few MiB is mostly free pages and nothing to give back.
   */
  const val FRAGMENTED_BYTES = 100L * 1024 * 1024

  /** The alarm of a database over its quota: etcd takes no write from then on. */
  const val NOSPACE = "NOSPACE"

  /**
   * [views] with the alarms their members were read with, those of [alarms] and those of their
   * statuses: etcd keeps one list, which each member tells whole, so each alarm goes to the
   * member that raised it.
   */
  fun members(views: List<EtcdMemberView>, alarms: List<EtcdAlarm>, listed: Boolean): EtcdMembers {
    val raised = (alarms + views.flatMap { it.status?.alarms.orEmpty() }).distinct()
    val ids = views.map { it.member.id }.toSet()
    return EtcdMembers(views.map { v -> v.copy(alarms = raised.filter { it.member == v.member.id }.map { it.name }) }, listed, raised.filter { it.member !in ids }.map { it.name }.distinct())
  }

  /** Whether the database of [v] is offered to be defragmented: it has space to give back, or etcd is over its quota. */
  fun defragments(read: EtcdReading, v: EtcdMemberView): Boolean = v.status != null && (fragmented(v.status) || NOSPACE in read.alarms)

  /**
   * What defragmenting the member [v] does to etcd; null is one that was not found. It goes on
   * voting, and answers no read and no write meanwhile, so what counts is how many others are left
   * to answer. Refused when they are fewer than a quorum and one can be brought back, unless etcd
   * is over its quota: it takes no write then, and this is what gives it room.
   */
  fun defragmenting(read: EtcdReading, v: EtcdMemberView?): QuorumVerdict {
    if (v == null) return QuorumVerdict.Refused(txt(R.string.quorum_member_unknown))
    if (v.member.isLearner) return QuorumVerdict.Safe(txt(R.string.quorum_not_a_voter))
    val others = read.members.filter { it !== v && !it.member.isLearner }
    val away = others.filterNot(Quorum::healthy)
    val left = others.size - away.size
    return when {
      others.isEmpty() -> QuorumVerdict.NoMargin(txt(R.string.talos_defrag_alone))
      away.isNotEmpty() -> {
        val said = listOf(txt(R.string.talos_defrag_few, left, others.size + 1), Quorum.bringBack(away)).joined(" ")
        if (left < read.quorum && NOSPACE !in read.alarms) QuorumVerdict.Refused(said) else QuorumVerdict.NoMargin(said)
      }
      v.member.hostname == read.leader -> QuorumVerdict.NoMargin(txt(R.string.talos_defrag_leader))
      left == 1 -> QuorumVerdict.NoMargin(txt(R.string.talos_defrag_one))
      else -> QuorumVerdict.Safe(txt(R.string.talos_defrag_kept))
    }
  }

  /** Whether the alarms of etcd can be cleared once there is room: CORRUPT is not a matter of room, and clearing it hides a member whose data differs. */
  fun disarms(read: EtcdReading): Boolean = read.alarms == setOf(NOSPACE)

  /**
   * What clearing the alarms does: refused beside another alarm than [NOSPACE], as Talos clears
   * all of them, and when no alarm is told any more. etcd holds the size of the whole file against the quota, so each member with
   * space to give back is named, whatever share of its database that is.
   */
  fun disarming(read: EtcdReading): QuorumVerdict {
    val others = read.alarms - NOSPACE
    if (others.isNotEmpty()) return QuorumVerdict.Refused(txt(R.string.talos_disarm_other, others.joinToString()))
    if (NOSPACE !in read.alarms) return QuorumVerdict.Refused(txt(R.string.talos_disarm_none))
    val full = read.members.filter { v -> v.status?.let(::roomy) == true }
    val silent = read.members.filter { it.status == null }
    val first =
      listOfNotNull(
        full.takeIf { it.isNotEmpty() }?.let { txt(R.string.talos_disarm_first, it.joinToString { v -> v.member.hostname }) },
        silent.takeIf { it.isNotEmpty() }?.let { txt(R.string.talos_disarm_silent, it.joinToString { v -> v.member.hostname }) },
      )
    return if (first.isEmpty()) QuorumVerdict.Safe(txt(R.string.talos_disarm_ready)) else QuorumVerdict.NoMargin(first.joined(" "))
  }

  /** Whether defragmenting [s] would give back space worth asking for. */
  fun fragmented(s: EtcdMemberStatus): Boolean = roomy(s) && 1 - s.dbSizeInUse.toDouble() / s.dbSize > FRAGMENTED

  private fun roomy(s: EtcdMemberStatus): Boolean = s.dbSize - s.dbSizeInUse >= FRAGMENTED_BYTES

  /**
   * What Now's tile counts of [read]: the members etcd lists, or, when the list does not answer,
   * those that answer for their own, and whether none of them follows a leader.
   */
  fun tile(read: EtcdMembers): EtcdTile =
    if (read.listed) EtcdTile(read.views.size, noLeader = false)
    else EtcdTile(read.views.count { it.status != null }, noLeader = read(read).leader == null)

  /** Reads quorum, leadership and the troubles worth a sentence from the members' answers. */
  fun read(read: EtcdMembers): EtcdReading {
    val members = read.views
    val alarms = read.alarms
    val voters = members.count { !it.member.isLearner }
    val quorum = voters / 2 + 1
    val answered = members.filter { it.status != null }
    val leaderId = answered.groupingBy { it.status!!.leader }.eachCount().maxByOrNull { it.value }?.key
    // 0 is no leader, and the id of a member known only by its machine.
    val leader = leaderId?.takeIf { it != 0L }?.let { id -> members.firstOrNull { it.member.id == id }?.member?.hostname }
    val findings = buildList {
      val down = members.filter { it.status == null && !it.member.isLearner }
      if (down.isNotEmpty()) {
        val left = voters - down.size
        add(
          if (left < quorum) txt(R.string.etcd_below_quorum, down.size, voters)
          else plural(R.plurals.etcd_down_margin, left - quorum, down.joinToString { it.member.hostname }, left - quorum)
        )
      }
      if (answered.isNotEmpty() && leaderId == 0L) add(txt(R.string.etcd_finding_no_leader))
      if (answered.map { it.status!!.leader }.distinct().size > 1) add(txt(R.string.etcd_leader_disagreement))
      if (answered.map { it.status!!.raftTerm }.distinct().size > 1) add(txt(R.string.etcd_terms_differ))
      members.filter { it.alarms.isNotEmpty() }.forEach { add(txt(R.string.etcd_raises_alarm, it.member.hostname, it.alarms.joinToString())) }
      if (read.strays.isNotEmpty()) add(txt(R.string.etcd_raises_alarm_unlisted, read.strays.joinToString()))
      if (NOSPACE in alarms) add(txt(R.string.etcd_nospace_steps))
      members.forEach { m ->
        val s = m.status ?: return@forEach
        if (s.raftIndex - s.raftAppliedIndex > LAG) add(txt(R.string.etcd_applies_behind, m.member.hostname, s.raftIndex - s.raftAppliedIndex))
        if (fragmented(s)) {
          add(txt(R.string.etcd_fragmented, m.member.hostname, percent(1 - s.dbSizeInUse.toDouble() / s.dbSize)))
        }
        s.troubles.forEach { e -> add(raw("${m.member.hostname}: $e")) }
      }
      if (voters > 1 && voters % 2 == 0) add(txt(R.string.etcd_even_voters, voters, voters - 1))
    }
    return EtcdReading(members, quorum, (voters - quorum).coerceAtLeast(0), leader, findings, read.listed, alarms)
  }

  private fun percent(v: Double) = "${(v * 100).toInt()}%"
}
