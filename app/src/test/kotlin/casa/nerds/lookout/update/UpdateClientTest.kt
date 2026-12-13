package casa.nerds.lookout.update

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.io.File
import java.net.ConnectException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateClientTest {
  @get:Rule val folder = TemporaryFolder()

  /** GitHub, answered in process: no socket, so no read timeout of a loaded machine fails a test. */
  private val server = FakeServer("https://github.test")

  /** What the client waited, in milliseconds, between its tries; nothing is slept. */
  private val waited = mutableListOf<Long>()

  private fun client(online: Boolean = true) = UpdateClient(server.client, downloads = server.url("/dl").toString(), api = server.url("/api").toString(), wait = { waited += it }, online = { online })

  // SHA-256 of "test".
  private val sha = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"

  private fun manifest(name: String, channel: String, sha256: String = sha, size: Long = 4) =
    """{"versionCode":140,"versionName":"$name","channel":"$channel","apk":"lookout-$name.apk","sha256":"$sha256","size":$size}"""

  private fun fails(block: suspend () -> Unit): String = assertThrows(UpdateException::class.java) { runTest { block() } }.en()

  @Test
  fun edgeReadsTheManifestOfTheEdgeReleaseWithoutTheApi() = runTest {
    server.enqueue(MockResponse(body = manifest("edge-140-abc1234", "edge")))
    assertEquals("edge-140-abc1234", client().latest(Channel.EDGE)!!.versionName)
    assertEquals("/dl/edge/lookout-edge.json", server.takeRequest().target)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun stableFindsTheNewestTagThenReadsItsManifest() = runTest {
    server.enqueue(MockResponse(body = """[{"tag_name":"edge"},{"tag_name":"v1.4.0"},{"tag_name":"v2.0.1"}]"""))
    server.enqueue(MockResponse(body = manifest("2.0.1", "stable")))
    assertEquals("2.0.1", client().latest(Channel.STABLE)!!.versionName)
    assertEquals("/api/releases?per_page=100", server.takeRequest().target)
    assertEquals("/dl/v2.0.1/version.json", server.takeRequest().target)
  }

  @Test
  fun stableWithoutATaggedReleaseHasNothing() = runTest {
    server.enqueue(MockResponse(body = """[{"tag_name":"edge"}]"""))
    assertNull(client().latest(Channel.STABLE))
  }

  @Test
  fun edgeTriesAgainWithinSecondsWhileTheReleaseIsBeingReplaced() = runTest {
    repeat(2) { server.enqueue(MockResponse(code = 404)) }
    server.enqueue(MockResponse(body = manifest("edge-141-def5678", "edge")))
    assertEquals("edge-141-def5678", client().latest(Channel.EDGE)!!.versionName)
    assertEquals(UpdateClient.EDGE_RETRIES.take(2), waited)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun onlyAMissingManifestIsTriedAgain() {
    server.enqueue(MockResponse(code = 500))
    assertTrue(fails { client().latest(Channel.EDGE) }.contains("HTTP 500"))
    assertEquals(emptyList<Long>(), waited)
  }

  @Test
  fun saysWhenTheReleaseHasNoManifestOrGithubRefuses() {
    repeat(UpdateClient.EDGE_RETRIES.size + 1) { server.enqueue(MockResponse(code = 404)) }
    assertEquals("Release edge has no lookout-edge.json", fails { client().latest(Channel.EDGE) })
    assertEquals(UpdateClient.EDGE_RETRIES, waited)
    waited.clear()
    server.enqueue(MockResponse(code = 403))
    assertTrue(fails { client().latest(Channel.STABLE) }.contains("rate limit"))
    server.enqueue(MockResponse(code = 500))
    assertTrue(fails { client().latest(Channel.EDGE) }.contains("HTTP 500"))
  }

  @Test
  fun keepsADownloadThatMatchesItsHash() = runTest {
    val release = ReleaseManifest.parse(manifest("edge-140-abc1234", "edge"), Channel.EDGE)
    val into = File(folder.root, "update.apk")
    val progress = mutableListOf<Float>()
    server.enqueue(MockResponse(body = "test"))
    client().download(release, into, progress::add)
    assertEquals("test", into.readText())
    assertEquals(1f, progress.last())
    assertEquals("/dl/edge/lookout-edge-140-abc1234.apk", server.takeRequest().target)
    assertEquals(listOf("update.apk"), folder.root.list()!!.toList())
  }

  @Test
  fun dropsADownloadThatDoesNotMatch() {
    val into = File(folder.root, "update.apk")
    val cases =
      listOf(
        "tess" to manifest("edge-140-abc1234", "edge"),
        "tes" to manifest("edge-140-abc1234", "edge"),
        "testing" to manifest("edge-140-abc1234", "edge"),
        "test" to manifest("edge-140-abc1234", "edge", sha256 = "0".repeat(64)),
      )
    cases.forEach { (body, text) ->
      server.enqueue(MockResponse(body = body))
      fails { client().download(ReleaseManifest.parse(text, Channel.EDGE), into) {} }
      assertFalse(body, into.exists())
      assertEquals(body, 0, folder.root.list()!!.size)
    }
    server.enqueue(MockResponse(code = 404))
    // A 404 means a newer build replaced the APK: the updater checks again on that error.
    assertTrue(fails { client().download(ReleaseManifest.parse(cases[0].second, Channel.EDGE), into) {} }.contains("no longer on GitHub"))
  }

  @Test
  fun aFailureOnTheWayToGithubIsSaidInItsKind() {
    val release = ReleaseManifest.parse(manifest("edge-140-abc1234", "edge"), Channel.EDGE)
    val into = File(folder.root, "update.apk")
    // Nothing listens at the address: what OkHttp throws for a refused connection.
    server.dispatcher = { throw ConnectException("Failed to connect to github.test/127.0.0.1:443").apply { initCause(ConnectException("Connection refused")) } }
    assertEquals("GitHub does not answer: check the VPN, or the network on the way.", fails { client().download(release, into) {} })
    assertEquals("This device is offline: try again once it is back.", fails { client(online = false).download(release, into) {} })
    assertEquals("This device is offline: try again once it is back.", fails { client(online = false).latest(Channel.EDGE) })
  }
}
