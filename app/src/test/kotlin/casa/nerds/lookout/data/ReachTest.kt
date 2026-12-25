package casa.nerds.lookout.data

import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.text.raw
import java.net.ConnectException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import casa.nerds.lookout.kube.KubeClient
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReachTest {
  private fun failure(kind: FailureKind) = ReadFailure(kind, raw(kind.name), raw(kind.name))

  @Test
  fun aFewNamespacesAreAskedWhatTheyAllow() {
    fun access(every: Boolean, vararg namespaces: String) = AccessView(everyNamespace = every, namespaces = namespaces.toList(), nodes = false)
    assertEquals(listOf("shop", "blog"), heldTo(access(false, "shop", "blog")))
    assertNull("they read the whole cluster", heldTo(access(true)))
    assertNull("none is known", heldTo(access(false)))
    assertNull("too many to ask", heldTo(access(false, *Array(11) { "team-$it" })))
  }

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
    val _ = runCatching { client.newCall(request).execute() }
    runCurrent()
    assertEquals(ReachState.Unreachable(failure(FailureKind.REFUSED)), reach.state.value)
    down = false
    client.newCall(request).execute().close()
    runCurrent()
    // A refusal is an answer: the server is reached.
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun credentialsThatOnlyReadTurnTheChangesOffBeforeTheReadOnlySwitch() {
    val cut = ReachState.Unreachable(failure(FailureKind.NO_ANSWER))
    assertEquals(ActionsOff.CREDENTIALS, actionsOff(readOnly = false, ReachState.Reachable, mayWrite = false))
    // Turning the switch off would not help.
    assertEquals(ActionsOff.CREDENTIALS, actionsOff(readOnly = true, ReachState.Reachable, mayWrite = false))
    assertEquals(ActionsOff.OFFLINE, actionsOff(readOnly = false, ReachState.DeviceOffline, mayWrite = false))
    assertEquals(ActionsOff.UNREACHABLE, actionsOff(readOnly = false, cut, mayWrite = false))
    // The Talos API has roles of its own.
    assertNull(actionsOff(readOnly = false, ReachState.Reachable, talos = true, mayWrite = false))
  }

  @Test
  fun oneRuleTurnsTheActionsOff() {
    val cut = ReachState.Unreachable(failure(FailureKind.NO_ANSWER))
    assertNull(actionsOff(readOnly = false, ReachState.Reachable))
    assertEquals(ActionsOff.READ_ONLY, actionsOff(readOnly = true, ReachState.Reachable))
    // What turning read-only off cannot fix is told first: nothing that needs the cluster runs.
    assertEquals(ActionsOff.OFFLINE, actionsOff(readOnly = true, ReachState.DeviceOffline))
    assertEquals(ActionsOff.UNREACHABLE, actionsOff(readOnly = true, cut))
    // A Talos action on a read-only cluster whose API server alone does not answer is off for read-only.
    assertEquals(ActionsOff.READ_ONLY, actionsOff(readOnly = true, cut, talos = true))
    assertEquals(ActionsOff.OFFLINE, actionsOff(readOnly = false, ReachState.DeviceOffline))
    assertEquals(ActionsOff.OFFLINE, actionsOff(readOnly = false, ReachState.DeviceOffline, talos = true))
    assertEquals(ActionsOff.UNREACHABLE, actionsOff(readOnly = false, cut))
    // The machines may answer the Talos API while the API server does not.
    assertNull(actionsOff(readOnly = false, cut, talos = true))
  }

  @Test
  fun logsFollowTheReachAlone() {
    val cut = ReachState.Unreachable(failure(FailureKind.NO_ANSWER))
    val asked = mutableListOf<Boolean>()
    val held = { v: Boolean -> { asked += v; v } }
    // Reached, a log opens whatever is held; the read-only switch is not asked: it keeps no read from a cluster.
    assertNull(logsOff(ReachState.Reachable, held(false)))
    assertTrue(asked.isEmpty())
    assertEquals(ActionsOff.OFFLINE, logsOff(ReachState.DeviceOffline, held(false)))
    assertEquals(ActionsOff.UNREACHABLE, logsOff(cut, held(false)))
    assertNull(logsOff(ReachState.DeviceOffline, held(true)))
    assertNull(logsOff(cut, held(true)))
    assertEquals(4, asked.size)
  }

  @Test
  fun aTalosReadIsOffOnlyOffline() {
    val cut = ReachState.Unreachable(failure(FailureKind.NO_ANSWER))
    assertNull(talosReadOff(ReachState.Reachable))
    assertNull(talosReadOff(cut))
    assertEquals(ActionsOff.OFFLINE, talosReadOff(ReachState.DeviceOffline))
  }

  @Test
  fun anUnansweringServerIsAskedOnlyWhileAScreenShowsItLessOftenAsItGoesOn() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    val shown = MutableStateFlow(true)
    val asked = mutableListOf<Long>()
    backgroundScope.probeWhileUnreachable(reach, shown, first = 5_000, most = 20_000) { asked += testScheduler.currentTime }
    advanceTimeBy(60_000)
    // Reachable: nothing asked.
    assertEquals(emptyList<Long>(), asked)
    val start = testScheduler.currentTime
    reach.failed(failure(FailureKind.NO_ANSWER))
    advanceTimeBy(46_000)
    assertEquals(listOf(5_000L, 15_000L, 35_000L), asked.map { it - start })
    // The screen goes: no more asks.
    shown.value = false
    advanceTimeBy(120_000)
    assertEquals(3, asked.size)
    // It comes back, the server answers: the asks start over, then stop.
    shown.value = true
    advanceTimeBy(5_001)
    assertEquals(4, asked.size)
    reach.answered()
    advanceTimeBy(120_000)
    assertEquals(4, asked.size)
  }

  @Test
  fun aFailureOfTheSameKindDoesNotPutTheNextAskOff() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    var asked = 0
    backgroundScope.probeWhileUnreachable(reach, MutableStateFlow(true), first = 5_000, most = 20_000) { asked++ }
    reach.failed(ReadFailure(FailureKind.NO_ANSWER, raw("a"), raw("timeout one")))
    advanceTimeBy(3_000)
    reach.failed(ReadFailure(FailureKind.NO_ANSWER, raw("a"), raw("timeout two")))
    advanceTimeBy(2_001)
    assertEquals(1, asked)
  }

  @Test
  fun onlyAFailureToConnectSaysTheServerIsCutOff() {
    assertTrue(Reach.connectFailed(java.net.UnknownHostException("api.test")))
    assertTrue(Reach.connectFailed(ConnectException("Connection refused")))
    assertTrue(Reach.connectFailed(java.net.NoRouteToHostException()))
    assertTrue(Reach.connectFailed(java.net.SocketTimeoutException("failed to connect to api.test (port 6443) after 10000ms")))
    assertTrue(Reach.connectFailed(java.io.IOException("wrapped", ConnectException("Connection refused"))))
    // Connected, then waited: a hung proxied service, a slow log.
    assertFalse(Reach.connectFailed(java.net.SocketTimeoutException("timeout")))
    assertFalse(Reach.connectFailed(java.net.SocketTimeoutException("Read timed out")))
    assertFalse(Reach.connectFailed(java.io.IOException("unexpected end of stream")))
  }

  @Test
  fun aCallThatConnectedAndHungOrWasCancelledTellsNothing() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    val hung = Interceptor { throw java.net.SocketTimeoutException("timeout") }
    val client = OkHttpClient.Builder().addInterceptor(reach.interceptor { failure(FailureKind.NO_ANSWER) }).addInterceptor(hung).build()
    val _ = runCatching { client.newCall(Request.Builder().url("https://api.test/api/v1/namespaces/x/services/y/proxy/").build()).execute() }
    val refusing = OkHttpClient.Builder().addInterceptor(reach.interceptor { failure(FailureKind.REFUSED) }).addInterceptor { throw ConnectException("Connection refused") }.build()
    val call = refusing.newCall(Request.Builder().url("https://api.test/version").build())
    call.cancel()
    val _ = runCatching { call.execute() }
    runCurrent()
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun aTimeoutOnAnOpenConnectionAsksForAFreshLookButNotOnAProxiedService() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    var suspects = 0
    backgroundScope.launch { reach.suspects.collect { suspects++ } }
    runCurrent()
    val timesOut = OkHttpClient.Builder().addInterceptor(reach.interceptor { failure(FailureKind.NO_ANSWER) }).addInterceptor { throw java.net.SocketTimeoutException("timeout") }.build()
    val _ = runCatching { timesOut.newCall(Request.Builder().url("https://api.test/api/v1/pods").build()).execute() }
    runCurrent()
    assertEquals(1, suspects)
    val _ = runCatching { timesOut.newCall(Request.Builder().url("https://api.test/api/v1/namespaces/m/services/vm:8429/proxy/api/v1/query").build()).execute() }
    runCurrent()
    assertEquals(1, suspects)
    // Nothing decided yet: the fresh look does.
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun aVpnTurnedOnIsANetworkFound() = runTest {
    val network = MutableStateFlow<String?>("wifi")
    val online = MutableStateFlow(true)
    val found = mutableListOf<String>()
    backgroundScope.launch { networksFound(network, online).collect { found += it } }
    runCurrent()
    // The network the app started on is not found: its reads have just been made.
    assertEquals(emptyList<String>(), found)
    network.value = "vpn"
    runCurrent()
    assertEquals(listOf("vpn"), found)
    // Lost, then the same again, whichever of the two is told first.
    online.value = false
    runCurrent()
    network.value = null
    runCurrent()
    network.value = "wifi"
    runCurrent()
    online.value = true
    runCurrent()
    assertEquals(listOf("vpn", "wifi"), found)
  }

  @Test
  fun aNetworkFoundAgainAsksOnlyTheClusterAScreenShows() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    val done = mutableListOf<String>()
    reach.failed(failure(FailureKind.REFUSED))
    backgroundScope.networkBack(reach, active = false, { done += "retry" }, { done += "relist" }, { done += "probe" })
    runCurrent()
    assertEquals(listOf("retry"), done)
    assertEquals(ReachState.Reachable, reach.state.value)
    done.clear()
    backgroundScope.networkBack(reach, active = true, { done += "retry" }, { done += "relist" }, { done += "probe" })
    runCurrent()
    assertEquals(listOf("retry", "relist", "probe"), done)
  }

  @Test
  fun aSlowCallSaysSomethingOnlyOfTheApiServerItself() {
    fun tells(url: String) = Reach.tells(url.toHttpUrl())
    assertTrue(tells("https://api.test/api/v1/pods"))
    assertTrue(tells("https://api.test/version"))
    assertFalse(tells("https://api.test/api/v1/namespaces/m/services/vm:8429/proxy/api/v1/query"))
    assertFalse(tells("https://api.test/api/v1/events?watch=true&resourceVersion=1"))
    assertFalse(tells("https://api.test/api/v1/namespaces/m/pods/web/log?follow=true"))
  }

  @Test
  fun aProbeThatTimesOutAsksForNoOtherProbe() = runTest {
    // A server that accepts and never answers: the probe's own read timeout is the ask, not a reason for another.
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    var suspects = 0
    backgroundScope.launch { reach.suspects.collect { suspects++ } }
    runCurrent()
    val silent = OkHttpClient.Builder().addInterceptor(reach.interceptor { failure(FailureKind.NO_ANSWER) }).addInterceptor { throw java.net.SocketTimeoutException("Read timed out") }.build()
    val probe = Request.Builder().url("https://api.test/version").tag(KubeClient.Probe::class.java, KubeClient.Probe).build()
    val _ = runCatching { silent.newCall(probe).execute() }
    runCurrent()
    assertEquals(0, suspects)
    assertEquals(ReachState.Reachable, reach.state.value)
  }

  @Test
  fun aCallOnlySlowWhileOthersAreAnsweredAsksForNothing() = runTest {
    val reach = Reach(MutableStateFlow(true), backgroundScope)
    var suspects = 0
    backgroundScope.launch { reach.suspects.collect { suspects++ } }
    runCurrent()
    // The big list times out, but another call was answered meanwhile: the server is there.
    val answersMeanwhile = Interceptor { reach.answered(); throw java.net.SocketTimeoutException("timeout") }
    val client = OkHttpClient.Builder().addInterceptor(reach.interceptor { failure(FailureKind.NO_ANSWER) }).addInterceptor(answersMeanwhile).build()
    val _ = runCatching { client.newCall(Request.Builder().url("https://api.test/apis/apps/v1/replicasets").build()).execute() }
    runCurrent()
    assertEquals(0, suspects)
  }
}
