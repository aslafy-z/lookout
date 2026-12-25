package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosOps
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException

/** The connection was lost before the machine answered a call that takes long: it may be at it still. */
class TalosUnanswered : TxtException(txt(R.string.talos_op_unanswered))

/**
 * The changes Lookout asks of one cluster's Talos machines: a service restart, a reboot, etcd's
 * leadership handed over, its database defragmented, its alarms cleared. The Talos API has no dry run. Each call passes the [gate], so a
 * read-only cluster refuses it before anything is sent, and so does a call without a proof of
 * the device unlock, or one whose address is not that of the machine named ([target]). [sent] is told each call the machine took, for the reads it changes.
 */
class TalosWrites(private val gate: WriteGate, private val target: TalosTarget, private val call: suspend (TalosOp) -> ByteArray, private val sent: (TalosOp) -> Unit = {}) {
  /** Fails, with why, unless [op] would reach the machine named [machine]: asked ahead of what comes before the call. */
  suspend fun check(op: TalosOp, machine: String) = target.check(op.node, machine)

  /**
   * Sends [op] to the machine named [machine] with [proof], a fresh [Unlocked] or the [Confirmed] operation it
   * is the last step of, and gives the answer in a few words. Fails in a few words too, a
   * refusal naming the roles that may ask.
   */
  suspend fun send(op: TalosOp, machine: String, proof: Proof?): Txt =
    gate.write(dryRun = false, proof = proof) {
      check(op, machine)
      try {
        val response = call(op)
        sent(op)
        TalosOps.answer(op, response)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (TalosOps.unanswered(op, e)) {
          sent(op)
          throw TalosUnanswered()
        }
        throw TxtException(TalosOps.failure(e))
      }
    }
}
