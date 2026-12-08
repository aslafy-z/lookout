package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withTimeout

private const val TIMEOUT = 10_000L
private const val GRPC_PERMISSION_DENIED = 7
private const val GRPC_UNIMPLEMENTED = 12

/** What gRPC itself answers for a call the server does not have, as opposed to a reason the machine wrote. */
private val NO_SUCH_CALL = listOf("unknown method", "unknown service", "not implemented", "status $GRPC_UNIMPLEMENTED")

/**
 * A failed gRPC call in a few words. A refusal names the talosconfig role. UNIMPLEMENTED is a
 * call an older Talos lacks, unless the machine gave its own reason (etcd calls on a worker),
 * which is then what is shown.
 */
fun grpcFailure(code: Int, message: String): Txt {
  val said = message.substringAfterLast("desc = ").trim('"', ' ')
  return when {
    code == GRPC_PERMISSION_DENIED -> txt(R.string.talos_api_role)
    code == GRPC_UNIMPLEMENTED && (said.isEmpty() || NO_SUCH_CALL.any { said.contains(it, ignoreCase = true) }) -> txt(R.string.talos_api_no_such_call)
    else -> talosSaid(said.take(160))
  }
}

/** What the Talos API said, after its name; "unreachable" when it said nothing. */
private fun talosSaid(said: String): Txt = txt(R.string.talos_api_said, if (said.isEmpty()) txt(R.string.talos_api_unreachable) else raw(said))

/** A Talos call with a deadline; a failure comes back in a few words, as gRPC dial errors are long. */
suspend fun <T> talosCall(block: suspend () -> T): T =
  try {
    withTimeout(TIMEOUT) { block() }
  } catch (e: TimeoutCancellationException) {
    throw TxtException(txt(R.string.talos_api_no_answer, TIMEOUT / 1000), e)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    throw talosFailure(e)
  }

/** A Talos stream that outlives the deadline of a call, its failure in the same few words. */
fun <T> Flow<T>.talosWorded(): Flow<T> = catch { e -> throw if (e is Exception && e !is CancellationException) talosFailure(e) else e }

/** [e], the failure of a Talos call, in a few words; one Lookout already worded stays as it is. */
private fun talosFailure(e: Exception): Exception {
  // The cause stays: a read's failure is put in its kind from it (`ReadFailure`).
  if (e is GrpcException) return TxtException(grpcFailure(e.code, e.message.orEmpty()), e)
  if (e is TxtException) return e
  val m = e.message.orEmpty()
  return TxtException(
    when {
      "i/o timeout" in m -> txt(R.string.talos_api_unreachable_why, "i/o timeout")
      "connection refused" in m -> txt(R.string.talos_api_unreachable_why, "connection refused")
      "no route to host" in m -> txt(R.string.talos_api_unreachable_why, "no route to host")
      "Failed to connect" in m -> txt(R.string.talos_api_unreachable_why, txt(R.string.talos_api_no_connection_to, m.substringAfter("Failed to connect to ").trimStart('/').take(60)))
      else -> talosSaid(m.substringAfterLast("desc = ").trim('"', ' ').take(120))
    },
    e,
  )
}
