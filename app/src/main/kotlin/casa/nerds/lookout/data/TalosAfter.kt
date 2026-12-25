package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What a change to a Talos machine makes stale among the reads kept by key, and when the
 * machine has settled after it. Keys name their machine third (`talos|node|<address>`).
 */
object TalosAfter {
  /** The reads of one machine: the Machines list's row, the machine's page and its System tab. */
  private val MACHINE = setOf("talos|node", "talos|health", "talos|stats", "talos|processes", "talos|sockets", "talos|mounts", "talos|path", "talos|res", "talos|one", "talos|fleet-res", "machine|info", "machine|disks")

  /** The reads of etcd, whichever control plane they ask. */
  private val ETCD = setOf("talos|etcd-members", "talos|etcd-alarms", "etcd")

  /** The reads of the whole fleet that a machine coming back changes. */
  private val FLEET = setOf("talos|kubespan-peers")

  /** The Talos service whose restart takes a member away from etcd for a moment. */
  private const val ETCD_SERVICE = "etcd"

  private val SETTLED = setOf("Running", "Finished")

  /** Whether the read kept under [key] tells of the machine at [node]. */
  fun ofMachine(key: String, node: String?): Boolean {
    val parts = key.split('|')
    return parts.size >= 3 && "${parts[0]}|${parts[1]}" in MACHINE && parts[2] == node.toString()
  }

  /** Whether [op] changes what etcd tells: its members, its leader, its alarms. */
  fun touchesEtcd(op: TalosOp): Boolean = op !is TalosOp.ServiceRestart || op.service == ETCD_SERVICE

  /** Whether the read kept under [key] may tell something else once [op] is done. */
  fun touches(key: String, op: TalosOp): Boolean {
    val kind = if (key.startsWith("etcd|")) "etcd" else key.split('|').take(2).joinToString("|")
    return ofMachine(key, op.node) || (touchesEtcd(op) && kind in ETCD) || (op is TalosOp.Reboot && kind in FLEET)
  }

  /**
   * Whether the machine read as [info] has settled after [op]; null when it did not answer. A
   * restarted service runs again without a failing health check; a rebooted machine answers
   * with every service settled, and its Node then has to be Ready ([joined]); what was asked
   * of etcd is done once the machine answered.
   */
  fun settled(op: TalosOp, info: TalosNodeInfo?): Boolean =
    info != null &&
      when (op) {
        is TalosOp.ServiceRestart -> info.services.firstOrNull { it.id == op.service }?.let { it.state in SETTLED && it.healthy != false } ?: true
        is TalosOp.Reboot -> info.unhealthyServices.isEmpty()
        is TalosOp.ForfeitLeadership, is TalosOp.EtcdDefragment, is TalosOp.EtcdAlarmDisarm -> true
      }

  /**
   * Whether the Node of a rebooted machine is Ready again; a machine without a Node ([node] null)
   * has nothing to wait for. A Node that still tells the boot [before] the reboot is not back:
   * Kubernetes takes about 40 s to mark a silent one, which a fast reboot beats.
   */
  fun joined(node: Loaded<KubeNode>?, before: String?): Boolean =
    node == null || (node.error == null && node.value?.isReady == true && (before.isNullOrEmpty() || node.value.status.nodeInfo.bootID != before))

  /**
   * How long a machine that looks settled must have been followed before the follow ends, when
   * it was not seen otherwise since the change: a reboot takes a moment to stop the machine, a
   * restarted service a moment to be checked.
   */
  fun grace(op: TalosOp): Long =
    when (op) {
      is TalosOp.ServiceRestart -> 2 * STEP
      is TalosOp.Reboot -> limit(op)
      is TalosOp.ForfeitLeadership, is TalosOp.EtcdDefragment, is TalosOp.EtcdAlarmDisarm -> 0
    }

  /** How long the machine is followed at most after [op]. */
  fun limit(op: TalosOp): Long =
    when (op) {
      is TalosOp.ServiceRestart -> 2 * 60_000L
      is TalosOp.Reboot -> 10 * 60_000L
      is TalosOp.ForfeitLeadership, is TalosOp.EtcdDefragment, is TalosOp.EtcdAlarmDisarm -> STEP
    }

  /** How often the machine is read while it is followed. */
  const val STEP = 3_000L

  /** Whether [op] is over only once its machine has settled: what is asked of etcd is done when the machine answers. */
  fun lasts(op: TalosOp): Boolean = op is TalosOp.ServiceRestart || op is TalosOp.Reboot

  /** How [op], sent to the machine named [machine], ended, for the action bar of its page. */
  fun told(op: TalosOp, machine: String, followed: Followed): Notice {
    val what = if (op is TalosOp.ServiceRestart) op.service else machine
    val after = ObjectFacts.age(followed.after)
    return when (followed.end) {
      // Nothing new runs on it until it is uncordoned, from the bar right under these words.
      Followed.End.SETTLED if followed.cordoned -> ActionNotices.unsettled(txt(R.string.talos_op_back_cordoned, what, after))
      Followed.End.SETTLED -> ActionNotices.done(txt(if (op is TalosOp.ServiceRestart) R.string.talos_op_runs_again else R.string.talos_op_back, what, after))
      Followed.End.LATE -> ActionNotices.unsettled(txt(R.string.talos_op_late, what, after))
      Followed.End.UNMOVED -> ActionNotices.unsettled(txt(R.string.talos_op_unmoved, what, after))
    }
  }
}

/** How a machine followed after a change was at the [end], and how long [after] the change that was; [cordoned] when its Node came back so from a reboot. */
data class Followed(val end: End, val after: Duration, val cordoned: Boolean = false) {
  enum class End {
    SETTLED,

    /** It does not answer, or what runs on it has not settled. */
    LATE,

    /** It was to reboot, and answered all along. */
    UNMOVED,
  }
}

/**
 * The machines followed after a change sent to them. Right after the change, every read [reads]
 * names for it is stale: read again at once where a screen shows it, else by the next screen
 * that does, its page waiting for that read ([Wait.WRITE]). Then the machine is read every [step] ms through [machine], with the shown reads
 * along, until [TalosAfter.settled] or [TalosAfter.limit]; all are stale once more at the end. A
 * machine that reboots has its Node read too, through [node], null when it has none. A
 * new change to a machine ends the follow of the one before.
 */
class TalosFollows(
  private val scope: CoroutineScope,
  private val reads: (TalosOp) -> List<Resource<*>>,
  private val machine: (String?) -> Resource<TalosNodeInfo>,
  private val node: suspend (String?) -> Loaded<KubeNode>?,
  private val clock: () -> Long = System::currentTimeMillis,
  private val step: Long = TalosAfter.STEP,
) {
  /** The follow of the last change of each machine, kept once over for [end]. */
  private val following = ConcurrentHashMap<String, Deferred<Followed>>()

  private val _rebooting = MutableStateFlow(emptyMap<String, Long>())

  /** The machines on their way back from a reboot sent from here, by their Talos address, each with when it was sent (epoch milliseconds), for as long as they are followed. */
  val rebooting: StateFlow<Map<String, Long>> = _rebooting.asStateFlow()

  /** Follows the machine of [op], which was just sent. */
  fun after(op: TalosOp) {
    val key = op.node.toString()
    val sent = clock()
    val follow = scope.async(start = CoroutineStart.LAZY) { follow(op) }
    following.put(key, follow)?.cancel()
    _rebooting.update { if (op is TalosOp.Reboot) it + (key to sent) else it - key }
    // The end of a follow that a newer one replaced says nothing of the machine.
    follow.invokeOnCompletion { if (following[key] === follow) _rebooting.update { it - key } }
    follow.start()
  }

  /** How the follow of the last change of the machine at [node] ends, once it does; null when a newer change ended it. */
  suspend fun end(node: String?): Followed? {
    val follow = following[node.toString()] ?: return null
    follow.join()
    return if (follow.isCancelled) null else follow.await()
  }

  private suspend fun follow(op: TalosOp): Followed = coroutineScope {
    reads(op).forEach { it.stale(Priority.USER, Wait.WRITE) }
    val read = machine(op.node)
    val start = clock()
    // Read beside the machine: the API server may go down with it, and its silence must not be missed meanwhile.
    val boot = if (op is TalosOp.Reboot) async { node(op.node)?.value?.status?.nodeInfo?.bootID } else null
    var moved = false
    var settled = false
    var cordoned = false
    while (clock() - start < TalosAfter.limit(op)) {
      delay(step)
      read.refresh(Priority.VISIBLE).await()
      val last = read.last.value
      settled = TalosAfter.settled(op, last.value.takeIf { last.error == null })
      // A service that is not healthy says nothing of a reboot: it may have been so before.
      if (if (op is TalosOp.Reboot) last.error != null else !settled) moved = true
      if (op is TalosOp.Reboot && settled && moved) {
        val back = node(op.node)
        settled = TalosAfter.joined(back, boot?.await())
        cordoned = back?.value?.spec?.unschedulable == true
      }
      reads(op).filter { it.shown && it !== read }.forEach { it.stale() }
      if (settled && (moved || clock() - start >= TalosAfter.grace(op))) break
    }
    reads(op).forEach { it.stale() }
    val end = if (!settled) Followed.End.LATE else if (op is TalosOp.Reboot && !moved) Followed.End.UNMOVED else Followed.End.SETTLED
    Followed(end, Duration.ofMillis(clock() - start), cordoned)
  }
}
