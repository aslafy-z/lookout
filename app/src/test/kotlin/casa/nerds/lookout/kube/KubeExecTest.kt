package casa.nerds.lookout.kube

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KubeExecTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun exec() = KubeExec(server.url("").toString().trimEnd('/'), OkHttpClient())

  /** An API server that answers the upgrade with [protocol] and sends [frames], then closes. */
  private fun upgrade(protocol: String?, vararg frames: ByteArray): MockResponse =
    MockResponse.Builder()
      .webSocketUpgrade(
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            frames.forEach { webSocket.send(it.toByteString()) }
            webSocket.close(1000, null)
          }
        }
      )
      .apply { if (protocol != null) addHeader("Sec-WebSocket-Protocol", protocol) }
      .build()

  @Test
  fun theExecUrlRepeatsCommandForEachArgument() {
    assertEquals(
      "/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&command=-c&command=ls%20-l%20%2Ftmp%20%26%26%20echo%20%24HOME&stdout=true&stderr=true",
      KubeExec.path("media", "web-1", "app", listOf("sh", "-c", "ls -l /tmp && echo \$HOME")),
    )
  }

  @Test
  fun upgradesOfferingV5ThenV4AndReadsTheChannels() = runTest {
    server.enqueue(
      upgrade(
        ExecChannel.V5,
        ExecChannel.frame(ExecChannel.STDOUT, ByteArray(0)),
        ExecChannel.frame(ExecChannel.STDOUT, "bin\netc\n".toByteArray()),
        ExecChannel.frame(ExecChannel.STDERR, "ls: /nope: No such file\n".toByteArray()),
        ExecChannel.frame(ExecChannel.ERROR, """{"status":"Failure","reason":"NonZeroExitCode","details":{"causes":[{"reason":"ExitCode","message":"1"}]}}""".toByteArray()),
      )
    )
    val events = exec().run("media", "web-1", "app", listOf("sh", "-c", "ls / /nope")).toList()

    val request = server.takeRequest()
    assertEquals("/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&command=-c&command=ls%20%2F%20%2Fnope&stdout=true&stderr=true", request.target)
    assertEquals("v5.channel.k8s.io, v4.channel.k8s.io", request.headers["Sec-WebSocket-Protocol"])
    assertEquals("websocket", request.headers["Upgrade"])

    assertEquals(3, events.size)
    val out = events[0] as ExecEvent.Output
    assertFalse(out.stderr)
    assertEquals("bin\netc\n", out.bytes.decodeToString())
    val err = events[1] as ExecEvent.Output
    assertTrue(err.stderr)
    assertEquals("ls: /nope: No such file\n", err.bytes.decodeToString())
    assertEquals(ExecEvent.Exit(ExecStatus.Exit(1)), events[2])
  }

  @Test
  fun anOlderServerAnswersV4() = runTest {
    server.enqueue(upgrade(ExecChannel.V4, ExecChannel.frame(ExecChannel.ERROR, """{"status":"Success"}""".toByteArray())))
    assertEquals(listOf<ExecEvent>(ExecEvent.Exit(ExecStatus.Success)), exec().run("a", "b", "c", listOf("true")).toList())
  }

  @Test
  fun aServerThatChoosesNoKnownProtocolIsRefused() = runTest {
    server.enqueue(upgrade(null, ExecChannel.frame(ExecChannel.ERROR, """{"status":"Success"}""".toByteArray())))
    val error = runCatching { exec().run("a", "b", "c", listOf("true")).toList() }.exceptionOrNull()
    assertTrue(error is java.io.IOException)
    assertTrue(error!!.message!!.contains("exec protocol"))
  }

  @Test
  fun aSocketClosedBeforeTheStatusIsADrop() = runTest {
    server.enqueue(upgrade(ExecChannel.V5, ExecChannel.frame(ExecChannel.STDOUT, "partial".toByteArray())))
    val error = runCatching { exec().run("a", "b", "c", listOf("sleep", "30")).toList() }.exceptionOrNull()
    assertTrue(error is java.io.IOException)
    assertFalse(error is KubeApiException)
  }

  @Test
  fun aRefusalBeforeTheUpgradeCarriesTheServerMessage() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"pods \"web-1\" is forbidden: cannot create resource \"pods/exec\""}"""))
    val error = runCatching { exec().run("media", "web-1", "app", listOf("sh")).toList() }.exceptionOrNull() as KubeApiException
    assertEquals(403, error.code)
    assertEquals("pods \"web-1\" is forbidden: cannot create resource \"pods/exec\"", error.message)
  }

  @Test
  fun asksWhetherExecMayBeCreated() = runTest {
    server.enqueue(MockResponse(body = """{"kind":"SelfSubjectAccessReview","status":{"allowed":true}}"""))
    server.enqueue(MockResponse(body = """{"status":{"allowed":false,"reason":"RBAC: no rule allows it"}}"""))
    assertEquals(ExecAccess(true, null), exec().mayExec("media"))
    assertEquals(ExecAccess(false, "RBAC: no rule allows it"), exec().mayExec("media"))
    val request = server.takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/apis/authorization.k8s.io/v1/selfsubjectaccessreviews", request.target)
    assertEquals(
      """{"apiVersion":"authorization.k8s.io/v1","kind":"SelfSubjectAccessReview","spec":{"resourceAttributes":{"namespace":"media","verb":"create","resource":"pods","subresource":"exec"}}}""",
      request.body!!.utf8(),
    )
  }
}
