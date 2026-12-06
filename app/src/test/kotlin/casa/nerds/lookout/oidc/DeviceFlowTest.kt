package casa.nerds.lookout.oidc

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceFlowTest {

  private val grant = DeviceGrant("dev", "ABCD-EFGH", "https://id.example.com/device", null, expiresIn = 300, interval = 5)
  private val tokens = TokenReply("id", "refresh")

  @Test
  fun waitsOneIntervalBeforeTheFirstPoll() {
    assertEquals(DeviceState.Waiting(pollAt = 1005, interval = 5, deadline = 1300), DeviceFlow.start(grant, 1000))
    // An issuer that says 0 is still not polled in a loop.
    assertEquals(1L, DeviceFlow.start(grant.copy(interval = 0), 1000).interval)
  }

  @Test
  fun keepsPollingWhilePending() {
    val start = DeviceFlow.start(grant, 1000)
    assertEquals(start.copy(pollAt = 1010), DeviceFlow.next(start, DevicePoll.Pending, 1005))
    assertEquals(start.copy(pollAt = 1010), DeviceFlow.next(start, DevicePoll.Unreachable, 1005))
  }

  @Test
  fun slowsDownForGood() {
    val start = DeviceFlow.start(grant, 1000)
    val slower = DeviceFlow.next(start, DevicePoll.SlowDown, 1005) as DeviceState.Waiting
    assertEquals(10L, slower.interval)
    assertEquals(1015L, slower.pollAt)
    val still = DeviceFlow.next(slower, DevicePoll.Pending, 1015) as DeviceState.Waiting
    assertEquals(10L, still.interval)
    assertEquals(15L, (DeviceFlow.next(still, DevicePoll.SlowDown, 1025) as DeviceState.Waiting).interval)
  }

  @Test
  fun endsOnTheAnswerOfTheIssuer() {
    val start = DeviceFlow.start(grant, 1000)
    assertEquals(DeviceState.Signed(tokens), DeviceFlow.next(start, DevicePoll.Granted(tokens), 1005))
    assertEquals(DeviceState.Ended(DeviceEnd.EXPIRED), DeviceFlow.next(start, DevicePoll.Expired, 1005))
    assertEquals(DeviceState.Ended(DeviceEnd.DENIED), DeviceFlow.next(start, DevicePoll.Denied, 1005))
    assertEquals(DeviceState.Ended(DeviceEnd.FAILED, "invalid_client"), DeviceFlow.next(start, DevicePoll.Failed("invalid_client"), 1005))
  }

  @Test
  fun stopsWhenTheCodeRanOut() {
    val start = DeviceFlow.start(grant, 1000)
    // The next poll would land on or after the deadline.
    assertEquals(DeviceState.Ended(DeviceEnd.EXPIRED), DeviceFlow.next(start.copy(pollAt = 1295), DevicePoll.Pending, 1295))
    assertEquals(DeviceState.Ended(DeviceEnd.EXPIRED), DeviceFlow.due(start, 1300))
    assertEquals(start, DeviceFlow.due(start, 1299))
  }
}
