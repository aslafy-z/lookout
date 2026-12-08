package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.demo.DemoApi
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import java.util.concurrent.atomic.AtomicBoolean

/** A change or a shell refused before anything reached the cluster, because the cluster is set read-only or is the demo. */
class ReadOnlyException(message: Txt = MESSAGE) : TxtException(message) {
  companion object {
    val MESSAGE: Txt = txt(R.string.error_read_only)
  }
}

/** A delete sent without a fresh unlock: refused before anything reached the cluster. */
class NotUnlockedException : TxtException(txt(R.string.error_not_unlocked))

/**
 * What the device unlock hands over: the owner confirmed, [at] that moment (in the milliseconds
 * of [Unlocked.now]). A delete is sent only with one, taken once and within [FRESH_MS]: the
 * unlock is a requirement of the data layer, not a step a sheet may leave out. Only
 * `requireUnlock` (`ui/components/Unlock.kt`) makes one; `UnlockSourceTest` holds that.
 */
class Unlocked internal constructor(private val at: Long) {
  private val used = AtomicBoolean(false)

  /** Takes the proof for one request at [now]: false when it is stale or was taken already. */
  internal fun take(now: Long): Boolean = now - at in 0..FRESH_MS && used.compareAndSet(false, true)

  companion object {
    /** How long after the prompt a proof is good for: the request is sent right after it. */
    const val FRESH_MS = 60_000L

    /** A clock that only goes forward, unlike the wall clock a person may set. */
    fun now(): Long = System.nanoTime() / 1_000_000
  }
}

/**
 * What stands between a person and everything that acts on a cluster: writes and commands run
 * in containers. [readOnly] is asked at every pass, so the switch applies to the next action.
 * The [demo] cluster refuses them all, whatever the switch says.
 */
class WriteGate(private val demo: Boolean = false, private val readOnly: () -> Boolean) {

  fun check() {
    if (demo) throw ReadOnlyException(DemoApi.READ_ONLY)
    if (readOnly()) throw ReadOnlyException()
  }

  suspend fun <T> pass(action: suspend () -> T): T {
    check()
    return action()
  }

  /**
   * Like [pass], and for a request that is no dry run, [unlocked] must be a fresh proof of the
   * device unlock, which this takes: without one nothing is sent.
   */
  suspend fun <T> passUnlocked(dryRun: Boolean, unlocked: Unlocked?, now: Long = Unlocked.now(), action: suspend () -> T): T {
    check()
    if (!dryRun && unlocked?.take(now) != true) throw NotUnlockedException()
    return action()
  }

  /** Passes the write of [action]: a delete as [passUnlocked], any other change as [pass]. */
  suspend fun <T> write(action: WriteAction, dryRun: Boolean, unlocked: Unlocked?, now: Long = Unlocked.now(), send: suspend () -> T): T =
    if (action is WriteAction.Delete || action is WriteAction.DeleteNodeShell) passUnlocked(dryRun, unlocked, now, send) else pass(send)
}
