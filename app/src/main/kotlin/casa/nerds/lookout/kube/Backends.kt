package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * What answers behind a Service that an Ingress or a route sends its traffic to: what the page of
 * that Service says ([state]), whether one of its endpoints is [ready], null for a name outside the
 * cluster, and the numbers and names of its [ports].
 */
data class Backend(val state: ObjectState, val ready: Boolean?, val ports: Set<String>)

/** The Services behind an Ingress or a route: their reads, and what each line and the page say of them. */
object Backends {
  private val MISSING = Backend(ObjectState(txt(R.string.backend_missing), null, PageHealth.FAIL), ready = false, ports = emptySet())

  /** What answers behind each Service of [refs], read once with its endpoints; one that could not be read is left out. */
  suspend fun read(client: KubeClient, refs: Collection<Ref>, versionOf: VersionOf): Map<Ref, Backend> = coroutineScope {
    val services = refs.filter { it.kind == "Service" && it.group == null && it.namespace != null }.distinct()
    val version = if (services.isEmpty()) null else versionOf(EndpointSlices.GROUP, "EndpointSlice")
    services.map { ref -> async { one(client, ref, version)?.let { ref to it } } }.awaitAll().filterNotNull().toMap()
  }

  private suspend fun one(client: KubeClient, ref: Ref, version: String?): Backend? = coroutineScope {
    val namespace = ref.namespace.orEmpty()
    val slicesRead = async { version?.let { v -> runCatching { client.raw(EndpointSlices.listPath(v, namespace, ref.name)) }.getOrNull() } }
    val read = runCatching { client.raw(KubeClient.collection("/api/v1", "services", namespace) + "/" + ref.name) }
    val service = read.getOrNull() ?: return@coroutineScope MISSING.takeIf { (read.exceptionOrNull() as? KubeApiException)?.code == 404 }
    val slices = slicesRead.await()
    val outside = service.at("spec", "type")?.text() == Services.EXTERNAL_NAME
    if (slices == null && !outside) return@coroutineScope null
    val ports = service.list("spec", "ports").flatMap { listOfNotNull(it.at("port")?.text(), it.at("name")?.text()) }.toSet()
    val ready = slices?.takeIf { !outside }?.let { s -> ObjectFacts.endpoints(s, needPort = Services.declaresPorts(service)).any { it.ready } }
    Backend(Services.state(service, slices, pods = null), ready, ports)
  }

  /** Whether [backend] is a Service the cluster does not have. */
  fun missing(backend: Backend): Boolean = backend == MISSING

  /** How the traffic sent to [port] of [backend] fares: red when nothing answers it, whoever keeps its endpoints. */
  fun state(backend: Backend, port: String?): ObjectState =
    when {
      port != null && backend.ports.isNotEmpty() && port !in backend.ports -> ObjectState(txt(R.string.backend_no_port, port), null, PageHealth.FAIL)
      backend.ready == false -> backend.state.copy(health = PageHealth.FAIL)
      else -> backend.state
    }

  /** The glyph of a line that [fares] so to [backend], as [Entry.ok]: null when there is nothing to tell, or it only asks for a look. */
  fun ok(backend: Backend?, fares: ObjectState?): Boolean? =
    when (fares?.health) {
      PageHealth.FAIL -> false
      null -> true.takeIf { backend?.ready == true }
      else -> null
    }

  /**
   * The state of the page whose lines send traffic to Services, each of [lines] the name of its Service
   * and how it fares, null when that is not known: the worst one, red when no line has an answer
   * and amber when another has. Null when none is in trouble.
   */
  fun lead(lines: List<Pair<String, ObjectState?>>): ObjectState? {
    val failing = lines.filter { it.second?.health == PageHealth.FAIL }
    val (name, worst) = failing.firstOrNull() ?: lines.firstOrNull { it.second?.health == PageHealth.WARN } ?: return null
    val said: Txt = worst?.headline ?: return null
    return ObjectState(raw("$name: ") + said, worst.problem, if (failing.size == lines.size) PageHealth.FAIL else PageHealth.WARN)
  }
}
