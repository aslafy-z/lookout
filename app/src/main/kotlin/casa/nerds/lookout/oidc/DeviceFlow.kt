package casa.nerds.lookout.oidc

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

/** One answer of the token endpoint to a poll with the device code. */
sealed interface DevicePoll {
  data object Pending : DevicePoll

  data object SlowDown : DevicePoll

  data object Expired : DevicePoll

  data object Denied : DevicePoll

  /** No answer at all: the network, not the issuer. */
  data object Unreachable : DevicePoll

  data class Failed(val reason: String) : DevicePoll

  data class Granted(val tokens: TokenReply) : DevicePoll
}

enum class DeviceEnd {
  EXPIRED,
  DENIED,
  FAILED,
}

/** Where a device sign-in stands between two polls. Times are seconds on one clock. */
sealed interface DeviceState {
  /** Poll at [pollAt], [interval] apart, until [deadline]. */
  data class Waiting(val pollAt: Long, val interval: Long, val deadline: Long) : DeviceState

  data class Signed(val tokens: TokenReply) : DeviceState

  data class Ended(val why: DeviceEnd, val detail: String? = null) : DeviceState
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
  fun due(state: DeviceState.Waiting, now: Long): DeviceState = if (now >= state.deadline) DeviceState.Ended(DeviceEnd.EXPIRED) else state

  /** The state after the poll made at [now] got [reply]. */
  fun next(state: DeviceState.Waiting, reply: DevicePoll, now: Long): DeviceState =
    when (reply) {
      is DevicePoll.Granted -> DeviceState.Signed(reply.tokens)
      DevicePoll.Expired -> DeviceState.Ended(DeviceEnd.EXPIRED)
      DevicePoll.Denied -> DeviceState.Ended(DeviceEnd.DENIED)
      is DevicePoll.Failed -> DeviceState.Ended(DeviceEnd.FAILED, reply.reason)
      DevicePoll.Pending, DevicePoll.Unreachable -> again(state, state.interval, now)
      DevicePoll.SlowDown -> again(state, state.interval + SLOW_DOWN, now)
    }

  private fun again(state: DeviceState.Waiting, interval: Long, now: Long): DeviceState =
    if (now + interval >= state.deadline) DeviceState.Ended(DeviceEnd.EXPIRED) else state.copy(pollAt = now + interval, interval = interval)
}
