package casa.nerds.lookout.talos

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * The control planes a talosconfig context names ([urls], in its order), one of which takes every
 * call. When it cannot be connected to, the next one takes the call, and the ones after it once
 * it answered. Only a call of which nothing was sent moves: a change the machine may have
 * received is never asked twice.
 */
class TalosEndpoints(private val urls: List<HttpUrl>) : Interceptor {

  /** The tag of a call that is opened again by itself when it ends: a followed log, a watch. */
  object Reopened

  /** The one in use, by its place in [urls]. */
  @Volatile
  var current = 0
    private set

  /** A call under way: the endpoint it went [to], whether anything of it was [sent], since when, and whether it [reopens] when it is cut ([Reopened]). */
  private class Attempt(val since: Long) {
    @Volatile var to = 0
    @Volatile var sent = false
    @Volatile var reopens = false
  }

  private val attempts = ConcurrentHashMap<Call, Attempt>()
  private val pool = ConnectionPool()

  /** When an endpoint last answered anything (`System.nanoTime`). */
  @Volatile private var answeredAt = Long.MIN_VALUE

  private val events =
    object : EventListener() {
      override fun callStart(call: Call) {
        attempts[call] = Attempt(System.nanoTime())
      }

      override fun requestHeadersStart(call: Call) {
        attempts[call]?.sent = true
      }

      override fun responseHeadersEnd(call: Call, response: Response) {
        answeredAt = System.nanoTime()
      }

      override fun callEnd(call: Call) {
        attempts.remove(call)
      }

      override fun callFailed(call: Call, ioe: IOException) {
        val attempt = attempts.remove(call) ?: return
        // Nothing answered since this call was sent: its connection may lead to a machine that is
        // off, which only a new one tells.
        if (attempt.sent && answeredAt < attempt.since) pool.evictAll()
      }
    }

  /** [http] with its calls going to these endpoints, on connections of their own. */
  fun on(http: OkHttpClient): OkHttpClient = http.newBuilder().connectionPool(pool).eventListenerFactory { events }.addInterceptor(this).build()

  override fun intercept(chain: Interceptor.Chain): Response {
    val attempt = attempts.getOrPut(chain.call()) { Attempt(System.nanoTime()) }
    attempt.reopens = chain.request().tag(Reopened::class.java) != null
    val first = current
    var failure: IOException? = null
    for (step in urls.indices) {
      val at = (first + step) % urls.size
      attempt.to = at
      // The last one left has the whole time to connect: a far network may need it.
      val next = if (step < urls.lastIndex) chain.withConnectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS) else chain
      try {
        val response = next.proceed(chain.request().let { r -> r.newBuilder().url(r.url.newBuilder().scheme(urls[at].scheme).host(urls[at].host).port(urls[at].port).build()).build() })
        if (step > 0) moved(first, at)
        return response
      } catch (e: IOException) {
        if (attempt.sent || chain.call().isCanceled()) throw e
        // When none can be reached, the first one tried says why.
        if (failure == null) failure = e
      }
    }
    throw failure ?: IOException("no endpoint")
  }

  /** [to] answered where [from] could not be connected to: the streams still open on [from] may hear nothing more, and those that open again end so that they do. A shell, a snapshot or a download is left to its connection, which may still work and whose ping ends it otherwise. */
  private fun moved(from: Int, to: Int) {
    synchronized(this) { if (current == from) current = to }
    attempts.forEach { (call, a) -> if (a.reopens && a.sent && a.to == from) call.cancel() }
  }

  private companion object {
    /** How long one endpoint may take to connect while another is left to try: two that are off leave time to a third within the 10 s of a call ([talosCall]). */
    const val CONNECT_SECONDS = 3
  }
}
