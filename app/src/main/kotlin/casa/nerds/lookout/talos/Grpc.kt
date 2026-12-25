package casa.nerds.lookout.talos

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.awaitCancellation
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.OnceBody
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.BufferedSource

/**
 * gRPC calls over OkHttp's HTTP/2: a POST of one length-prefixed protobuf message, answered
 * by messages and a grpc-status trailer. [serverStream] reads a stream to its end, which suits
 * the Talos list calls; [follow] hands messages over as they come, for logs that never end;
 * [duplex] also sends messages for as long as the call lasts, for a terminal.
 */
class Grpc(private val baseUrl: String, private val http: OkHttpClient) {

  /** One request, one answer. With [deadlineMs] the whole call, connecting included, is given up after that long. With [once] it is a change, never sent again ([OnceBody]). A [patient] one waits for a server that answers only at the end of a long work. */
  suspend fun unary(method: String, request: ByteArray, headers: Map<String, String> = emptyMap(), deadlineMs: Long? = null, once: Boolean = false, patient: Boolean = false): ByteArray =
    call(method, request, headers, deadlineMs, once, patient).firstOrNull() ?: throw GrpcException(-1, txt(R.string.grpc_no_message, method))

  /** A server-streaming call read to its end: every message the server sent. */
  suspend fun serverStream(method: String, request: ByteArray, headers: Map<String, String> = emptyMap()): List<ByteArray> =
    call(method, request, headers)

  /**
   * Where the calls of this endpoint block, one thread each: until a unary call answers or times
   * out, for as long as a stream is open, while a duplex call writes. A view of Dispatchers.IO
   * of this client's own, beyond its 64 threads: machines that never answer hold no thread the
   * reads of another cluster need.
   */
  private val blocking = Dispatchers.IO.limitedParallelism(BLOCKING_THREADS)

  /** A server-streaming call that stays open: each message as it arrives, until cancelled. [reopens] when the caller opens it again once it ends, so that it may be cut for another endpoint ([TalosEndpoints]). */
  fun follow(method: String, request: ByteArray, headers: Map<String, String> = emptyMap(), reopens: Boolean = false): Flow<ByteArray> =
    received(method, streamHttp.newCall(request(method, request, headers).let { if (reopens) it.newBuilder().tag(TalosEndpoints.Reopened::class.java, TalosEndpoints.Reopened).build() else it }))

  /**
   * A bidirectional call, which needs HTTP/2. Nothing is sent before [GrpcDuplex.messages] is
   * collected; what [GrpcDuplex.send] was given before that goes out first, in order.
   */
  fun duplex(method: String, headers: Map<String, String> = emptyMap()): GrpcDuplex = GrpcDuplex(blocking) { body -> received(method, streamHttp.newCall(builder(method, headers).post(body).build())) }

  /** The messages [call] answers with, each as it arrives; cancelling the collection cancels the call. */
  private fun received(method: String, call: Call): Flow<ByteArray> = callbackFlow {
    launch(blocking) {
      try {
        call.execute().use { response ->
          if (!response.isSuccessful) throw GrpcException(-1, txt(R.string.grpc_http, response.code, method))
          val source = response.body.source()
          while (true) send(readFrame(source) ?: break)
          checkStatus(method, response.headers, response)
        }
        close()
      } catch (e: Exception) {
        close(e)
      }
    }
    awaitClose { call.cancel() }
  }

  /**
   * No read timeout: a followed log can stay quiet for minutes. A ping instead, on connections of
   * its own (others' would not be pinged), fails a connection the network left without a word, so
   * its streams break and are opened again. A rare one: apid keeps grpc-go's default policy, where
   * a ping within 5 min of the last on a connection the server wrote nothing to is a strike, and
   * the third closes the connection (GOAWAY too_many_pings).
   */
  internal val streamHttp by lazy { http.newBuilder().connectionPool(ConnectionPool()).readTimeout(0, TimeUnit.SECONDS).pingInterval(STREAM_PING_SECONDS, TimeUnit.SECONDS).build() }

  private fun request(method: String, request: ByteArray, headers: Map<String, String>, once: Boolean = false) =
    builder(method, headers).post(frame(request).let { if (once) OnceBody(it, GRPC) else it.toRequestBody(GRPC) }).build()

  private fun builder(method: String, headers: Map<String, String>) =
    Request.Builder().url("$baseUrl/$method").header("te", "trailers").apply { headers.forEach { (k, v) -> header(k, v) } }

  private suspend fun call(method: String, request: ByteArray, headers: Map<String, String>, deadlineMs: Long? = null, once: Boolean = false, patient: Boolean = false): List<ByteArray> {
    val call = (if (patient) streamHttp else http).newCall(request(method, request, headers, once))
    if (deadlineMs != null) call.timeout().timeout(deadlineMs, TimeUnit.MILLISECONDS)
    return cancelling(call) {
      withContext(blocking) {
        call.execute().use { response ->
          if (!response.isSuccessful) throw GrpcException(-1, txt(R.string.grpc_http, response.code, method))
          val body = response.body.bytes()
          checkStatus(method, response.headers, response)
          unframe(body)
        }
      }
    }
  }

  /**
   * Runs [block], which blocks a thread on [call], and cancels the call when the caller is
   * cancelled: a deadline such as `talosCall`'s then ends the call at once instead of waiting
   * for the socket's own read timeout.
   */
  private suspend fun <T> cancelling(call: Call, block: suspend () -> T): T = coroutineScope {
    val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
    try {
      block()
    } catch (e: IOException) {
      // The call failed because the caller gave up: say that, not "socket closed".
      currentCoroutineContext().ensureActive()
      throw e
    } finally {
      watcher.cancel()
    }
  }

  private fun checkStatus(method: String, headers: Headers, response: Response) {
    // A failed call may answer with headers only, so look there before the trailers.
    val source = if (headers["grpc-status"] != null) headers else response.trailers()
    val status = source["grpc-status"]?.toIntOrNull() ?: throw GrpcException(-1, txt(R.string.grpc_no_status, method))
    if (status != 0) {
      val message = source["grpc-message"]?.let(::decoded) ?: "status $status"
      throw GrpcException(status, message)
    }
  }

  /** A `grpc-message`, percent-encoded with its `+` as they are; as it came when it does not decode. */
  private fun decoded(message: String): String = runCatching { URLDecoder.decode(message.replace("+", "%2B"), "UTF-8") }.getOrDefault(message)

  companion object {
    /** How many calls of one endpoint may block a thread at once: streams of every machine and their reads. */
    private const val BLOCKING_THREADS = 256

    internal val GRPC = "application/grpc".toMediaType()

    /** How often a stream's connection is pinged: one that does not answer fails within twice this. Over apid's 5 min minimum. */
    private const val STREAM_PING_SECONDS = 6 * 60L

    fun frame(message: ByteArray): ByteArray =
      ByteBuffer.allocate(5 + message.size).put(0).putInt(message.size).put(message).array()

    /** The next message of [source], read whole, or null at the end of the stream. */
    fun readFrame(source: BufferedSource): ByteArray? {
      if (source.exhausted()) return null
      if (source.readByte().toInt() != 0) throw GrpcException(-1, txt(R.string.grpc_compressed))
      return source.readByteArray(source.readInt().toLong())
    }

    fun unframe(body: ByteArray): List<ByteArray> {
      val buffer = ByteBuffer.wrap(body)
      val messages = mutableListOf<ByteArray>()
      while (buffer.remaining() >= 5) {
        val compressed = buffer.get().toInt() != 0
        if (compressed) throw GrpcException(-1, txt(R.string.grpc_compressed))
        val length = buffer.int
        if (length > buffer.remaining()) throw GrpcException(-1, txt(R.string.grpc_truncated))
        messages += ByteArray(length).also { buffer.get(it) }
      }
      return messages
    }
  }
}

/**
 * One bidirectional call: each message handed to [send] goes out as a frame of its own, flushed
 * at once, while the server's come in through [messages]. [open] starts the call with the
 * request body it is given.
 */
class GrpcDuplex internal constructor(private val writing: CoroutineContext, private val open: (RequestBody) -> Flow<ByteArray>) {
  // What waits to be written. Never full, so a key typed on the main thread does not wait on the network.
  private val outbox = Channel<ByteArray>(Channel.UNLIMITED)

  /** Queues [message] for the server; false once the call is over or [finish] was called. */
  fun send(message: ByteArray): Boolean = outbox.trySend(message).isSuccess

  /** Half-closes the call once what was queued is written: the server sees the requests end, and may still answer. */
  fun finish() {
    outbox.close()
  }

  /**
   * Connects when collected, once, and gives each message of the server as it arrives. The flow
   * ends when the server ends the call with status OK and fails with a [GrpcException]
   * otherwise. Cancelling it cancels the call.
   */
  val messages: Flow<ByteArray> = flow {
    val stream = CompletableDeferred<BufferedSink>()
    val body =
      object : RequestBody() {
        override fun contentType() = Grpc.GRPC

        override fun isDuplex() = true

        // OkHttp hands the request stream over and goes on to read the answer: the writer below keeps it.
        override fun writeTo(sink: BufferedSink) {
          stream.complete(sink)
        }
      }
    coroutineScope {
      val writer =
        launch(writing) {
          try {
            val sink = stream.await()
            for (message in outbox) {
              sink.write(Grpc.frame(message))
              sink.flush()
            }
            sink.close()
          } catch (e: IOException) {
            // The call is over; the answer says how.
            outbox.close()
          }
        }
      try {
        emitAll(open(body))
      } finally {
        outbox.close()
        writer.cancel()
      }
    }
  }
}

/** [code] is the gRPC status code, or -1 for a transport or framing problem. */
class GrpcException(val code: Int, txt: Txt) : TxtIOException(txt) {
  /** What the server said, as it came. */
  constructor(code: Int, message: String) : this(code, raw(message))
}
