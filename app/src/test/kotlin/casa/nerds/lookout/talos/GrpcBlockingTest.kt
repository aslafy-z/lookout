package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.testing.FakeServer
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talos calls that get no answer leave the Kubernetes reads of the app their threads. */
class GrpcBlockingTest {

  @Test
  fun talosCallsThatNeverAnswerLeaveKubernetesReadsTheirThreads() = runBlocking {
    // As many as Dispatchers.IO has threads: the calls and streams of machines that never answer.
    val hung = maxOf(IO_THREADS, Runtime.getRuntime().availableProcessors())
    val entered = CountDownLatch(hung)
    val release = CountDownLatch(1)
    val talos = FakeServer("http://talos.test")
    talos.dispatcher = {
      entered.countDown()
      release.await()
      throw IOException("released")
    }
    val kube = FakeServer("http://api.test")
    kube.dispatcher = { MockResponse.Builder().addHeader("Content-Type", "application/json").body("{}").build() }
    val grpc = Grpc("http://talos.test", talos.client)
    val reads = KubeClient("http://api.test", kube.client)
    val calls =
      (0 until hung).map { i ->
        launch(Dispatchers.Default) {
          // Half one-answer calls, half streams that stay open: both block a thread until the machine answers.
          val _ = runCatching { if (i % 2 == 0) grpc.unary("machine.MachineService/Version", byteArrayOf()) else grpc.follow("machine.MachineService/Logs", byteArrayOf()).collect {} }
        }
      }
    try {
      assertTrue("${entered.count} of $hung Talos calls never reached the machine", entered.await(10, TimeUnit.SECONDS))
      // Awaited apart: a read that waits for a thread would hold a timeout around it until one is free.
      val read = async(Dispatchers.Default) { reads.raw("/api/v1/nodes") }
      assertEquals("the Kubernetes read found no thread", JsonObject(emptyMap()), withTimeoutOrNull(10_000) { read.await() })
    } finally {
      release.countDown()
      calls.forEach { it.cancelAndJoin() }
    }
  }

  private companion object {
    /** The threads of Dispatchers.IO when no system property sets them. */
    const val IO_THREADS = 64
  }
}
