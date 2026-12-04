package casa.nerds.lookout.kube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Read access to one API server. Every call is a GET. */
class KubeClient(private val server: String, private val http: OkHttpClient) {

  suspend fun <T> get(path: String, deserializer: DeserializationStrategy<T>): T =
    withContext(Dispatchers.IO) {
      http.newCall(request(path)).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        json.decodeFromString(deserializer, response.body.string())
      }
    }

  /** Every event in every namespace, read in pages of 500 from one consistent snapshot. */
  suspend fun listEvents(): EventList {
    val items = mutableListOf<KubeEvent>()
    var token: String? = null
    var page: EventList
    do {
      val query = "/api/v1/events?limit=500" + (token?.let { "&continue=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
      page = get(query, EventList.serializer())
      items += page.items
      token = page.metadata.`continue`?.takeIf { it.isNotEmpty() }
    } while (token != null)
    return EventList(ListMeta(resourceVersion = page.metadata.resourceVersion), items)
  }

  suspend fun listNodes(): NodeList = get("/api/v1/nodes", NodeList.serializer())

  /**
   * Streams watch events from [path] (a collection URL) starting after [resourceVersion].
   * The flow ends when the server closes the watch; callers restart it.
   */
  fun <T> watch(path: String, resourceVersion: String?, objectSerializer: KSerializer<T>): Flow<WatchEvent<T>> =
    callbackFlow {
      val separator = if ('?' in path) '&' else '?'
      val url = buildString {
        append(path).append(separator).append("watch=1&allowWatchBookmarks=true")
        if (resourceVersion != null) append("&resourceVersion=").append(resourceVersion)
      }
      val call = watchHttp.newCall(request(url))
      launch(Dispatchers.IO) {
        try {
          call.execute().use { response ->
            if (!response.isSuccessful) throw KubeApiException.from(response)
            val source = response.body.source()
            while (true) {
              val line = source.readUtf8Line() ?: break
              if (line.isBlank()) continue
              send(decodeWatchLine(line, objectSerializer))
            }
          }
          close()
        } catch (e: Exception) {
          close(e)
        }
      }
      awaitClose { call.cancel() }
    }

  fun watchEvents(resourceVersion: String?): Flow<WatchEvent<KubeEvent>> =
    watch("/api/v1/events", resourceVersion, KubeEvent.serializer())

  private val watchHttp: OkHttpClient = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()

  private fun request(path: String) =
    Request.Builder().url(server + path).header("Accept", "application/json").get().build()

  companion object {
    val json = Json { ignoreUnknownKeys = true }

    /** One line of a watch stream: {"type": ..., "object": {...}}. */
    fun <T> decodeWatchLine(line: String, objectSerializer: KSerializer<T>): WatchEvent<T> {
      val raw = json.decodeFromString(RawWatchEvent.serializer(), line)
      return when (raw.type) {
        "ADDED" -> WatchEvent.Added(json.decodeFromJsonElement(objectSerializer, raw.`object`))
        "MODIFIED" -> WatchEvent.Modified(json.decodeFromJsonElement(objectSerializer, raw.`object`))
        "DELETED" -> WatchEvent.Deleted(json.decodeFromJsonElement(objectSerializer, raw.`object`))
        "BOOKMARK" -> WatchEvent.Bookmark(json.decodeFromJsonElement(Bookmark.serializer(), raw.`object`).metadata.resourceVersion)
        "ERROR" -> {
          val status = json.decodeFromJsonElement(Status.serializer(), raw.`object`)
          WatchEvent.Error(status.code ?: 0, status.message ?: "watch error")
        }
        else -> WatchEvent.Error(0, "Unknown watch event type ${raw.type}")
      }
    }
  }
}

sealed interface WatchEvent<out T> {
  data class Added<T>(val obj: T) : WatchEvent<T>

  data class Modified<T>(val obj: T) : WatchEvent<T>

  data class Deleted<T>(val obj: T) : WatchEvent<T>

  data class Bookmark(val resourceVersion: String?) : WatchEvent<Nothing>

  /** Code 410 means the resource version is too old: list again. */
  data class Error(val code: Int, val message: String) : WatchEvent<Nothing>
}

class KubeApiException(val code: Int, message: String) : IOException(message) {
  companion object {
    fun from(response: Response): KubeApiException {
      val body = runCatching { response.body.string() }.getOrDefault("")
      val message =
        runCatching { KubeClient.json.decodeFromString(Status.serializer(), body).message }.getOrNull()
          ?: "HTTP ${response.code}"
      return KubeApiException(response.code, message)
    }
  }
}

@Serializable private data class RawWatchEvent(val type: String, val `object`: JsonObject)

@Serializable private data class Bookmark(val metadata: ListMeta = ListMeta())

@Serializable private data class Status(val code: Int? = null, val message: String? = null)

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
  cont.invokeOnCancellation { cancel() }
  enqueue(
    object : okhttp3.Callback {
      override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

      override fun onResponse(call: Call, response: Response) = cont.resume(response)
    }
  )
}
