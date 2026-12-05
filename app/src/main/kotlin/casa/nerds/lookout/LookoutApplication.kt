package casa.nerds.lookout

import android.app.Application
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeTls
import casa.nerds.lookout.store.AppLock
import casa.nerds.lookout.store.ClusterStore
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.Snapshots
import casa.nerds.lookout.store.RecentStore
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.TalosStore
import casa.nerds.lookout.talos.ResolvedTalosContext
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.ui.components.ScreenCache
import casa.nerds.lookout.update.UpdateClient
import casa.nerds.lookout.update.UpdateSettings
import casa.nerds.lookout.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import okhttp3.OkHttpClient

class LookoutApplication : Application() {
  val appScope = CoroutineScope(SupervisorJob())
  lateinit var clusters: ClusterStore
    private set

  lateinit var talos: TalosStore
    private set

  lateinit var recents: RecentStore
    private set

  lateinit var integrations: Integrations
    private set

  val screens = ScreenCache()

  /** Every list call of every cluster waits its turn here. */
  private val fetches = FetchQueue()
  private val clusterData = ConcurrentHashMap<String, ClusterData>()

  /** The shared lists of [cluster], kept for the life of the process. */
  fun data(cluster: StoredCluster): ClusterData =
    clusterData.computeIfAbsent(cluster.key) { ClusterData(CoroutineScope(SupervisorJob(appScope.coroutineContext[Job])), fetches) { kubeClient(cluster) } }

  val nowSnapshots by lazy { Snapshots(this, "now", NowSnapshot.serializer()) }

  val eventSnapshots by lazy { Snapshots(this, "events", EventsSnapshot.serializer()) }

  lateinit var lock: AppLock
    private set

  lateinit var updates: UpdateSettings
    private set

  lateinit var updater: Updater
    private set

  /** Shared connection pool and dispatcher; each cluster derives its own TLS settings from it. */
  private val baseHttp = OkHttpClient()

  override fun onCreate() {
    super.onCreate()
    clusters = ClusterStore(this)
    talos = TalosStore(this)
    recents = RecentStore(this)
    integrations = Integrations(this)
    lock = AppLock(this)
    updates = UpdateSettings(this)
    updater = Updater(this, appScope, updates, UpdateClient(baseHttp))
    updater.start()
    appScope.launch {
      clusters.selected.collect { selected ->
        val id = selected?.key
        recents.use(id)
        integrations.use(id)
        if (selected != null) runCatching { integrations.discover(kubeClient(selected)) }
      }
    }
    appScope.launch { clusters.load() }
    appScope.launch { talos.load() }
  }

  /** The selected cluster's client, or null when none is selected. */
  suspend fun currentKube(): Pair<StoredCluster, KubeClient>? {
    clusters.awaitLoaded()
    return clusters.selected.value?.let { it to kubeClient(it) }
  }

  /** The Talos context paired with the selected cluster, or null when there is none. */
  suspend fun currentTalosContext(): ResolvedTalosContext? {
    clusters.awaitLoaded()
    talos.awaitLoaded()
    val cluster = clusters.selected.value ?: return null
    return talos.resolveFor(cluster.key, cluster.context)?.withEndpointFrom(cluster.server)
  }

  /** The Talos API client of the selected cluster; fails when it has no talosconfig paired. */
  suspend fun currentTalos(): TalosClient =
    TalosClient(currentTalosContext() ?: throw IllegalStateException("Add a talosconfig for this cluster in Settings, Talos"))

  /** Deletes a kubeconfig file and everything kept for its contexts. */
  suspend fun removeKubeconfig(fileId: String) {
    val gone = clusters.remove(fileId)
    gone.forEach { clusterData.remove(it)?.close() }
    recents.forget(gone)
    integrations.forget(gone)
    talos.forget(gone)
    nowSnapshots.forget(gone)
    eventSnapshots.forget(gone)
  }

  suspend fun kubeClient(cluster: StoredCluster): KubeClient {
    val context = clusters.resolve(cluster)
    return KubeClient(context.server, KubeTls.client(context, baseHttp))
  }
}
