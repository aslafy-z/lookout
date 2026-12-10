package casa.nerds.lookout.testing

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString

/** A request [FakeServer] answered, as MockWebServer's `RecordedRequest` names its parts. */
class TakenRequest(val method: String, val url: HttpUrl, val headers: Headers, val body: ByteString?) {
  /** The path and query, as the request line has them. */
  val target: String
    get() = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
}

/**
 * An HTTP server in the test's own process. A call of [client] never leaves it: an interceptor
 * hands the request over on the calling thread, and the answer is the next [enqueue]d response,
 * else what [dispatcher] says. No socket, no server thread and no clock: nothing waits, so a
 * loaded machine cannot fail a test with a read timeout, as MockWebServer's sockets did.
 *
 * The answer skips OkHttp's own steps after the application interceptors: no redirect is
 * followed and no body is compressed. The request carries the `Content-Type` and
 * `Content-Length` OkHttp would add on the way out.
 */
class FakeServer(private val base: String = "http://api.test") {
  private val queue = ConcurrentLinkedQueue<MockResponse>()
  private val taken = ConcurrentLinkedQueue<TakenRequest>()
  private val count = AtomicInteger()

  /** Answers a request when nothing is queued. */
  @Volatile var dispatcher: ((TakenRequest) -> MockResponse)? = null

  val requestCount: Int
    get() = count.get()

  val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

  fun url(path: String): HttpUrl = "$base/${path.removePrefix("/")}".toHttpUrl()

  fun enqueue(response: MockResponse) {
    queue += response
  }

  /** The oldest request not taken yet; every call has ended by then, so none is waited for. */
  fun takeRequest(): TakenRequest = taken.poll() ?: throw AssertionError("no request reached the server")

  private fun answer(request: Request): Response {
    val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readByteString() }
    val headers =
      request.headers.newBuilder().apply {
        request.body?.contentType()?.let { if (request.header("Content-Type") == null) set("Content-Type", it.toString()) }
        if (body != null && request.header("Content-Length") == null) set("Content-Length", body.size.toString())
      }.build()
    val seen = TakenRequest(request.method, request.url, headers, body)
    count.incrementAndGet()
    taken += seen
    val reply = queue.poll() ?: dispatcher?.invoke(seen) ?: throw AssertionError("no answer queued for ${request.method} ${seen.target}")
    val bytes = Buffer().also { reply.body?.writeTo(it) }.readByteArray()
    return Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(reply.code)
      .message(reply.message)
      .headers(reply.headers)
      .body(bytes.toResponseBody(reply.headers["Content-Type"]?.toMediaTypeOrNull()))
      .build()
  }
}
