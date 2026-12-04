package casa.nerds.lookout.talos

import java.io.IOException
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * gRPC calls over OkHttp's HTTP/2: a POST of one length-prefixed protobuf message, answered
 * by messages and a grpc-status trailer. [serverStream] reads a stream to its end, which suits
 * the Talos list calls; [follow] hands messages over as they come, for logs that never end.
 */
class Grpc(private val baseUrl: String, private val http: OkHttpClient) {

  suspend fun unary(method: String, request: ByteArray, headers: Map<String, String> = emptyMap()): ByteArray =
    call(method, request, headers).firstOrNull() ?: throw GrpcException(-1, "$method returned no message")

  /** A server-streaming call read to its end: every message the server sent. */
  suspend fun serverStream(method: String, request: ByteArray, headers: Map<String, String> = emptyMap()): List<ByteArray> =
    call(method, request, headers)

  /** A server-streaming call that stays open: each message as it arrives, until cancelled. */
  fun follow(method: String, request: ByteArray, headers: Map<String, String> = emptyMap()): Flow<ByteArray> = callbackFlow {
    val call = streamHttp.newCall(request(method, request, headers))
    launch(Dispatchers.IO) {
      try {
        call.execute().use { response ->
          if (!response.isSuccessful) throw GrpcException(-1, "HTTP ${response.code} from $method")
          val source = response.body.source()
          while (!source.exhausted()) {
            if (source.readByte().toInt() != 0) throw GrpcException(-1, "Compressed gRPC messages are not supported")
            send(source.readByteArray(source.readInt().toLong()))
          }
          checkStatus(method, response.headers, response)
        }
        close()
      } catch (e: Exception) {
        close(e)
      }
    }
    awaitClose { call.cancel() }
  }

  /** No read timeout: a followed log can stay quiet for minutes. */
  private val streamHttp by lazy { http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build() }

  private fun request(method: String, request: ByteArray, headers: Map<String, String>) =
    Request.Builder()
      .url("$baseUrl/$method")
      .header("te", "trailers")
      .apply { headers.forEach { (k, v) -> header(k, v) } }
      .post(frame(request).toRequestBody(GRPC))
      .build()

  private suspend fun call(method: String, request: ByteArray, headers: Map<String, String>): List<ByteArray> =
    withContext(Dispatchers.IO) {
      http.newCall(request(method, request, headers)).execute().use { response ->
        if (!response.isSuccessful) throw GrpcException(-1, "HTTP ${response.code} from $method")
        val body = response.body.bytes()
        checkStatus(method, response.headers, response)
        unframe(body)
      }
    }

  private fun checkStatus(method: String, headers: Headers, response: Response) {
    // A failed call may answer with headers only, so look there before the trailers.
    val source = if (headers["grpc-status"] != null) headers else response.trailers()
    val status = source["grpc-status"]?.toIntOrNull() ?: throw GrpcException(-1, "$method ended without grpc-status")
    if (status != 0) {
      val message = source["grpc-message"]?.let { URLDecoder.decode(it, "UTF-8") } ?: "status $status"
      throw GrpcException(status, message)
    }
  }

  companion object {
    private val GRPC = "application/grpc".toMediaType()

    fun frame(message: ByteArray): ByteArray =
      ByteBuffer.allocate(5 + message.size).put(0).putInt(message.size).put(message).array()

    fun unframe(body: ByteArray): List<ByteArray> {
      val buffer = ByteBuffer.wrap(body)
      val messages = mutableListOf<ByteArray>()
      while (buffer.remaining() >= 5) {
        val compressed = buffer.get().toInt() != 0
        if (compressed) throw GrpcException(-1, "Compressed gRPC messages are not supported")
        val length = buffer.int
        if (length > buffer.remaining()) throw GrpcException(-1, "Truncated gRPC message")
        messages += ByteArray(length).also { buffer.get(it) }
      }
      return messages
    }
  }
}

/** [code] is the gRPC status code, or -1 for a transport or framing problem. */
class GrpcException(val code: Int, message: String) : IOException(message)
