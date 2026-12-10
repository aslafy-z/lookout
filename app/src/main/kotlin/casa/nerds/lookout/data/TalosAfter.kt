package casa.nerds.lookout.data

import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosOp
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
   * with every service settled; a leadership handed over needs the machine to answer only.
   */
  fun settled(op: TalosOp, info: TalosNodeInfo?): Boolean =
    info != null &&
      when (op) {
        is TalosOp.ServiceRestart -> info.services.firstOrNull { it.id == op.service }?.let { it.state in SETTLED && it.healthy != false } ?: true
        is TalosOp.Reboot -> info.unhealthyServices.isEmpty()
        is TalosOp.ForfeitLeadership -> true
      }

  /**
   * How long a machine that looks settled must have been followed before the follow ends, when
   * it was not seen otherwise since the change: a reboot takes a moment to stop the machine, a
   * restarted service a moment to be checked.
   */
  fun grace(op: TalosOp): Long =
    when (op) {
      is TalosOp.ServiceRestart -> 2 * STEP
      is TalosOp.Reboot -> limit(op)
      is TalosOp.ForfeitLeadership -> 0
    }

  /** How long the machine is followed at most after [op]. */
  fun limit(op: TalosOp): Long =
    when (op) {
      is TalosOp.ServiceRestart -> 2 * 60_000L
      is TalosOp.Reboot -> 10 * 60_000L
      is TalosOp.ForfeitLeadership -> STEP
    }

  /** How often the machine is read while it is followed. */
  const val STEP = 3_000L
}

/**
 * The machines followed after a change sent to them. Right after the change, every read [reads]
 * names for it is stale: read again at once where a screen shows it, else by the next screen
 * that does, its page waiting for that read ([Wait.WRITE]). Then the machine is read every [step] ms through [machine], with the shown reads
 * along, until [TalosAfter.settled] or [TalosAfter.limit]; all are stale once more at the end. A
 * new change to a machine ends the follow of the one before.
 */
class TalosFollows(
  private val scope: CoroutineScope,
  private val reads: (TalosOp) -> List<Resource<*>>,
  private val machine: (String?) -> Resource<TalosNodeInfo>,
  private val clock: () -> Long = System::currentTimeMillis,
  private val step: Long = TalosAfter.STEP,
) {
  private val following = ConcurrentHashMap<String, Job>()

  /** Follows the machine of [op], which was just sent. */
  fun after(op: TalosOp) {
    val key = op.node.toString()
    val job = scope.launch { follow(op) }
    following.put(key, job)?.cancel()
    job.invokeOnCompletion { following.remove(key, job) }
  }

  private suspend fun follow(op: TalosOp) {
    reads(op).forEach { it.stale(Priority.USER, Wait.WRITE) }
    val read = machine(op.node)
    val start = clock()
    var moved = false
    while (clock() - start < TalosAfter.limit(op)) {
      delay(step)
      read.refresh(Priority.VISIBLE).await()
      val last = read.last.value
      val settled = TalosAfter.settled(op, last.value.takeIf { last.error == null })
      if (!settled) moved = true
      reads(op).filter { it.shown && it !== read }.forEach { it.stale() }
      if (settled && (moved || clock() - start >= TalosAfter.grace(op))) break
    }
    reads(op).forEach { it.stale() }
  }
}
