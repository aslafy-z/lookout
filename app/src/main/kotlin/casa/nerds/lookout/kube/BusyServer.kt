package casa.nerds.lookout.kube

import java.io.IOException
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.Response

/**
 * A read that the API server turns away for now is asked again when it says to (429 with
 * `Retry-After`), as kubectl does. While it starts, it answers that until the lists it keeps in
 * memory are filled, and at any time when it gets more calls than it takes. Past [PATIENCE_S] in
 * all, or without a time to wait, its answer is given as it is. A write is sent once, and so is a
 * call to a service behind the API server's proxy, whose limits are its own. A probe wants to know
 * whether the server answers, and that is an answer.
 */
internal class BusyServer(private val pause: (Long) -> Unit = { Thread.sleep(it) }) : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response {
    val request = chain.request()
    var response = chain.proceed(request)
    if (request.method != "GET" || "/proxy" in request.url.encodedPath || request.tag(KubeClient.Probe::class.java) != null) return response
    var left = PATIENCE_S
    while (response.code == TOO_MANY) {
      val wait = response.header("Retry-After")?.toLongOrNull()?.coerceAtLeast(1)?.takeIf { it <= left } ?: return response
      left -= wait
      response.close()
      hold(wait, chain.call())
      response = chain.proceed(request)
    }
    return response
  }

  /** Waits [seconds], and no longer than [call] is wanted. */
  private fun hold(seconds: Long, call: Call) {
    repeat((seconds * STEPS).toInt()) {
      if (call.isCanceled()) throw IOException("Canceled")
      pause(1_000L / STEPS)
    }
  }

  companion object {
    /** The most one read waits, in all. */
    const val PATIENCE_S = 10L

    private const val TOO_MANY = 429

    /** How many times a second a wait looks whether it is still wanted. */
    private const val STEPS = 5
  }
}
