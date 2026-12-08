package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.demo.DemoApi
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

/** A change, a shell or a forward asked for without a fresh unlock: refused before anything reached the cluster. */
class NotUnlockedException : TxtException(txt(R.string.error_not_unlocked))

/**
 * What lets a change through [WriteGate.confirmed]: an [Unlocked] fresh from the device unlock,
 * or the [Confirmed] operation one of them opened.
 */
sealed interface Proof

/**
 * What the device unlock hands over: the owner confirmed, [at] that moment (in the milliseconds
 * of [Unlocked.now]). Every change Lookout sends, every shell window and every forward is
 * opened with one, taken once and within [FRESH_MS]: the unlock is a requirement of the data
 * layer, not a step a sheet may leave out. Only `requireUnlock` (`ui/components/Unlock.kt`)
 * makes one; `UnlockSourceTest` holds that.
 */
class Unlocked internal constructor(private val at: Long) : Proof {
  private val used = AtomicBoolean(false)

  /** Takes the proof for one operation at [now]: false when it is stale or was taken already. */
  internal fun take(now: Long): Boolean = now - at in 0..FRESH_MS && used.compareAndSet(false, true)

  companion object {
    /** How long after the prompt a proof is good for: the request is sent right after it. */
    const val FRESH_MS = 60_000L

    /** A clock that only goes forward, unlike the wall clock a person may set. */
    fun now(): Long = System.nanoTime() / 1_000_000
  }
}

/**
 * One operation the owner confirmed, which may take many requests (a drain's cordon and
 * evictions, a drain then a reboot). It is open while the block given to [WriteGate.confirmed]
 * runs, and closed for good once it returns: held on to, it lets nothing through.
 */
class Confirmed internal constructor() : Proof {
  @Volatile
  internal var open = true
    private set

  internal fun close() {
    open = false
  }
}

/**
 * What stands between a person and everything that acts on a cluster: writes, commands run in
 * containers, forwards. [readOnly] is asked at every pass, so the switch applies to the next
 * action, and before a proof is taken. The [demo] cluster refuses them all, whatever the switch
 * says, but the dry run of a change, which changes nothing and which [DemoApi] answers. While
 * [plays] says so (the day of a `DemoStory`), the demo lets a confirmed operation through to
 * [DemoApi], which plays the one change of the story and refuses the others. A request that is
 * no dry run passes only within an operation [confirmed] by the device unlock.
 */
class WriteGate(private val demo: Boolean = false, private val plays: () -> Boolean = { false }, private val readOnly: () -> Boolean) {

  fun check() {
    if (demo && !plays()) throw ReadOnlyException(DemoApi.READ_ONLY)
    if (readOnly()) throw ReadOnlyException()
  }

  /**
   * Runs [operation] as one confirmed operation: [proof] is a fresh [Unlocked], taken here, or
   * the [Confirmed] operation it runs within. Without one, nothing runs. Every request of the
   * operation goes through [write] or [send] with the [Confirmed] it is given.
   */
  suspend fun <T> confirmed(proof: Proof?, now: Long = Unlocked.now(), operation: suspend (Confirmed) -> T): T {
    check()
    return when (proof) {
      is Confirmed -> if (proof.open) operation(proof) else throw NotUnlockedException()
      is Unlocked -> {
        if (!proof.take(now)) throw NotUnlockedException()
        val confirmed = Confirmed()
        try {
          operation(confirmed)
        } finally {
          confirmed.close()
        }
      }
      null -> throw NotUnlockedException()
    }
  }

  /** One request of the [confirmed] operation: refused once it ended, or once the cluster turned read-only. */
  fun send(confirmed: Confirmed) {
    check()
    if (!confirmed.open) throw NotUnlockedException()
  }

  /**
   * Passes one request: a dry run needs no proof, anything else is an operation [confirmed]
   * with [proof]. Refused, dry run included, on a read-only cluster; the demo answers a dry run
   * whatever its switch says, as it holds nothing a change could reach.
   */
  suspend fun <T> write(dryRun: Boolean, proof: Proof?, now: Long = Unlocked.now(), request: suspend () -> T): T {
    if (dryRun) {
      if (!demo) check()
      return request()
    }
    return confirmed(proof, now) {
      send(it)
      request()
    }
  }
}
