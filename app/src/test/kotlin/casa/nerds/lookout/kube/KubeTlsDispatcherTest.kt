package casa.nerds.lookout.kube

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One cluster's calls that get no answer leave another cluster's calls their way, on the same host too. */
class KubeTlsDispatcherTest {

  private fun context(server: String) = ResolvedContext("c", server, caPem = null, insecureSkipTlsVerify = false, namespace = null, auth = Auth.Token("t"))

  @Test
  fun callsHungOnOneClusterDoNotHoldAnotherOnTheSameHost() = runBlocking {
    val silent = "https://127.0.0.1:6443"
    val answers = "https://127.0.0.1:7443"
    // As many as OkHttp lets run at once to one host name.
    val hung = Dispatcher().maxRequestsPerHost
    val entered = CountDownLatch(hung)
    val release = CountDownLatch(1)
    // Answers in place of the network: the first API server holds every call, the other answers at once.
    val base =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          if (chain.request().url.port == 6443) {
            entered.countDown()
            release.await()
            throw IOException("released")
          }
          Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("{}".toResponseBody()).build()
        }
        .build()
    val a = KubeClient(silent, KubeTls.client(context(silent), base))
    val b = KubeClient(answers, KubeTls.client(context(answers), base))
    try {
      repeat(hung) { async(Dispatchers.IO) { runCatching { a.raw("/api/v1/pods") } } }
      assertTrue(withContext(Dispatchers.IO) { entered.await(10, TimeUnit.SECONDS) })
      assertEquals(JsonObject(emptyMap()), withTimeout(10_000) { b.raw("/api/v1/nodes") })
    } finally {
      release.countDown()
    }
  }
}
