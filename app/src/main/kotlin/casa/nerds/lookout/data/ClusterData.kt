package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.Snapshots
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The lists of one cluster that several screens show, each read once for all of them. */
class ClusterData(
  private val scope: CoroutineScope,
  queue: FetchQueue,
  key: String,
  eventSnapshots: Snapshots<EventsSnapshot>,
  integrations: Integrations,
  private val connect: suspend () -> KubeClient,
) {
  private val connecting = Mutex()
  private var client: KubeClient? = null

  private suspend fun client(): KubeClient = connecting.withLock { client ?: connect().also { client = it } }

  val nodes: Resource<List<KubeNode>> = Resource(scope, queue) { client().listNodes().items }

  /** Every pod as a table line: light enough to read whole on a slow link. */
  val pods: Resource<List<PodSummary>> = Resource(scope, queue) { client().podSummaries() }

  val events = EventsFeed(scope, queue, key, eventSnapshots, ::client)

  val argoApps: Resource<List<ArgoApp>> = Resource(scope, queue) { Integrations.argoApps(client()) }

  val cephClusters: Resource<List<CephCluster>> = Resource(scope, queue) { Integrations.cephClusters(client()) }

  /** Active alerts, silenced ones included, of the Alertmanager in use. */
  val alerts: Resource<Pair<Integration, List<AmAlert>>> =
    Resource(scope, queue) {
      val kube = client()
      integrations.ready(kube)
      val am = integrations.active(IntegrationKind.ALERTMANAGER) ?: error("No Alertmanager found, or it is turned off")
      am to Integrations.alerts(kube, am)
    }

  /** Reads [parts] again ahead of any background read, and returns once they all answered. */
  suspend fun refresh(vararg parts: Resource<*>, priority: Priority = Priority.USER) {
    parts.map { it.refresh(priority) }.awaitAll()
  }

  fun close() = scope.cancel()
}
