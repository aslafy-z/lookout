package casa.nerds.lookout.talos

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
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
fun grpcFailure(code: Int, message: String): String {
  val said = message.substringAfterLast("desc = ").trim('"', ' ')
  return when {
    code == GRPC_PERMISSION_DENIED -> "The Talos API refused: the role of this talosconfig may not read this"
    code == GRPC_UNIMPLEMENTED && (said.isEmpty() || NO_SUCH_CALL.any { said.contains(it, ignoreCase = true) }) -> "This version of Talos does not have this call"
    else -> "Talos API: ${said.ifEmpty { "unreachable" }.take(160)}"
  }
}

/** A Talos call with a deadline; a failure comes back in a few words, as gRPC dial errors are long. */
suspend fun <T> talosCall(block: suspend () -> T): T =
  try {
    withTimeout(TIMEOUT) { block() }
  } catch (e: TimeoutCancellationException) {
    throw IllegalStateException("Talos API: no answer in ${TIMEOUT / 1000} s")
  } catch (e: CancellationException) {
    throw e
  } catch (e: TalosFileRefused) {
    throw e
  } catch (e: GrpcException) {
    throw IllegalStateException(grpcFailure(e.code, e.message.orEmpty()))
  } catch (e: Exception) {
    val m = e.message.orEmpty()
    throw IllegalStateException(
      when {
        "i/o timeout" in m -> "Talos API unreachable (i/o timeout)"
        "connection refused" in m -> "Talos API unreachable (connection refused)"
        "no route to host" in m -> "Talos API unreachable (no route to host)"
        "Failed to connect" in m -> "Talos API unreachable (no connection to ${m.substringAfter("Failed to connect to ").trimStart('/').take(60)})"
        else -> "Talos API: ${m.substringAfterLast("desc = ").trim('"', ' ').ifEmpty { "unreachable" }.take(120)}"
      }
    )
  }
