package casa.nerds.lookout.oidc

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.delay

/** The answer of the device authorization endpoint (RFC 8628, 3.2). */
data class DeviceGrant(
  val deviceCode: String,
  val userCode: String,
  val verificationUri: String,
  /** The address with the code already in it, when the issuer gives one. */
  val verificationUriComplete: String? = null,
  val expiresIn: Long,
  val interval: Long = DeviceFlow.DEFAULT_INTERVAL,
) {
  override fun toString() = "DeviceGrant(userCode=$userCode, verificationUri=$verificationUri, <redacted>)"
}

/** One answer of the token endpoint to a poll with the device code; [T] is what a grant brings. */
sealed interface DevicePoll<out T> {
  data object Pending : DevicePoll<Nothing>

  data object SlowDown : DevicePoll<Nothing>

  data object Expired : DevicePoll<Nothing>

  data object Denied : DevicePoll<Nothing>

  /** No answer at all: the network, not the issuer. */
  data object Unreachable : DevicePoll<Nothing>

  data class Failed(val reason: String) : DevicePoll<Nothing>

  data class Granted<T>(val tokens: T) : DevicePoll<T>
}

enum class DeviceEnd {
  EXPIRED,
  DENIED,
  FAILED,
}

/** Where a device sign-in stands between two polls. Times are seconds on one clock. */
sealed interface DeviceState<out T> {
  /** Poll at [pollAt], [interval] apart, until [deadline]. */
  data class Waiting(val pollAt: Long, val interval: Long, val deadline: Long) : DeviceState<Nothing>

  data class Signed<T>(val tokens: T) : DeviceState<T>

  data class Ended(val why: DeviceEnd, val detail: String? = null) : DeviceState<Nothing>
}

/** The polling rules of the device authorization grant (RFC 8628, 3.4 and 3.5). */
object DeviceFlow {
  const val DEFAULT_INTERVAL = 5L

  /** What `slow_down` adds to the interval, for good. */
  const val SLOW_DOWN = 5L

  fun start(grant: DeviceGrant, now: Long): DeviceState.Waiting {
    val interval = grant.interval.coerceAtLeast(1)
    return DeviceState.Waiting(pollAt = now + interval, interval = interval, deadline = now + grant.expiresIn)
  }

  /** [state] when it is still worth a poll at [now]; the code may have expired while waiting. */
  fun due(state: DeviceState.Waiting, now: Long): DeviceState<Nothing> = if (now >= state.deadline) DeviceState.Ended(DeviceEnd.EXPIRED) else state

  /** The state after the poll made at [now] got [reply]. */
  fun <T> next(state: DeviceState.Waiting, reply: DevicePoll<T>, now: Long): DeviceState<T> =
    when (reply) {
      is DevicePoll.Granted -> DeviceState.Signed(reply.tokens)
      DevicePoll.Expired -> DeviceState.Ended(DeviceEnd.EXPIRED)
      DevicePoll.Denied -> DeviceState.Ended(DeviceEnd.DENIED)
      is DevicePoll.Failed -> DeviceState.Ended(DeviceEnd.FAILED, reply.reason)
      DevicePoll.Pending, DevicePoll.Unreachable -> again(state, state.interval, now)
      DevicePoll.SlowDown -> again(state, state.interval + SLOW_DOWN, now)
    }

  /**
   * Polls with [poll] by these rules until the grant is signed or ends; never [DeviceState.Waiting].
   * [now] is in seconds.
   */
  suspend fun <T> await(grant: DeviceGrant, now: () -> Long, poll: suspend () -> DevicePoll<T>): DeviceState<T> {
    var state = start(grant, now())
    while (true) {
      delay((state.pollAt - now()).coerceAtLeast(0) * 1000)
      val due = due(state, now())
      when (val next = if (due is DeviceState.Waiting) next(due, poll(), now()) else due) {
        is DeviceState.Waiting -> state = next
        else -> return next
      }
    }
  }

  private fun again(state: DeviceState.Waiting, interval: Long, now: Long): DeviceState<Nothing> =
    if (now + interval >= state.deadline) DeviceState.Ended(DeviceEnd.EXPIRED) else state.copy(pollAt = now + interval, interval = interval)
}

/** Why a device sign-in ended, in words. */
fun DeviceState.Ended.txt(): Txt =
  when (why) {
    DeviceEnd.EXPIRED -> txt(R.string.oidc_code_expired)
    DeviceEnd.DENIED -> txt(R.string.oidc_sign_in_refused)
    DeviceEnd.FAILED -> detail?.let(::raw) ?: txt(R.string.oidc_sign_in_failed)
  }
