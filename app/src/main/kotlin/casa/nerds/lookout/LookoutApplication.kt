package casa.nerds.lookout

import android.app.Application
import android.os.SystemClock
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.ExecRecord
import casa.nerds.lookout.data.ShellWindow
import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeTls
import casa.nerds.lookout.store.AppLock
import casa.nerds.lookout.store.ClusterStore
import casa.nerds.lookout.store.Onboarding
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.Snapshots
import casa.nerds.lookout.store.RecentStore
import casa.nerds.lookout.store.ShellSettings
import casa.nerds.lookout.store.SnoozeStore
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.TalosStore
import casa.nerds.lookout.store.ThemeSetting
import casa.nerds.lookout.talos.ResolvedTalosContext
import casa.nerds.lookout.update.UpdateClient
import casa.nerds.lookout.update.UpdateSettings
import casa.nerds.lookout.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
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

  lateinit var snoozes: SnoozeStore
    private set

  /** Every list call of every cluster waits its turn here. */
  private val fetches = FetchQueue()
  private val clusterData = ConcurrentHashMap<String, ClusterData>()

  /** Every read of [cluster] goes through this, kept for the life of the process. */
  fun data(cluster: StoredCluster): ClusterData =
    clusterData.computeIfAbsent(cluster.key) {
      ClusterData(CoroutineScope(SupervisorJob(appScope.coroutineContext[Job])), fetches, cluster.key, eventSnapshots, integrations, { kubeClient(cluster) }, { talosContext(cluster) }, { cluster.key in clusters.readOnly.value }, execRecords)
    }

  /** The reads of the selected cluster, once the stored clusters are known; null when none is selected. */
  suspend fun currentData(): ClusterData? {
    clusters.awaitLoaded()
    return clusters.selected.value?.let(::data)
  }

  val nowSnapshots by lazy { Snapshots(this, "now", NowSnapshot.serializer()) }

  val eventSnapshots by lazy { Snapshots(this, "events", EventsSnapshot.serializer()) }

  /** The records of the shell sessions opened in each cluster, encrypted like the snapshots. */
  private val execRecords by lazy { Snapshots(this, "exec", ListSerializer(ExecRecord.serializer())) }

  /** What the owner set for the shell. */
  val shellSettings by lazy { ShellSettings(this) }

  /** Which container's shell is unlocked now. */
  val shell = ShellWindow(SystemClock::elapsedRealtime)

  lateinit var lock: AppLock
    private set

  lateinit var theme: ThemeSetting
    private set

  lateinit var onboarding: Onboarding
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
    snoozes = SnoozeStore(this)
    integrations = Integrations(this)
    lock = AppLock(this)
    theme = ThemeSetting(this)
    onboarding = Onboarding.of(this)
    updates = UpdateSettings(this)
    updater = Updater(this, appScope, updates, UpdateClient(baseHttp))
    updater.start()
    appScope.launch {
      var discovery: Job? = null
      clusters.selected.collect { selected ->
        val id = selected?.key
        recents.use(id)
        integrations.use(id)
        // On its own, and dropped on a switch: a discovery still waiting on the cluster just left must not hold back the next one.
        discovery?.cancel()
        discovery = selected?.let { launch { runCatching { data(it).call(Priority.BACKGROUND) { client -> integrations.discover(client) } } } }
      }
    }
    appScope.launch {
      clusters.load()
      onboarding.decide(hasClusters = clusters.clusters.value.isNotEmpty())
    }
    appScope.launch { talos.load() }
    appScope.launch { lock.locked.collect { locked -> if (locked) shell.close() } }
  }

  /** The Talos context paired with [cluster], or null when there is none. */
  private suspend fun talosContext(cluster: StoredCluster): ResolvedTalosContext? {
    talos.awaitLoaded()
    return talos.resolveFor(cluster.key, cluster.context)?.withEndpointFrom(cluster.server)
  }

  /** Stores a kubeconfig and returns its contexts. A file imported again brings new credentials, so every cluster connects anew. */
  suspend fun importKubeconfig(text: String): List<String> = clusters.import(text).also { clusterData.values.forEach { it.reconnect() } }

  /** Deletes a kubeconfig file and everything kept for its contexts. */
  suspend fun removeKubeconfig(fileId: String) {
    val gone = clusters.remove(fileId)
    gone.forEach { clusterData.remove(it)?.close() }
    recents.forget(gone)
    snoozes.forget(gone)
    integrations.forget(gone)
    talos.forget(gone)
    nowSnapshots.forget(gone)
    eventSnapshots.forget(gone)
    execRecords.forget(gone)
    shellSettings.forget(gone)
  }

  private suspend fun kubeClient(cluster: StoredCluster): KubeClient {
    val context = clusters.resolve(cluster)
    return KubeClient(context.server, KubeTls.client(context, baseHttp))
  }
}
