package casa.nerds.lookout

import android.app.Application
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeTls
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.store.ClusterStore
import casa.nerds.lookout.store.RecentStore
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.TalosStore
import casa.nerds.lookout.talos.TalosClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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

  /** Shared connection pool and dispatcher; each cluster derives its own TLS settings from it. */
  private val baseHttp = OkHttpClient()

  override fun onCreate() {
    super.onCreate()
    clusters = ClusterStore(this)
    talos = TalosStore(this)
    recents = RecentStore(this)
    integrations = Integrations(this)
    appScope.launch {
      clusters.selected.collect { selected ->
        val id = selected?.let { c -> "${c.fileId}/${c.context}" }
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

  /** The Talos API client of the imported talosconfig; fails when none is imported. */
  suspend fun currentTalos(): TalosClient {
    talos.awaitLoaded()
    return TalosClient(talos.context.value ?: throw IllegalStateException("No talosconfig imported"))
  }

  suspend fun kubeClient(cluster: StoredCluster): KubeClient {
    val context = clusters.resolve(cluster)
    return KubeClient(context.server, KubeTls.client(context, baseHttp))
  }
}
