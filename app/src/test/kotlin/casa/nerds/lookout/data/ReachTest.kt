package casa.nerds.lookout.data

import casa.nerds.lookout.text.raw
import java.net.ConnectException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReachTest {
  private fun failure(kind: FailureKind) = ReadFailure(kind, raw(kind.name), raw(kind.name))

  @Test
  fun thePhonesNetworkIsToldAtOnceBothWays() = runTest {
    val device = MutableStateFlow(true)
    val reach = Reach(device, backgroundScope)
    assertEquals(ReachState.Reachable, reach.state.value)
    device.value = false
    runCurrent()
    assertEquals(ReachState.DeviceOffline, reach.state.value)
    device.value = true
    runCurrent()
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun aServerCutOffIsUnreachableUntilItAnswers() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    val cut = failure(FailureKind.NO_ANSWER)
    reach.failed(cut)
    runCurrent()
    assertEquals(ReachState.Unreachable(cut), reach.state.value)
    reach.answered()
    runCurrent()
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun aServerThatAnswersBadlyIsStillReached() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    listOf(FailureKind.FORBIDDEN, FailureKind.SERVER, FailureKind.CREDENTIALS, FailureKind.OTHER).forEach { reach.failed(failure(it)) }
    runCurrent()
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun aNetworkFoundAgainForgetsTheLastFailure() = runTest {
    val device = MutableStateFlow(true)
    val reach = Reach(device, backgroundScope)
    reach.failed(failure(FailureKind.REFUSED))
    device.value = false
    runCurrent()
    // Offline says more than the failure before it.
    assertEquals(ReachState.DeviceOffline, reach.state.value)
    device.value = true
    reach.networkBack()
    runCurrent()
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun everyCallOfTheClientIsReported() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    var down = true
    val server = Interceptor { chain ->
      if (down) throw ConnectException("Connection refused")
      Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(403).message("Forbidden").body("".toResponseBody()).build()
    }
    val client = OkHttpClient.Builder().addInterceptor(reach.interceptor { failure(FailureKind.REFUSED) }).addInterceptor(server).build()
    val request = Request.Builder().url("https://api.test/version").build()
    runCatching { client.newCall(request).execute() }
    runCurrent()
    assertEquals(ReachState.Unreachable(failure(FailureKind.REFUSED)), reach.state.value)
    down = false
    client.newCall(request).execute().close()
    runCurrent()
    // A refusal is an answer: the server is reached.
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun oneRuleTurnsTheActionsOff() {
    val cut = ReachState.Unreachable(failure(FailureKind.NO_ANSWER))
    assertNull(actionsOff(readOnly = false, ReachState.Reachable))
    assertEquals(ActionsOff.READ_ONLY, actionsOff(readOnly = true, ReachState.DeviceOffline))
    assertEquals(ActionsOff.OFFLINE, actionsOff(readOnly = false, ReachState.DeviceOffline))
    assertEquals(ActionsOff.OFFLINE, actionsOff(readOnly = false, ReachState.DeviceOffline, talos = true))
    assertEquals(ActionsOff.UNREACHABLE, actionsOff(readOnly = false, cut))
    // The machines may answer the Talos API while the API server does not.
    assertNull(actionsOff(readOnly = false, cut, talos = true))
  }
}
