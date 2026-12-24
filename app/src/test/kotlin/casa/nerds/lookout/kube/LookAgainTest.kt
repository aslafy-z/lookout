package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.testing.TakenRequest
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import java.io.IOException
import java.net.SocketException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A change that waits for the cluster looks at an object every second: what a look that gets no answer does to it. */
class LookAgainTest {
  private val server = FakeServer()
  private var looks = 0

  /** A change that waits [atMost] for the object at `/source` to say that it is done, then changes `/app`. */
  private class Waits(private val atMost: Duration) : ModuleWrite {
    override val namespace = "flux"
    override val name = "app"
    override val module = IntegrationKind.FLUX
    override val label = R.string.write_flux_reconcile
    override val title = R.string.write_flux_reconcile_title
    override val effect = R.string.write_flux_reconcile_effect

    override suspend fun send(api: WriteApi): Sent {
      val _ = api.until("/source", atMost, raw("late")) { it.text("done") == "yes" }
      return api.patch("/app", "{}")
    }
  }

  /** Sends the change while [look] answers each look at the source, the first being 1. */
  private fun send(atMost: Duration = Duration.ofSeconds(20), look: (Int) -> MockResponse): Result<Sent> {
    server.dispatcher = { r: TakenRequest -> if (r.method == "GET") look(++looks) else MockResponse(body = "{}") }
    return runCatching { runBlocking { KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(Waits(atMost), dryRun = false) } }
  }

  private val done = MockResponse(body = """{"done":"yes"}""")

  @Test
  fun aLookLostOnTheWayIsMadeAgain() {
    assertEquals("/app", send { if (it == 1) throw SocketException("Connection reset") else done }.getOrThrow().path)
    assertEquals(2, looks)
  }

  @Test
  fun aLookABusyServerTurnsAwayIsMadeAgain() {
    assertEquals("/app", send { if (it < 3) MockResponse(code = if (it == 1) 503 else 429) else done }.getOrThrow().path)
    assertEquals(3, looks)
  }

  @Test
  fun aRefusalEndsTheWaitAtOnce() {
    val failure = send { MockResponse(code = 403) }.exceptionOrNull()
    assertEquals(403, (failure as KubeApiException).code)
    assertEquals(1, looks)
  }

  @Test
  fun aWaitWhoseLastLookWasLostSaysSoAndNotThatTheClusterIsLate() {
    val lost = send(Duration.ofMillis(300)) { throw SocketException("Connection reset") }.exceptionOrNull()
    assertTrue("ended with $lost", lost is IOException && lost !is KubeApiException)
    val late = send(Duration.ofMillis(300)) { MockResponse(body = "{}") }.exceptionOrNull()
    assertTrue("ended with $late", late is TxtException)
  }

  @Test
  fun aLookThatHangsDoesNotOutlastTheWait() {
    val hung = CountDownLatch(1)
    val began = System.nanoTime()
    val failure =
      try {
        send(Duration.ofMillis(300)) {
          val _ = hung.await(20, TimeUnit.SECONDS)
          done
        }.exceptionOrNull()
      } finally {
        hung.countDown()
      }
    assertTrue("ended with $failure", failure is TxtException)
    assertTrue("waited for the look", TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began) < 15)
  }
}
