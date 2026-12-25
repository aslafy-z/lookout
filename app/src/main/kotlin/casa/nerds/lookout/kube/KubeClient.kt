package casa.nerds.lookout.kube

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ApiGroupList
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.bouncycastle.cert.X509CertificateHolder
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * Read access to one API server. Changes to objects go through [writes], commands run in containers through [exec], debug containers are added through [debug], node shell pods are created through [nodeShell].
 * [namespaces] are the ones read when the credentials cannot list across the cluster, after
 * `default` when the kubeconfig context is [unnamed]: it names none.
 */
class KubeClient(private val server: String, private val http: OkHttpClient, unnamed: Boolean = false, namespaces: suspend () -> List<String> = { emptyList() }) {

  /** What these credentials may list, learned on this connection and kept with it. */
  val access = Access(server, http, unnamed = unnamed, namespaces = namespaces)

  val writes = KubeWrites(server, http)

  val exec = KubeExec(server, http)

  val debug = KubeDebug(server, http)

  val nodeShell = KubeNodeShell(server, http)

  /** Connections to ports of pods. */
  val portForward = KubePortForward(server, http)

  /** [path] as JSON; [headers] go with the request, through the proxy to the service behind it. */
  suspend fun <T> get(path: String, deserializer: DeserializationStrategy<T>, headers: Map<String, String> = emptyMap()): T =
    withContext(Dispatchers.IO) {
      http.newCall(request(path, headers)).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        decode(deserializer, response)
      }
    }

  /** [path] as raw JSON, with the time the server puts on its answer, for what is compared with the times its cluster wrote; that of this device without one. */
  suspend fun rawAt(path: String): Pair<JsonObject, java.time.Instant> =
    withContext(Dispatchers.IO) {
      http.newCall(request(path)).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        decode(JsonObject.serializer(), response) to (response.headers.getDate("Date")?.let { java.time.Instant.ofEpochMilli(it.time) } ?: java.time.Instant.now())
      }
    }

  /** The body of [response] decoded as it arrives: a list of thousands of objects is never held whole, as bytes or as text. */
  @OptIn(ExperimentalSerializationApi::class)
  private fun <T> decode(deserializer: DeserializationStrategy<T>, response: Response): T = json.decodeFromStream(deserializer, response.body.byteStream())

  /** Every event of [namespace], or of every namespace, about any object or only those of [kind], read in pages of 500 from one consistent snapshot. */
  suspend fun listEvents(namespace: String? = null, kind: String? = null): EventList = eventPages(namespace, kind?.let { "involvedObject.kind=$it" })

  /** The warning events of [namespace], or of every namespace, all of them: the API server lists by namespace, so a first page alone would leave out the last ones. */
  suspend fun warningEvents(namespace: String? = null): List<KubeEvent> = eventPages(namespace, "type=Warning").items

  private suspend fun eventPages(namespace: String?, selector: String?): EventList {
    val about = selector?.let { "&fieldSelector=" + enc(it) }.orEmpty()
    val items = mutableListOf<KubeEvent>()
    var token: String? = null
    var page: EventList
    do {
      val query = collection("/api/v1", "events", namespace) + "?limit=500" + about + (token?.let { "&continue=" + enc(it) } ?: "")
      page = get(query, EventList.serializer())
      items += page.items
      token = page.metadata.`continue`?.takeIf { it.isNotEmpty() }
    } while (token != null)
    return EventList(ListMeta(resourceVersion = page.metadata.resourceVersion), items)
  }

  /** From the API server's cache (resourceVersion=0): no etcd round trip, fine for a view. */
  suspend fun listNodes(): NodeList = get("/api/v1/nodes?resourceVersion=0", NodeList.serializer())

  suspend fun listPods(namespace: String? = null, labelSelector: String? = null): PodList {
    val base = if (namespace == null) "/api/v1/pods" else "/api/v1/namespaces/${enc(namespace)}/pods"
    return get(base + (labelSelector?.let { "?labelSelector=" + enc(it) } ?: ""), PodList.serializer())
  }

  /** The pods of [namespace] that [labelSelector] picks as they change, from the list read at [resourceVersion]. */
  fun watchPods(namespace: String, labelSelector: String?, resourceVersion: String): Flow<WatchEvent<KubePod>> =
    watch(collection("/api/v1", "pods", namespace) + (labelSelector?.let { "?labelSelector=" + enc(it) } ?: ""), resourceVersion, KubePod.serializer())

  suspend fun getPod(namespace: String, name: String): KubePod =
    get("/api/v1/namespaces/${enc(namespace)}/pods/${enc(name)}", KubePod.serializer())

  /**
   * Events about the objects of [kind] named [name], newest last as the API returns them. Asked
   * by name, so the call needs nothing read from the object and can go out with its read;
   * [EventFold.about] then keeps those of one object.
   */
  suspend fun eventsAbout(namespace: String?, kind: String, name: String): EventList {
    val base = if (namespace == null) "/api/v1/events" else "/api/v1/namespaces/${enc(namespace)}/events"
    return get("$base?fieldSelector=" + enc("involvedObject.kind=$kind,involvedObject.name=$name"), EventList.serializer())
  }

  /** The events of [namespace] about any pod, with this [reason] alone. */
  suspend fun podEvents(namespace: String, reason: String): List<KubeEvent> = eventPages(namespace, "involvedObject.kind=Pod,reason=$reason").items

  /** Every pod, or every pod of [namespace], as one `kubectl get pods` line, far lighter than [listPods] for a whole cluster. */
  suspend fun podSummaries(fieldSelector: String? = null, namespace: String? = null): List<PodSummary> =
    withContext(Dispatchers.IO) {
      val select = fieldSelector?.let { "&fieldSelector=" + enc(it) }.orEmpty()
      val req = Request.Builder().url(ApiPath.url(server, collection("/api/v1", "pods", namespace) + "?includeObject=Metadata&resourceVersion=0$select")).header("Accept", PodTable.ACCEPT).get().build()
      try {
        http.newCall(req).await().use { response ->
          if (!response.isSuccessful) throw KubeApiException.from(response)
          PodTable.read(response.body.byteStream())
        }
      } catch (_: SerializationException) {
        // A row that does not read as the others: the list is asked for again, and read row by row.
        http.newCall(req).await().use { response ->
          if (!response.isSuccessful) throw KubeApiException.from(response)
          PodTable.leniently(response.body.string())
        }
      }
    }

  /**
   * [podSummaries], with the pods that failed for good told apart from those whose container just
   * crashed and from those that did their work: their phase is asked for, in one more list of
   * these pods alone, only while a line could be either. When that list fails the lines stand as
   * they are.
   */
  suspend fun podLines(namespace: String? = null): List<PodSummary> {
    val lines = podSummaries(namespace = namespace)
    if (lines.none { it.mayHaveEnded }) return lines
    val ended =
      try {
        podSummaries("status.phase=Failed", namespace).mapTo(HashSet()) { it.namespace to it.name }
      } catch (_: IOException) {
        return lines
      }
    return lines.map { if (it.namespace to it.name in ended) it.copy(ended = true) else it }
  }

  /**
   * Every Deployment, StatefulSet or DaemonSet ([kind]), or those of [namespace], by how many
   * pods it wants and has available: its Table line, without its spec.
   */
  suspend fun replicaCounts(kind: String, namespace: String? = null): List<ReplicaCount> =
    withContext(Dispatchers.IO) {
      val req = Request.Builder().url(ApiPath.url(server, collection("/apis/apps/v1", Replicas.PLURALS.getValue(kind), namespace) + "?includeObject=Metadata&resourceVersion=0")).header("Accept", PodTable.ACCEPT).get().build()
      http.newCall(req).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        Replicas.parse(kind, response.body.string())
      }
    }

  /** The conditions of the Deployment, StatefulSet or DaemonSet [kind] named [name]. */
  suspend fun workloadConditions(kind: String, namespace: String, name: String): List<WorkloadCondition> =
    get("/apis/apps/v1/namespaces/${enc(namespace)}/${Replicas.PLURALS.getValue(kind)}/${enc(name)}", WorkloadConditions.serializer()).status.conditions

  /** The object at [path] without its spec or status, as PartialObjectMetadata: enough to know that it is there. */
  suspend fun metadataOf(path: String): JsonObject = get(path, JsonObject.serializer(), mapOf("Accept" to "application/json;as=PartialObjectMetadata;g=meta.k8s.io;v=v1,application/json"))

  /**
   * Names and labels of every object of [type], or of those of [namespace], without their spec
   * or status: the API answers with PartialObjectMetadata, which keeps the search index small.
   * A Service has its addresses too ([ServiceIndex]).
   */
  suspend fun listMetadata(type: ResourceType, namespace: String? = null): List<IndexedObject> =
    if (type.kind == "Service" && type.group.isEmpty()) listServices(namespace)
    else withContext(Dispatchers.IO) {
      val prefix = if (type.group.isEmpty()) "/api/${type.version}" else "/apis/${type.group}/${type.version}"
      val req =
        Request.Builder()
          .url(ApiPath.url(server, collection(prefix, type.plural, namespace) + "?resourceVersion=0"))
          .header("Accept", "application/json;as=PartialObjectMetadataList;g=meta.k8s.io;v=v1,application/json")
          .get()
          .build()
      http.newCall(req).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        decode(MetadataList.serializer(), response).items.map {
          IndexedObject(
            type.kind,
            it.metadata.namespace,
            it.metadata.name,
            it.metadata.labels,
            group = type.group.takeIf { ResourceTypes.forKind(type.kind)?.group != type.group },
            uid = it.metadata.uid,
            owners = it.metadata.ownerReferences.map { o -> o.uid },
          )
        }
      }
    }

  /** Which CronJob started each Job and which Jobs are over, from the Table lines of every Job, or of those of [namespace], without the objects. */
  suspend fun jobRuns(namespace: String? = null): JobHistory =
    withContext(Dispatchers.IO) {
      val req =
        Request.Builder()
          .url(ApiPath.url(server, collection("/apis/batch/v1", "jobs", namespace) + "?resourceVersion=0"))
          .header("Accept", PodTable.ACCEPT)
          .get()
          .build()
      http.newCall(req).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        JobHistory.of(Jobs.parse(response.body.string()))
      }
    }

  /** The Services of [namespace], or of the whole cluster, with the addresses they answer on. */
  suspend fun listServices(namespace: String?): List<IndexedObject> =
    withContext(Dispatchers.IO) {
      val req = Request.Builder().url(ApiPath.url(server, collection("/api/v1", "services", namespace) + ServiceIndex.QUERY)).header("Accept", PodTable.ACCEPT).get().build()
      http.newCall(req).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        ServiceIndex.parse(response.body.string())
      }
    }

  /** The Services of [namespace] by their selector, from their Table lines without the objects. */
  suspend fun serviceSelectors(namespace: String): List<ServiceSelector> =
    withContext(Dispatchers.IO) {
      val req = Request.Builder().url(ApiPath.url(server, collection("/api/v1", "services", namespace) + "?includeObject=None&resourceVersion=0")).header("Accept", PodTable.ACCEPT).get().build()
      http.newCall(req).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        ServiceSelectors.parse(response.body.string())
      }
    }

  /** Any object as raw JSON, for the YAML view. [path] is its API path. */
  suspend fun raw(path: String): JsonObject = get(path, JsonObject.serializer())

  /**
   * Asks the API server whether it answers, on a connection and a dispatcher of its own with
   * waits of [PROBE_S] seconds: a server that cannot be reached is told within seconds, not after
   * a read's own waits; a connection kept open to a server gone since does not answer for it, and
   * the calls stuck on it do not hold the ask in their queue. Any answer will do.
   */
  suspend fun probe() =
    withContext(Dispatchers.IO) { prober.newCall(request("/version").newBuilder().tag(Probe::class.java, Probe).build()).await().close() }

  /**
   * The certificate the server showed on the connection of a small request, whatever it answers
   * to it. Null without TLS, and where the kubeconfig asks not to check the certificate: the chain
   * is then not held.
   */
  suspend fun served(): ServedCertificate? =
    withContext(Dispatchers.IO) {
      http.newCall(request("/version")).await().use { response -> response.handshake?.peerCertificates?.firstOrNull()?.let { ServedCertificate.of(X509CertificateHolder(it.encoded)) } }
    }

  /** The date the server puts on its answer to a small request, whatever it is, between those of this device when it asked and when it had the answer; null without a date on it. */
  suspend fun dated(): ClusterClock.Answer? =
    withContext(Dispatchers.IO) {
      val sent = System.currentTimeMillis()
      http.newCall(request("/version")).await().use { response -> response.headers.getDate("Date")?.let { ClusterClock.Answer(sent, it.time, System.currentTimeMillis()) } }
    }

  /** The client of [probe], made once: its own dispatcher, and a pool that keeps no connection, so each ask connects anew and leaves nothing open. */
  private val prober by lazy {
    http.newBuilder().dispatcher(Dispatcher()).connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).connectTimeout(PROBE_S, TimeUnit.SECONDS).readTimeout(PROBE_S, TimeUnit.SECONDS).callTimeout(PROBE_S * 2, TimeUnit.SECONDS).build()
  }

  /** The tag of a [probe]'s request: its own timeout says nothing more than the ask does. */
  object Probe

  /** The body of [path] as text, for a service behind the proxy that answers something else than one JSON document, with [headers] on the request. */
  suspend fun text(path: String, headers: Map<String, String> = emptyMap()): String =
    withContext(Dispatchers.IO) {
      http.newCall(request(path, headers)).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        response.body.string()
      }
    }

  /** The body of [path] as bytes, for a file behind the proxy that is no text (a gzipped file). */
  suspend fun bytes(path: String): ByteArray =
    withContext(Dispatchers.IO) {
      http.newCall(Request.Builder().url(ApiPath.url(server, path)).header("Accept", "*/*").get().build()).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        response.body.bytes()
      }
    }

  /** [path] as JSON, asking for [accept]: discovery answers in another shape when asked. */
  suspend fun raw(path: String, accept: String): JsonObject =
    withContext(Dispatchers.IO) {
      http.newCall(Request.Builder().url(ApiPath.url(server, path)).header("Accept", accept).get().build()).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        json.decodeFromString(JsonObject.serializer(), response.body.string())
      }
    }

  /**
   * Every listable kind of the cluster. Aggregated discovery answers in two calls however many
   * CRDs there are; an older API server is asked group by group, each version of a group, the
   * preferred one first.
   */
  suspend fun discoverKinds(): List<ApiKind> = coroutineScope {
    val core = async { raw("/api", ApiCatalog.AGGREGATED) }
    val groups = async { raw("/apis", ApiCatalog.AGGREGATED) }
    val a = ApiCatalog.fromAggregated(core.await())
    val b = ApiCatalog.fromAggregated(groups.await())
    if (a != null && b != null) return@coroutineScope a + b
    val coreKinds = async { ApiCatalog.fromResourceList("", "v1", raw("/api/v1")) }
    val list = get("/apis", ApiGroupList.serializer()).groups
    // A version whose server is down (a broken aggregated API) is skipped, not fatal. A connection lost on the way
    // says nothing of the version: the whole read fails, as a list without it would pass for the kinds of the cluster.
    val perGroup =
      list.map { g ->
        async { ApiCatalog.merged(g.ordered().map { v -> async { runCatching { ApiCatalog.fromResourceList(g.name, v, raw("/apis/${g.name}/$v")) }.getOrElse { if (lost(it)) throw it else emptyList() } } }.awaitAll()) }
      }
    coreKinds.await() + perGroup.awaitAll().flatten()
  }

  /** Whether [e] is a connection lost, not an answer of the server nor its silence. */
  private fun lost(e: Throwable): Boolean = e is CancellationException || (e is IOException && e !is KubeApiException && e !is SocketTimeoutException)

  suspend fun logs(namespace: String, pod: String, container: String?, previous: Boolean, tailLines: Int): String = log(logPath(namespace, pod, container, previous, tailLines, follow = false))

  /** The first [bytes] of the log of [container] from [since] on, to the second. */
  suspend fun logsFrom(namespace: String, pod: String, container: String?, since: java.time.Instant, bytes: Int): String =
    log(logPath(namespace, pod, container, previous = false, tailLines = 0, follow = false, since = since) + "&limitBytes=$bytes")

  private suspend fun log(path: String): String =
    withContext(Dispatchers.IO) {
      http.newCall(request(path)).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        response.body.string()
      }
    }

  /**
   * Log lines as they are written, after the last [tailLines] ones, or from [since] on (to the
   * second, so lines of that second come again), the last [tailLines] of them when it is more than 0. Over HTTP/1.1, which has no ping, a stream
   * quiet for [idleMs] ends with [StreamIdleException]: its connection may be gone without a word.
   */
  fun followLogs(namespace: String, pod: String, container: String?, tailLines: Int, since: java.time.Instant? = null, answered: () -> Unit = {}, idleMs: Long = STREAM_IDLE_MS): Flow<String> = callbackFlow {
    val path = logPath(namespace, pod, container, previous = false, tailLines = tailLines, follow = true, since = since)
    val call = watchHttp.newCall(request(path))
    launch(streams) {
      try {
        call.execute().use { response ->
          if (!response.isSuccessful) throw KubeApiException.from(response)
          answered()
          val source = response.body.source()
          val pinged = response.protocol == Protocol.HTTP_2
          if (!pinged) source.timeout().timeout(idleMs, TimeUnit.MILLISECONDS)
          try {
            while (true) send(source.readUtf8Line() ?: break)
          } catch (e: java.net.SocketTimeoutException) {
            throw if (pinged) e else StreamIdleException(idleMs)
          }
        }
        close()
      } catch (e: Exception) {
        close(unlessLeft(e))
      }
    }
    awaitClose { call.cancel() }
  }

  private fun logPath(namespace: String, pod: String, container: String?, previous: Boolean, tailLines: Int, follow: Boolean, since: java.time.Instant? = null) =
    buildString {
      append("/api/v1/namespaces/${enc(namespace)}/pods/${enc(pod)}/log?timestamps=true")
      if (since != null) append("&sinceTime=").append(enc(since.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()))
      if (since == null || tailLines > 0) append("&tailLines=$tailLines")
      if (container != null) append("&container=").append(enc(container))
      if (previous) append("&previous=true")
      if (follow) append("&follow=true")
    }

  private fun enc(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

  /**
   * The failure of a stream's read, or none when the collector left: its leaving cancels the
   * call, and the read fails with "Socket closed". Passed on, that failure could reach a
   * collector cancelled in the middle of a line and leave it failed rather than cancelled, an
   * uncaught exception.
   */
  private fun CoroutineScope.unlessLeft(e: Exception): Exception? = e.takeIf { isActive }

  /**
   * Streams watch events from [path] (a collection URL) starting after [resourceVersion];
   * [answered] is called, on the stream's thread, once the server opened the watch. The flow
   * ends when the server closes the watch; callers restart it. So it does over HTTP/1.1, which
   * has no ping, after [idleMs] with nothing said: a server sends a bookmark about every minute,
   * and a connection quiet for longer may be gone without a word.
   */
  fun <T> watch(path: String, resourceVersion: String?, objectSerializer: KSerializer<T>, answered: () -> Unit = {}, idleMs: Long = WATCH_IDLE_MS): Flow<WatchEvent<T>> =
    callbackFlow {
      val separator = if ('?' in path) '&' else '?'
      val url = buildString {
        append(path).append(separator).append("watch=1&allowWatchBookmarks=true")
        if (resourceVersion != null) append("&resourceVersion=").append(resourceVersion)
      }
      val call = watchHttp.newCall(request(url))
      launch(streams) {
        try {
          call.execute().use { response ->
            if (!response.isSuccessful) throw KubeApiException.from(response)
            answered()
            val source = response.body.source()
            val pinged = response.protocol == Protocol.HTTP_2
            if (!pinged) source.timeout().timeout(idleMs, TimeUnit.MILLISECONDS)
            while (true) {
              val line =
                try {
                  source.readUtf8Line() ?: break
                } catch (e: java.net.SocketTimeoutException) {
                  if (pinged) throw e else break
                }
              if (line.isBlank()) continue
              send(decodeWatchLine(line, objectSerializer))
            }
          }
          close()
        } catch (e: Exception) {
          close(unlessLeft(e))
        }
      }
      awaitClose { call.cancel() }
    }

  /** The events of [namespace], or of every namespace, as they change. */
  fun watchEvents(resourceVersion: String?, namespace: String? = null, answered: () -> Unit = {}): Flow<WatchEvent<KubeEvent>> =
    watch(collection("/api/v1", "events", namespace), resourceVersion, KubeEvent.serializer(), answered)

  /**
   * For streams that stay open (watches, followed logs): no read timeout, and a ping that fails a
   * connection the network left without a word, so its streams break and are opened again. Its
   * connections are its own: one made by the other reads would not be pinged.
   */
  private val watchHttp: OkHttpClient = http.newBuilder().connectionPool(ConnectionPool()).readTimeout(0, TimeUnit.SECONDS).pingInterval(STREAM_PING_SECONDS, TimeUnit.SECONDS).build()

  /**
   * Where an open stream (a followed log, a watch) blocks on its next line, one thread each for
   * as long as it is open. A view of Dispatchers.IO of this connection's own, beyond its 64
   * threads, so streams never hold the threads every read needs, nor those of another cluster's
   * streams; the screens that open streams cap how many they open.
   */
  private val streams = Dispatchers.IO.limitedParallelism(256)

  private fun request(path: String, headers: Map<String, String> = emptyMap()) =
    Request.Builder().url(ApiPath.url(server, path)).header("Accept", "application/json").apply { headers.forEach { (name, value) -> header(name, value) } }.get().build()

  companion object {
    /** How long [probe] waits to connect, and then for an answer. */
    const val PROBE_S = 3L

    /** How often an open stream's connection is pinged: one that does not answer fails within twice this. */
    private const val STREAM_PING_SECONDS = 15L

    /** How long a followed log over HTTP/1.1 (no ping) may stay quiet before it is opened again. */
    const val STREAM_IDLE_MS = 120_000L

    /** How long a watch over HTTP/1.1 (no ping) may stay quiet before it is opened again: three bookmarks missed. */
    const val WATCH_IDLE_MS = 180_000L

    /** The API server writes an empty list as `null` (a Go nil slice): a null takes the field's default. */
    val json = Json {
      ignoreUnknownKeys = true
      coerceInputValues = true
    }

    /** The path of the list of [plural] under the API [prefix]: of [namespace], or of the whole cluster. */
    fun collection(prefix: String, plural: String, namespace: String?): String =
      if (namespace == null) "$prefix/$plural" else "$prefix/namespaces/${java.net.URLEncoder.encode(namespace, "UTF-8")}/$plural"

    /**
     * One line of a watch stream: {"type": ..., "object": {...}}. A line that cannot be read
     * (an object the serializer refuses, a type unknown here) is [WatchEvent.Skipped], with the
     * resource version its object tells, so the watch goes on past it.
     */
    fun <T> decodeWatchLine(line: String, objectSerializer: KSerializer<T>): WatchEvent<T> {
      val raw =
        try {
          json.decodeFromString(RawWatchEvent.serializer(), line)
        } catch (e: IllegalArgumentException) {
          return WatchEvent.Skipped(null)
        }
      return try {
        when (raw.type) {
          "ADDED" -> WatchEvent.Added(json.decodeFromJsonElement(objectSerializer, raw.`object`))
          "MODIFIED" -> WatchEvent.Modified(json.decodeFromJsonElement(objectSerializer, raw.`object`))
          "DELETED" -> WatchEvent.Deleted(json.decodeFromJsonElement(objectSerializer, raw.`object`))
          "BOOKMARK" -> WatchEvent.Bookmark(json.decodeFromJsonElement(Bookmark.serializer(), raw.`object`).metadata.resourceVersion)
          "ERROR" -> {
            val status = json.decodeFromJsonElement(Status.serializer(), raw.`object`)
            WatchEvent.Error(status.code ?: 0, status.message?.let(::raw) ?: txt(R.string.watch_error))
          }
          else -> WatchEvent.Skipped(resourceVersionOf(raw.`object`))
        }
      } catch (e: IllegalArgumentException) {
        // An unreadable ERROR still ends the watch: what it said is lost, not that it failed.
        if (raw.type == "ERROR") WatchEvent.Error(0, txt(R.string.watch_error)) else WatchEvent.Skipped(resourceVersionOf(raw.`object`))
      }
    }

    private fun resourceVersionOf(obj: JsonObject): String? = ((obj["metadata"] as? JsonObject)?.get("resourceVersion") as? JsonPrimitive)?.contentOrNull
  }
}

sealed interface WatchEvent<out T> {
  data class Added<T>(val obj: T) : WatchEvent<T>

  data class Modified<T>(val obj: T) : WatchEvent<T>

  data class Deleted<T>(val obj: T) : WatchEvent<T>

  data class Bookmark(val resourceVersion: String?) : WatchEvent<Nothing>

  /** A line the app could not read; [resourceVersion] is the one its object told, if any. */
  data class Skipped(val resourceVersion: String?) : WatchEvent<Nothing>

  /** Code 410 means the resource version is too old: list again. */
  data class Error(val code: Int, val message: Txt) : WatchEvent<Nothing>
}

/** A followed log said nothing for [idleMs] on a connection with no ping: it is opened again, quietly. */
class StreamIdleException(val idleMs: Long) : IOException("No line in $idleMs ms")

/**
 * [proxied]: the request went through the API server's proxy, to a service or a pod behind it.
 * [byService]: the answer is that service's own, not a Status of the API server (which refuses
 * the proxy itself to credentials without `services/proxy`, say). [budget]: the Status names a
 * PodDisruptionBudget as its cause, as an eviction it holds answers (429); a 429 without one is
 * the API server turning requests away while busy (API Priority and Fairness). [missing]: a 404
 * whose Status names the object, which is not there, rather than a path the server does not serve.
 * [noNamespace]: the namespace that a 404 says is not there.
 */
class KubeApiException(val code: Int, message: String, val proxied: Boolean = false, val byService: Boolean = proxied, val budget: Boolean = false, val missing: Boolean = false, val noNamespace: String? = null) : IOException(message) {
  companion object {
    fun from(response: Response): KubeApiException {
      val body = runCatching { response.body.string() }.getOrDefault("")
      // The API server answers a Status; a service behind its proxy answers what it likes.
      val status = runCatching { KubeClient.json.decodeFromString(Status.serializer(), body) }.getOrNull()
      val said =
        runCatching { KubeClient.json.decodeFromString(ServiceError.serializer(), body).error }.getOrNull()
          ?: body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(300)
      val message = status?.message ?: said?.let { "HTTP ${response.code}: $it" } ?: "HTTP ${response.code}"
      val proxied = "/proxy" in response.request.url.encodedPath
      val budget = status?.kind == "Status" && status.details?.causes.orEmpty().any { it.reason == DISRUPTION_BUDGET }
      val absent = status?.details?.takeIf { response.code == 404 }
      return KubeApiException(response.code, message, proxied = proxied, byService = proxied && status?.kind != "Status", budget = budget, missing = absent?.name != null, noNamespace = absent?.takeIf { it.kind == "namespaces" }?.name)
    }
  }
}

@Serializable private data class MetadataList(val items: List<MetadataItem> = emptyList())

@Serializable private data class MetadataItem(val metadata: PodMeta = PodMeta())

@Serializable private data class RawWatchEvent(val type: String, val `object`: JsonObject)

@Serializable private data class Bookmark(val metadata: ListMeta = ListMeta())

@Serializable private data class Status(val kind: String? = null, val code: Int? = null, val message: String? = null, val details: StatusDetails? = null)

@Serializable private data class StatusDetails(val name: String? = null, val kind: String? = null, val causes: List<StatusCause> = emptyList())

/** One cause of a Status; its `reason` is a CauseType (`DisruptionBudget` for an eviction a budget holds). */
@Serializable private data class StatusCause(val reason: String? = null)

/** The cause the API server gives an eviction a PodDisruptionBudget holds (`policyv1.DisruptionBudgetCause`). */
private const val DISRUPTION_BUDGET = "DisruptionBudget"

/** The error shape of the Prometheus HTTP API, which VictoriaMetrics answers too. */
@Serializable private data class ServiceError(val error: String? = null)

/** The answer to this call, which is cancelled with the coroutine that waits for it. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
  cont.invokeOnCancellation { cancel() }
  enqueue(
    object : okhttp3.Callback {
      override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

      // A response that lands after the caller was cancelled has no reader: closed, its connection goes back to the pool.
      override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, unread, _ -> unread.close() }
    }
  )
}
