package casa.nerds.lookout.talos

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

private const val TIMEOUT = 10_000L
private const val GRPC_PERMISSION_DENIED = 7
private const val GRPC_UNIMPLEMENTED = 12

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
    throw IllegalStateException(
      when (e.code) {
        GRPC_PERMISSION_DENIED -> "The Talos API refused: the role of this talosconfig may not read this"
        GRPC_UNIMPLEMENTED -> "This version of Talos does not have this call"
        else -> "Talos API: ${e.message.orEmpty().substringAfterLast("desc = ").trim('"', ' ').ifEmpty { "unreachable" }.take(160)}"
      }
    )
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
