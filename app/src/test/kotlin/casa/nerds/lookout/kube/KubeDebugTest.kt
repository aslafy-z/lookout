package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KubeDebugTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun debug() = KubeDebug(server.url("").toString().trimEnd('/'), OkHttpClient())

  private fun pod(text: String): JsonObject = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  /** A pod with two debug containers of Lookout for `app`, one of kubectl, in the given states. */
  private fun pod(first: String, second: String): JsonObject =
    pod(
      """
      {"spec":{"ephemeralContainers":[
        {"name":"lookout-debug-aaaaa","targetContainerName":"app"},
        {"name":"debugger-x7k2p","targetContainerName":"app"},
        {"name":"lookout-debug-bbbbb","targetContainerName":"app"},
        {"name":"lookout-debug-ccccc","targetContainerName":"sidecar"}]},
       "status":{"ephemeralContainerStatuses":[
        {"name":"lookout-debug-aaaaa","state":$first},
        {"name":"debugger-x7k2p","state":{"running":{}}},
        {"name":"lookout-debug-bbbbb","state":$second},
        {"name":"lookout-debug-ccccc","state":{"running":{}}}]}}
      """
    )

  @Test
  fun thePatchAddsASleepingContainerThatPassesRestrictedPodSecurity() {
    assertEquals(
      """{"spec":{"ephemeralContainers":[{"name":"lookout-debug-ab12c","image":"busybox:stable","command":["sleep","3600"],"targetContainerName":"pause",""" +
        """"securityContext":{"runAsNonRoot":true,"runAsUser":65534,"runAsGroup":65534,"allowPrivilegeEscalation":false,"capabilities":{"drop":["ALL"]},"seccompProfile":{"type":"RuntimeDefault"}}}]}}""",
      KubeDebug.patch("lookout-debug-ab12c", "busybox:stable", "pause"),
    )
    assertEquals("/api/v1/namespaces/shell/pods/pause/ephemeralcontainers", KubeDebug.patchPath("shell", "pause"))
  }

  @Test
  fun aContainerAddedNextToNoneNamesNoTarget() {
    val patch = KubeDebug.patch("lookout-debug-ab12c", "busybox:stable", null)
    assertFalse(patch, "targetContainerName" in patch)
    assertTrue(patch, """"command":["sleep","3600"],"securityContext"""" in patch)
  }

  @Test
  fun withNoContainerToGoNextToAnyRunningDebugContainerServes() {
    val terminated = """{"terminated":{"reason":"Completed","exitCode":0}}"""
    assertEquals("lookout-debug-ccccc", KubeDebug.running(pod(terminated, terminated), null))
  }

  @Test
  fun newNamesCarryThePrefixAndFiveCharactersANameMayHave() {
    val name = KubeDebug.newName()
    assertTrue(Regex("lookout-debug-[a-z0-9]{5}").matches(name))
    assertFalse(name == KubeDebug.newName() && name == KubeDebug.newName())
  }

  @Test
  fun theRunningDebugContainerOfTheSameTargetIsFoundAgain() {
    val terminated = """{"terminated":{"reason":"Completed","exitCode":0}}"""
    val running = """{"running":{"startedAt":"2026-12-05T10:00:00Z"}}"""
    assertEquals("lookout-debug-bbbbb", KubeDebug.running(pod(terminated, running), "app"))
    assertEquals("lookout-debug-aaaaa", KubeDebug.running(pod(running, running), "app"))
    assertEquals("lookout-debug-aaaaa", KubeDebug.running(pod(running, terminated), "app"))
    assertNull(KubeDebug.running(pod(terminated, terminated), "app"))
    assertEquals("lookout-debug-ccccc", KubeDebug.running(pod(terminated, terminated), "sidecar"))
    assertNull(KubeDebug.running(pod(running, running), "other"))
    assertNull(KubeDebug.running(pod("""{"spec":{"containers":[{"name":"app"}]},"status":{}}"""), "app"))
  }

  @Test
  fun theStateTellsRunningWaitingAndStopped() {
    val waiting = """{"waiting":{"reason":"ErrImagePull","message":"pull access denied"}}"""
    val pod = pod(waiting, """{"terminated":{"reason":"Error","exitCode":1}}""")
    assertEquals(DebugState(running = false, reason = "ErrImagePull", message = "pull access denied"), KubeDebug.state(pod, "lookout-debug-aaaaa"))
    assertEquals(DebugState(running = false, terminated = true, reason = "Error"), KubeDebug.state(pod, "lookout-debug-bbbbb"))
    assertEquals(DebugState(running = true), KubeDebug.state(pod, "lookout-debug-ccccc"))
    assertEquals(DebugState(running = false), KubeDebug.state(pod, "lookout-debug-zzzzz"))
  }

  @Test
  fun addingPatchesTheSubresourceAndADryRunSaysSo() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    server.enqueue(MockResponse(body = "{}"))
    val sent = debug().add("shell", "pause", "pause", "lookout-debug-ab12c", "busybox:stable", dryRun = true)
    debug().add("shell", "pause", "pause", "lookout-debug-ab12c", "busybox:stable", dryRun = false)

    val checked = server.takeRequest()
    assertEquals("PATCH", checked.method)
    assertEquals("/api/v1/namespaces/shell/pods/pause/ephemeralcontainers?fieldManager=lookout&dryRun=All", checked.target)
    assertEquals("application/strategic-merge-patch+json; charset=utf-8", checked.headers["Content-Type"])
    assertEquals(KubeDebug.patch("lookout-debug-ab12c", "busybox:stable", "pause"), checked.body!!.utf8())
    assertEquals("/api/v1/namespaces/shell/pods/pause/ephemeralcontainers?fieldManager=lookout", server.takeRequest().target)
    assertEquals(Sent("PATCH", "/api/v1/namespaces/shell/pods/pause/ephemeralcontainers", KubeDebug.patch("lookout-debug-ab12c", "busybox:stable", "pause")), sent)
  }

  @Test
  fun anAdmissionRefusalKeepsTheServersMessage() = runTest {
    val message = """pods "pause" is forbidden: violates PodSecurity "restricted:latest": unrestricted capabilities"""
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":${kotlinx.serialization.json.JsonPrimitive(message)}}"""))
    val error = runCatching { debug().add("shell", "pause", "pause", "lookout-debug-ab12c", "busybox:stable", dryRun = true) }.exceptionOrNull() as KubeApiException
    assertEquals(403, error.code)
    assertEquals(message, error.en())
  }

  @Test
  fun waitingEndsWhenTheContainerRunsAndFailsInTheKubeletsWordsWhenItCannot() = runTest {
    fun status(state: String) = MockResponse(body = """{"status":{"ephemeralContainerStatuses":[{"name":"lookout-debug-ab12c","state":$state}]}}""")
    server.enqueue(MockResponse(body = """{"status":{}}"""))
    server.enqueue(status("""{"waiting":{"reason":"ContainerCreating"}}"""))
    server.enqueue(status("""{"running":{}}"""))
    debug().awaitRunning("shell", "pause", "lookout-debug-ab12c")
    assertEquals("/api/v1/namespaces/shell/pods/pause", server.takeRequest().target)

    server.enqueue(status("""{"waiting":{"reason":"ErrImagePull","message":"pull access denied for nope"}}"""))
    val error = runCatching { debug().awaitRunning("shell", "pause", "lookout-debug-ab12c") }.exceptionOrNull()
    assertTrue(error is DebugContainerException)
    assertEquals("ErrImagePull: pull access denied for nope", error!!.en())
  }
}
