package casa.nerds.lookout.kube

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * The body of a change. OkHttp sends a request again when a kept connection breaks before the
 * answer, though the server may have applied it: this one it sends once, and the failure comes
 * out as a change that is not confirmed. An address that cannot be reached is still left for the next.
 */
class OnceBody(private val bytes: ByteArray, private val type: MediaType?) : RequestBody() {
  override fun contentType() = type

  override fun contentLength() = bytes.size.toLong()

  override fun isOneShot() = true

  override fun writeTo(sink: BufferedSink) {
    sink.write(bytes)
  }

  companion object {
    /** The JSON [body], of the media type [type]. */
    fun json(body: String, type: String) = OnceBody(body.encodeToByteArray(), "$type; charset=utf-8".toMediaType())

    /** The body of [method] with the text [body]: null for a read, empty for a change that has none. */
    fun of(method: String, body: String?, type: String?): OnceBody? =
      if (body != null) json(body, type!!) else if (method == "GET") null else OnceBody(ByteArray(0), null)
  }
}
