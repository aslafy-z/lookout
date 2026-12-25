package casa.nerds.lookout.kube

import casa.nerds.lookout.oidc.SignInRequired
import java.io.IOException
import kotlinx.coroutines.delay

/** How the wait for something just made ended: whether it [runs], and when the last look had no answer, what it failed with ([silence]). */
internal class StartWait(val runs: Boolean, val silence: IOException? = null)

/**
 * Looks at what was just made with [look], once a second, until it says that it runs, for
 * [withinMs] at most. A look without an answer (the network changes, the API server is busy)
 * says nothing of the thing, which goes on starting: the next look tells. A refusal ends the wait.
 */
internal suspend fun awaitStart(withinMs: Long = START_MS, look: suspend () -> Boolean): StartWait {
  var left = withinMs
  var silence: IOException? = null
  while (left > 0) {
    val began = System.nanoTime()
    silence =
      try {
        if (look()) return StartWait(runs = true)
        null
      } catch (e: IOException) {
        if (e is SignInRequired || e is KubeApiException && e.code < SERVER_ERROR && e.code != TOO_MANY) throw e
        e
      }
    left -= (System.nanoTime() - began) / NANOS_IN_MS + POLL_MS
    delay(POLL_MS)
  }
  return StartWait(runs = false, silence)
}

private const val START_MS = 90_000L
private const val POLL_MS = 1_000L
private const val NANOS_IN_MS = 1_000_000L
private const val TOO_MANY = 429
private const val SERVER_ERROR = 500
