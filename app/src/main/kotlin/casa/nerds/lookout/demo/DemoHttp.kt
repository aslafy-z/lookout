package casa.nerds.lookout.demo

import casa.nerds.lookout.talos.Grpc
import casa.nerds.lookout.text.Words
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import java.net.UnknownHostException
import javax.net.SocketFactory
import okhttp3.Call
import okhttp3.Dns
import okhttp3.Headers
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
 * reviews) runs on the canned data as on a real API server; the demo's machines get the same
 * for their gRPC calls ([talos]). No call goes further: the interceptors never hand a request
 * on, and the clients could not resolve a name or open a socket if they did.
 */
object DemoHttp {
  /** The address the demo cluster's client is given: `.invalid` never resolves. */
  const val SERVER = "https://lookout-demo.invalid"

  /** [base] for its dispatcher and pool, every call answered by [api], read when the first call needs it. */
  fun client(base: OkHttpClient, api: () -> DemoApi): OkHttpClient = base.newBuilder().addInterceptor(Canned(api)).dns(NO_DNS).socketFactory(NO_SOCKETS).build()

  /** The Talos endpoint the demo's talosconfig names: `.invalid` never resolves either. */
  const val TALOS_ENDPOINT = "lookout-demo.invalid:50000"

  /**
   * The gRPC channel of the demo's machines: [base] with every call answered by [talos], so the
   * whole of `TalosClient` and the `Grpc` framing under it run as against apid. A call that
   * sends as it receives (the debug shell) is refused without being read.
   */
  fun talos(base: OkHttpClient, talos: () -> DemoTalos): Grpc = Grpc("https://$TALOS_ENDPOINT", base.newBuilder().addInterceptor(CannedGrpc(talos)).dns(NO_DNS).socketFactory(NO_SOCKETS).build())

  val NO_DNS = Dns { host -> throw UnknownHostException("$host: the demo cluster has no network") }

  val NO_SOCKETS: SocketFactory =
    object : SocketFactory() {
      override fun createSocket(): Socket = throw IOException("the demo cluster has no network")

      override fun createSocket(host: String?, port: Int): Socket = createSocket()

      override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = createSocket()

      override fun createSocket(host: InetAddress?, port: Int): Socket = createSocket()

      override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = createSocket()
    }

  private class CannedGrpc(private val talos: () -> DemoTalos) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
      val request = chain.request()
      val method = request.url.encodedPath.removePrefix("/")
      val body = request.body
      val answer =
        if (body == null || body.isDuplex()) DemoTalos.Answer(emptyList(), PERMISSION_DENIED, Words.say(DemoApi.READ_ONLY))
        else talos().answer(method, request.header("node"), Grpc.unframe(Buffer().also(body::writeTo).readByteArray()).firstOrNull() ?: ByteArray(0))
      val bytes = Buffer().apply { answer.messages.forEach { write(Grpc.frame(it)) } }
      val size = bytes.size
      val source = if (answer.stays) OpenUntilLeft(bytes, chain.call()) else bytes
      // The status goes with the headers, where Grpc looks first: an answer built here has no trailers.
      val headers = Headers.Builder().add("grpc-status", answer.status.toString()).apply { answer.message?.let { add("grpc-message", URLEncoder.encode(it, "UTF-8").replace("+", "%20")) } }.build()
      return Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_2)
        .code(200)
        .message("OK")
        .headers(headers)
        .body(source.buffer().asResponseBody(Grpc.GRPC, if (answer.stays) -1 else size))
        .build()
    }
  }

  private class Canned(private val api: () -> DemoApi) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
      val request = chain.request()
      val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }
      val answer = api().answer(request.method, request.url, request.header("Accept"), body, upgrade = request.header("Upgrade") != null, contentType = request.body?.contentType()?.toString())
      val bytes = Buffer().writeUtf8(answer.body)
      val source = if (answer.stays) OpenUntilLeft(bytes, chain.call(), answer.more) else bytes
      return Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(answer.code)
        .message(if (answer.code == 200) "OK" else "Demo")
        .body(source.buffer().asResponseBody(answer.contentType.toMediaType(), if (answer.stays) -1 else bytes.size))
        .build()
    }
  }

  /** [first], then what [more] gives when it gives something, until [call] is cancelled: a watch or a followed log, of a cluster where little or nothing changes. */
  private class OpenUntilLeft(private val first: Buffer, private val call: Call, private val more: (() -> String?)? = null) : Source {
    override fun read(sink: Buffer, byteCount: Long): Long {
      while (first.size == 0L) {
        if (call.isCanceled()) throw IOException("Canceled")
        more?.invoke()?.let(first::writeUtf8) ?: Thread.sleep(POLL_MS)
      }
      return first.read(sink, byteCount)
    }

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() = Unit
  }

  private const val POLL_MS = 200L
  private const val PERMISSION_DENIED = 7
}
