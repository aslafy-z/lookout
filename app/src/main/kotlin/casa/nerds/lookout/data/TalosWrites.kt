package casa.nerds.lookout.data

import casa.nerds.lookout.text.Words
import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosOps
import java.util.UUID
import kotlinx.coroutines.CancellationException

/**
 * The changes Lookout asks of one cluster's Talos machines: a service restart, a reboot, etcd
 * leadership handed over. The Talos API has no dry run. Each call passes the [gate], so a
 * read-only cluster refuses it before anything is sent, and each leaves a record in the
 * [journal], written before the call so that one whose answer never came is kept too.
 */
class TalosWrites(
  private val cluster: String,
  private val gate: WriteGate,
  private val journal: ExecJournal,
  private val call: suspend (TalosOp) -> ByteArray,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  /**
   * Sends [op] to the machine named [machine] and gives its answer in a few words. Fails in a
   * few words too, a refusal naming the roles that may ask.
   */
  suspend fun send(machine: String, op: TalosOp): Txt {
    gate.check()
    val started = clock()
    val record = ExecRecord(UUID.randomUUID().toString(), started, cluster, namespace = "", pod = "", container = "", argv = listOf(op.method) + op.fields(), ExecRecord.MODE_TALOS_CALL, node = machine)
    journal.put(record)
    try {
      val answer = TalosOps.answer(op, call(op))
      journal.put(record.copy(durationMs = clock() - started, exit = 0))
      return answer
    } catch (e: CancellationException) {
      journal.put(record.copy(durationMs = clock() - started, drop = Words.say(txt(R.string.journal_left_before_answer))))
      throw e
    } catch (e: Exception) {
      val why = TalosOps.failure(e)
      journal.put(record.copy(durationMs = clock() - started, exit = (e as? GrpcException)?.code, drop = Words.say(why)))
      throw TxtException(why)
    }
  }
}
