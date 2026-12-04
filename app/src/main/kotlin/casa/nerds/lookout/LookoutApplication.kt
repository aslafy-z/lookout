package casa.nerds.lookout

import android.app.Application
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeTls
import casa.nerds.lookout.store.ClusterStore
import casa.nerds.lookout.store.RecentStore
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.TalosStore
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

  /** Shared connection pool and dispatcher; each cluster derives its own TLS settings from it. */
  private val baseHttp = OkHttpClient()

  override fun onCreate() {
    super.onCreate()
    clusters = ClusterStore(this)
    talos = TalosStore(this)
    recents = RecentStore(this)
    appScope.launch { clusters.selected.collect { recents.use(it?.let { c -> "${c.fileId}/${c.context}" }) } }
    appScope.launch { clusters.load() }
    appScope.launch { talos.load() }
  }

  /** The selected cluster's client, or null when none is selected. */
  suspend fun currentKube(): Pair<StoredCluster, KubeClient>? = clusters.selected.value?.let { it to kubeClient(it) }

  suspend fun kubeClient(cluster: StoredCluster): KubeClient {
    val context = clusters.resolve(cluster)
    return KubeClient(context.server, KubeTls.client(context, baseHttp))
  }
}
