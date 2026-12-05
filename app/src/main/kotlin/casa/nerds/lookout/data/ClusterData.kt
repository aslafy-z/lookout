package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.PodSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The lists of one cluster that several screens show, each read once for all of them. */
class ClusterData(private val scope: CoroutineScope, queue: FetchQueue, private val connect: suspend () -> KubeClient) {
  private val connecting = Mutex()
  private var client: KubeClient? = null

  private suspend fun client(): KubeClient = connecting.withLock { client ?: connect().also { client = it } }

  val nodes: Resource<List<KubeNode>> = Resource(scope, queue) { client().listNodes().items }

  /** Every pod as a table line: light enough to read whole on a slow link. */
  val pods: Resource<List<PodSummary>> = Resource(scope, queue) { client().podSummaries() }

  /** Reads [parts] again ahead of any background read, and returns once they all answered. */
  suspend fun refresh(vararg parts: Resource<*>, priority: Priority = Priority.USER) {
    parts.map { it.refresh(priority) }.awaitAll()
  }

  fun close() = scope.cancel()
}
