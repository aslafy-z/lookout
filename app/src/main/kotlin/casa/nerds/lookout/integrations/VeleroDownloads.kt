package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Confirmed
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.WriteGate
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.TunnelSink
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Reads the files of Velero: the logs, the contents and the results of a backup or a restore.
 * Velero hands one out for a DownloadRequest, so reading one is a change: [download] takes the
 * proof of the device unlock, and each request it sends passes [gate].
 */
class VeleroDownloads(
  private val gate: WriteGate,
  http: OkHttpClient,
  private val connect: suspend () -> KubeClient,
  private val versionOf: VersionOf,
) {
  private val objectStore = http.newBuilder().connectTimeout(CONNECT_S, TimeUnit.SECONDS).readTimeout(READ_S, TimeUnit.SECONDS).build()

  private val _files = MutableStateFlow<Map<VeleroFile, VeleroFetched>>(emptyMap())

  /** The last [VeleroFiles.KEPT] files read. */
  val files: StateFlow<Map<VeleroFile, VeleroFetched>> = _files

  /** Whether [file] was read lately enough to be shown without a new request. */
  fun holds(file: VeleroFile): Boolean = _files.value[file]?.let { System.currentTimeMillis() - it.at < VeleroFiles.FRESH_MS } == true

  /** Forgets the files read. */
  fun clear() {
    _files.value = emptyMap()
  }

  /** Reads the files of [action] as one operation confirmed with [proof]; they stay in [files]. */
  suspend fun download(action: VeleroWrites.Download, proof: Proof?): Sent = gate.confirmed(proof) { read(action, it) }

  /**
   * The files of [action], read within the operation [confirmed] by the device unlock, as the
   * velero command line reads them: a DownloadRequest per file (or one still valid that someone
   * else made), its link once Velero signed it, the file from the storage location, ungzipped.
   * Each request made here is deleted once its file is read or failed to be: Velero would only
   * delete it once its link expired, ten minutes later. A file read stays in [files]. The
   * first file failing fails the whole; a later one (the volumes of an old backup) is left out.
   */
  private suspend fun read(action: VeleroWrites.Download, confirmed: Confirmed): Sent {
    val kube = connect()
    val version = KnownVersions.needed("DownloadRequest", versionOf(VeleroPages.GROUP, "DownloadRequest"))
    val collection = VeleroWrites.collection(version, "downloadrequests", action.namespace)
    var sent: Sent? = null
    for ((i, target) in action.targets.withIndex()) {
      val file = VeleroFile(action.namespace, action.name, action.ownerKind, target)
      val existing = runCatching { IntegrationReads.items(kube.raw(collection)) }.getOrDefault(emptyList())
      var made: String? = null
      try {
        val url =
          VeleroFiles.reusable(existing, target, action.name, Instant.now())
            ?: run {
              val name = if (i == 0 && action.request.isNotEmpty()) action.request else VeleroFiles.requestName(action.name, UUID.randomUUID().toString())
              gate.send(confirmed)
              val one = kube.writes.apply(action.copy(targets = listOf(target), request = name), dryRun = false, versionOf)
              made = name
              if (sent == null) sent = one
              link(kube, "$collection/$name")
            }
        val bytes = fetch(kube, url, file, confirmed)
        val (text, cut) = withContext(Dispatchers.Default) { VeleroFiles.gunzip(bytes) }
        _files.update { VeleroFiles.kept(it, file, VeleroFetched(text, cut, System.currentTimeMillis())) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (i == 0) throw e
      } finally {
        made?.let { name ->
          val _ = runCatching {
            gate.send(confirmed)
            kube.writes.apply(WriteAction.Delete("$collection/$name", "DownloadRequest", VeleroPages.GROUP, action.namespace, name, null), dryRun = false, versionOf)
          }
        }
      }
    }
    return sent ?: Sent("GET", collection, null)
  }

  /** The link Velero signs on the DownloadRequest at [path], waited for as the velero command line waits: a minute at most. */
  private suspend fun link(kube: KubeClient, path: String): String {
    val until = System.currentTimeMillis() + LINK_WAIT_MS
    while (System.currentTimeMillis() < until) {
      when (val answer = VeleroFiles.answer(kube.raw(path))) {
        is VeleroFiles.Answer.Link -> return answer.url
        is VeleroFiles.Answer.Refused -> throw TxtException(answer.message?.let { txt(R.string.velero_file_refused, it) } ?: txt(R.string.velero_file_refused_plain))
        VeleroFiles.Answer.Waiting -> delay(LINK_POLL_MS)
      }
    }
    throw TxtException(txt(R.string.velero_file_no_link))
  }

  /**
   * The file at [url], a link signed for the storage location, in three tries. The store itself
   * first, from the phone. When the link's host names a Service of the cluster, which a phone
   * cannot resolve: through the API server's service proxy with the signed query as it is, which
   * a store that signs the Host header (S3's SigV4, MinIO, SeaweedFS) refuses, since the proxy
   * sends another host; then over a port-forward to a pod behind that Service, with the Host the
   * link was signed for. A port-forward reaches inside the cluster: it runs within the operation
   * [confirmed] by the unlock, as a forward would.
   */
  private suspend fun fetch(kube: KubeClient, url: String, file: VeleroFile, confirmed: Confirmed): ByteArray {
    val direct =
      runCatching {
        withContext(Dispatchers.IO) {
          objectStore.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (response.code == 404) throw TxtException(txt(R.string.velero_file_missing))
            if (!response.isSuccessful) throw TxtException(txt(R.string.velero_file_store_refused, response.code, response.body.string().take(ERROR_CHARS)))
            response.body.bytes()
          }
        }
      }
    direct.getOrNull()?.let { return it }
    val first = direct.exceptionOrNull()
    if (first is CancellationException || first is TxtException) throw first
    val host = VeleroFiles.host(url)
    val proxy = VeleroFiles.proxyPath(url) ?: throw TxtException(txt(R.string.velero_file_unreachable, host, VeleroFiles.command(file)))
    val proxied =
      try {
        kube.bytes(proxy)
      } catch (e: CancellationException) {
        throw e
      } catch (e: KubeApiException) {
        if (e.code == 404) throw TxtException(txt(R.string.velero_file_missing))
        null
      } catch (e: Exception) {
        null
      }
    proxied?.let { return it }
    return try {
      throughPod(kube, url, confirmed) ?: throw TxtException(txt(R.string.velero_file_unreachable, host, VeleroFiles.command(file)))
    } catch (e: CancellationException) {
      throw e
    } catch (e: TxtException) {
      throw e
    } catch (e: Exception) {
      throw TxtException(txt(R.string.velero_file_unreachable, host, VeleroFiles.command(file)))
    }
  }

  /**
   * [url] asked over a port-forward to a ready pod behind the Service its host names, as an
   * HTTP/1.1 GET with the Host the link was signed for; null when no pod is ready behind it.
   */
  private suspend fun throughPod(kube: KubeClient, url: String, confirmed: Confirmed): ByteArray? {
    val (namespace, name, port) = VeleroFiles.service(url) ?: return null
    val service = kube.raw("/api/v1/namespaces/$namespace/services/$name")
    val slices = IntegrationReads.items(kube.raw("/apis/discovery.k8s.io/v1/namespaces/$namespace/endpointslices?labelSelector=" + URLEncoder.encode("kubernetes.io/service-name=$name", "UTF-8")))
    val (pod, podPort) = VeleroFiles.backend(service, slices, port) ?: return null
    gate.send(confirmed)
    val answer = ByteArrayOutputStream()
    val over = CompletableDeferred<String?>()
    val tunnel =
      kube.portForward.open(
        namespace,
        pod,
        podPort,
        object : TunnelSink {
          override fun data(bytes: ByteArray) {
            if (answer.size() + bytes.size > 2 * VeleroFiles.MAX_BYTES) throw IOException("too long")
            answer.write(bytes)
          }

          override fun closed(problem: String?) {
            over.complete(problem)
          }
        },
      )
    try {
      withContext(Dispatchers.IO) { tunnel.send(VeleroFiles.httpGet(url)) }
      val problem = withTimeout(LINK_WAIT_MS) { over.await() }
      if (answer.size() == 0) throw TxtException(problem?.let(::raw) ?: txt(R.string.velero_file_bad_answer))
    } finally {
      tunnel.cancel()
    }
    val (code, body) = withContext(Dispatchers.Default) { VeleroFiles.httpAnswer(answer.toByteArray()) }
    if (code == 404) throw TxtException(txt(R.string.velero_file_missing))
    if (code !in 200..299) throw TxtException(txt(R.string.velero_file_store_refused, code, String(body, Charsets.UTF_8).take(ERROR_CHARS)))
    return body
  }

  private companion object {
    /** How long a DownloadRequest is waited for, as the velero command line waits, and how often it is asked. */
    private const val LINK_WAIT_MS = 60_000L
    private const val LINK_POLL_MS = 500L

    /** How long the storage location gets to answer: a host the phone cannot reach fails fast. */
    private const val CONNECT_S = 5L
    private const val READ_S = 60L

    /** The most of a storage location's refusal told. */
    private const val ERROR_CHARS = 300
  }
}
