package casa.nerds.lookout.data

import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosOps
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import kotlinx.coroutines.CancellationException

/**
 * The changes Lookout asks of one cluster's Talos machines: a service restart, a reboot, etcd
 * leadership handed over. The Talos API has no dry run. Each call passes the [gate], so a
 * read-only cluster refuses it before anything is sent.
 */
class TalosWrites(private val gate: WriteGate, private val call: suspend (TalosOp) -> ByteArray) {
  /**
   * Sends [op] to its machine and gives the answer in a few words. Fails in a few words too, a
   * refusal naming the roles that may ask.
   */
  suspend fun send(op: TalosOp): Txt {
    gate.check()
    try {
      return TalosOps.answer(op, call(op))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      throw TxtException(TalosOps.failure(e))
    }
  }
}
