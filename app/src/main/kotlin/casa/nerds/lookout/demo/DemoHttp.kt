package casa.nerds.lookout.demo

import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import javax.net.SocketFactory
import okhttp3.Call
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer

/**
 * The HTTP layer of the demo cluster: a client whose every call is answered by [DemoApi] inside
 * the app, so the whole of `KubeClient` (discovery, lists, tables, logs, watches, the access
 * reviews) runs on the canned data as on a real API server. No call goes further: the
 * interceptor never hands a request on, and the client could not resolve a name or open a
 * socket if it did.
 */
object DemoHttp {
  /** The address the demo cluster's client is given: `.invalid` never resolves. */
  const val SERVER = "https://lookout-demo.invalid"

  /** [base] for its dispatcher and pool, every call answered by [api], read when the first call needs it. */
  fun client(base: OkHttpClient, api: () -> DemoApi): OkHttpClient = base.newBuilder().addInterceptor(Canned(api)).dns(NO_DNS).socketFactory(NO_SOCKETS).build()

  val NO_DNS = Dns { host -> throw UnknownHostException("$host: the demo cluster has no network") }

  val NO_SOCKETS: SocketFactory =
    object : SocketFactory() {
      override fun createSocket(): Socket = throw IOException("the demo cluster has no network")

      override fun createSocket(host: String?, port: Int): Socket = createSocket()

      override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = createSocket()

      override fun createSocket(host: InetAddress?, port: Int): Socket = createSocket()

      override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = createSocket()
    }

  private class Canned(private val api: () -> DemoApi) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
      val request = chain.request()
      val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }
      val answer = api().answer(request.method, request.url, request.header("Accept"), body, upgrade = request.header("Upgrade") != null)
      val bytes = Buffer().writeUtf8(answer.body)
      val source = if (answer.stays) OpenUntilLeft(bytes, chain.call()) else bytes
      return Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(answer.code)
        .message(if (answer.code == 200) "OK" else "Demo")
        .body(source.buffer().asResponseBody(answer.contentType.toMediaType(), if (answer.stays) -1 else bytes.size))
        .build()
    }
  }

  /** [first], then nothing until [call] is cancelled, as a stream of a quiet cluster: a watch, a followed log. */
  private class OpenUntilLeft(private val first: Buffer, private val call: Call) : Source {
    override fun read(sink: Buffer, byteCount: Long): Long {
      if (first.size > 0) return first.read(sink, byteCount)
      while (!call.isCanceled()) Thread.sleep(POLL_MS)
      throw IOException("Canceled")
    }

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() = Unit
  }

  private const val POLL_MS = 200L
}
