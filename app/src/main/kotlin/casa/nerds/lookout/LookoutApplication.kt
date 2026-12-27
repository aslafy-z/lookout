package casa.nerds.lookout

import kotlinx.coroutines.flow.stateIn
import android.os.Bundle
import android.app.Activity
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.Flow
import android.net.Network
import android.app.Application
import android.content.ComponentCallbacks2
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import casa.nerds.lookout.cloud.CloudClients
import casa.nerds.lookout.cloud.CloudInput
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.cloud.CloudProvider
import casa.nerds.lookout.cloud.CloudSession
import casa.nerds.lookout.cloud.CloudSignIns
import casa.nerds.lookout.cloud.MfaGiven
import casa.nerds.lookout.cloud.MfaUser
import casa.nerds.lookout.cloud.aws.AwsWay
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Drains
import casa.nerds.lookout.data.EndedDrain
import casa.nerds.lookout.data.FetchQueues
import casa.nerds.lookout.data.FileTransfers
import casa.nerds.lookout.data.OpenShells
import casa.nerds.lookout.data.PortForwards
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.answering
import casa.nerds.lookout.data.networksFound
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import casa.nerds.lookout.data.ReadDiagnosis
import casa.nerds.lookout.data.Reach
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.ResourceRegistry
import casa.nerds.lookout.kube.CertificateEnd
import casa.nerds.lookout.data.ShellWindow
import casa.nerds.lookout.demo.DemoApi
import casa.nerds.lookout.demo.DemoData
import casa.nerds.lookout.demo.DemoDown
import casa.nerds.lookout.demo.DemoHttp
import casa.nerds.lookout.demo.DemoSchemas
import casa.nerds.lookout.demo.DemoStory
import casa.nerds.lookout.demo.DemoTalos
import casa.nerds.lookout.drain.DrainService
import casa.nerds.lookout.shell.ShellService
import casa.nerds.lookout.store.MachinesViewStore
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.intake.ConfigIntake
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.Access
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Impersonation
import casa.nerds.lookout.kube.KubeTls
import casa.nerds.lookout.navigation.IconShortcut
import casa.nerds.lookout.navigation.LastView
import casa.nerds.lookout.navigation.LinkInbox
import casa.nerds.lookout.oidc.OidcConfig
import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.oidc.SignInWay
import casa.nerds.lookout.oidc.SignIns
import casa.nerds.lookout.store.AppLock
import casa.nerds.lookout.store.AwsProfileStore
import casa.nerds.lookout.store.CloudCredentialStore
import casa.nerds.lookout.store.ClusterStore
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.HelmSnapshot
import casa.nerds.lookout.store.HeldLists
import casa.nerds.lookout.store.LogSettings
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.store.OidcTokenStore
import casa.nerds.lookout.store.Onboarding
import casa.nerds.lookout.store.RecentStore
import casa.nerds.lookout.store.Screenshots
import casa.nerds.lookout.store.ShellSettings
import casa.nerds.lookout.store.Snapshots
import casa.nerds.lookout.store.ScaledDown
import casa.nerds.lookout.store.SnoozeStore
import casa.nerds.lookout.store.DraftStore
import casa.nerds.lookout.store.KeystoreBox
import casa.nerds.lookout.store.KubeImport
import casa.nerds.lookout.ui.objects.YamlDrafts
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.TalosStore
import casa.nerds.lookout.store.ThemeSetting
import casa.nerds.lookout.talos.ResolvedTalosContext
import java.time.Instant
import casa.nerds.lookout.update.UpdateClient
import casa.nerds.lookout.update.UpdateSettings
import casa.nerds.lookout.update.UpdateTestSource
import casa.nerds.lookout.update.Updater
import casa.nerds.lookout.widget.NowWidgets
import casa.nerds.lookout.widget.ReadStatuses
import casa.nerds.lookout.widget.WidgetSettings
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.data.SnapshotDocument
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

  lateinit var machinesViews: MachinesViewStore
    private set

  /** Every list call waits its turn here, in the queue of its cluster. */
  private val fetches = FetchQueues()
  private val clusterData = ConcurrentHashMap<String, ClusterData>()

  /** The machines of [cluster] on their way back from a reboot sent from here ([ClusterData.rebooting]); none for a cluster not read in this run. */
  fun rebooting(cluster: StoredCluster): Map<String, Long> = clusterData[cluster.key]?.rebooting?.value.orEmpty()

  /** Every read of [cluster] goes through this, kept for the life of the process. */
  fun data(cluster: StoredCluster): ClusterData =
    clusterData.computeIfAbsent(cluster.key) {
      val diagnosis = diagnosis(cluster.key)
      val scope = CoroutineScope(SupervisorJob(appScope.coroutineContext[Job]) + ResourceRegistry() + diagnosis)
      // Every call of the cluster's client tells whether its API server answers; the demo needs no network.
      val reach = Reach(if (cluster.demo) MutableStateFlow(true) else deviceOnline, scope)
      val active = combine(foreground, clusters.selected) { shown, selected -> shown && selected?.key == cluster.key }.stateIn(scope, SharingStarted.Eagerly, false)
      ClusterData(scope, fetches.of(cluster.key), cluster.key, eventSnapshots, helmSnapshots, integrations, { kubeClient(cluster, reach.interceptor(diagnosis::of)) }, { talosContext(cluster) }, { cluster.key in clusters.readOnly.value }, shell, demo = cluster.demo, demoPlays = { demoStory != null || demoDown != null }, makeTalos = if (cluster.demo) { _ -> TalosClient(DemoHttp.talos(baseHttp) { demoTalos }) } else { context -> TalosClient(context) }, objectStoreHttp = baseHttp, heldLists = heldLists.takeUnless { cluster.demo }, reach = reach, active = active, talosChanges = combine(talos.pairs, talos.configs) { _, _ -> })
    }

  /**
   * How the reads of the cluster [key] put a failure in its kind: with the phone's network at
   * that moment and the credentials the cluster's kubeconfig holds now (a new one may have been
   * imported under the same key).
   */
  private fun diagnosis(key: String) = ReadDiagnosis { e ->
    val cluster = clusters.clusters.value.firstOrNull { it.key == key }
    ReadFailure.of(
      e,
      online = online(),
      signIn = cluster?.oidcIssuer != null || cluster?.cloud != null,
      certificateEnded = cluster?.ends?.let { !it.token && it.left(System.currentTimeMillis() / 1000) == CertificateEnd.Left.Over } == true,
      onVpn = if (cluster == null || cluster.demo) null else onVpn(),
      server = cluster?.server,
      here = cluster?.here == true,
    )
  }

  /** [e], the failure of a read of the cluster in use made outside a shared read (a log, a stream), put in its kind. */
  fun failure(e: Throwable): ReadFailure = clusters.selected.value?.let { data(it).failure(e) } ?: ReadFailure.of(e, online = online())

  /**
   * The phone's default network (the VPN that is on, where it carries the app), null while it has
   * none; a new collector gets the current one first, so what comes after it is a change. A live
   * stream on a network that went away can hang without failing, so live logs open their streams
   * again when it changes. Kept for the life of the process.
   */
  val defaultNetwork: Flow<Network?> by lazy {
    callbackFlow {
        val manager =
          getSystemService(ConnectivityManager::class.java)
            ?: run {
              close()
              return@callbackFlow
            }
        // The callback says nothing while there is no network: the first value is read here.
        trySend(manager.activeNetwork)
        val callback =
          object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
              trySend(network)
            }

            override fun onLost(network: Network) {
              trySend(null)
            }
          }
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
      }
      .distinctUntilChanged()
      .shareIn(appScope, SharingStarted.Eagerly, replay = 1)
  }

  /**
   * Whether the phone has a network now, told by the system the moment one is lost or found, not
   * after a read timed out: what needs a cluster is turned off at once ([Reach]). Kept for the
   * life of the process.
   */
  val deviceOnline: StateFlow<Boolean> by lazy {
    val flow = MutableStateFlow(online())
    getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          flow.value = true
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
          flow.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        override fun onLost(network: Network) {
          flow.value = false
        }
      }
    )
    flow.asStateFlow()
  }

  /** Whether the phone has a network that reaches the internet, as the system says now. */
  fun online(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return true
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
  }

  /** Whether the calls of the app go through a VPN now: the one that is on may leave the app out. Null when the system does not say. */
  private fun onVpn(): Boolean? {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return null
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
  }

  /** The reads of the selected cluster, once the stored clusters are known; null when none is selected. */
  suspend fun currentData(): ClusterData? {
    clusters.awaitLoaded()
    return clusters.selected.value?.let(::data)
  }

  val nowSnapshots by lazy { Snapshots(this, "now", NowSnapshot.serializer()) }

  val eventSnapshots by lazy { Snapshots(this, "events", EventsSnapshot.serializer()) }

  /** The chart of each revision of the Helm releases, and nothing else of what a release stores. */
  val helmSnapshots by lazy { Snapshots(this, "helm", HelmSnapshot.serializer()) }

  /** The nodes, pods and Search's index of each cluster, for Machines and Search after a cold start. */
  val heldLists by lazy { HeldLists(this) }

  /** What the owner set for the shell. */
  val shellSettings by lazy { ShellSettings(this) }

  /** The count each workload had when Lookout took it to 0. */
  val scaledDown by lazy { ScaledDown(this) }

  /** What the owner set for every log. */
  val logSettings by lazy { LogSettings(this) }

  /** Which container's shell is unlocked now. */
  val shell = ShellWindow(SystemClock::elapsedRealtime)

  /** The shell sessions that are open: a service keeps their connection while the app is left. */
  val openShells = OpenShells { ShellService.start(this) }

  /** The port-forwards that run, of every cluster. */
  val forwards = PortForwards()

  /** The drains that run, of every cluster: a service keeps them going out of the app, and a notification says how one ended there. */
  val drains = Drains(onRun = { DrainService.start(this) }, onEnd = { if (!foreground.value || !sheetOpen(it)) DrainService.tell(this, it) })

  /** Whether the sheet or the page that tells how [ended] went is open. */
  private fun sheetOpen(ended: EndedDrain): Boolean = drains.sheetOpen(ended.tag)

  /** Whether a screen of the app has shown in this process: one started for a job, a broadcast or a widget reads nothing of a cluster. */
  val screenShown = MutableStateFlow(false)

  /** The `lookout://` link that came in and waits to be opened, once the app is unlocked. */
  val links = LinkInbox()

  /** The view on screen, which the first screen after an update opens on. */
  val lastView by lazy { LastView(File(noBackupFilesDir, LastView.FILE), { packageManager.getPackageInfo(packageName, 0).lastUpdateTime }, System::currentTimeMillis, appScope) }

  /** The config another app shared or a scan read, which waits for its owner to confirm it, and the scan that runs. */
  val intake = ConfigIntake()

  /** What the start found of an etcd snapshot the last process did not see the end of, told once ([SnapshotDocument.sweep]). */
  val snapshotLeftover = MutableStateFlow<Txt?>(null)

  /** The dialog about a snapshot cut short was closed: it is not said again. */
  fun leftoverShown() {
    snapshotLeftover.value = null
    appScope.launch(Dispatchers.IO) { SnapshotDocument.leftovers(this@LookoutApplication).shown() }
  }

  /** The removal of that snapshot at the start; a new save waits for it. */
  lateinit var snapshotSweep: Job

  lateinit var lock: AppLock
    private set

  lateinit var screenshots: Screenshots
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

  private val oidcTokens by lazy { OidcTokenStore(this) }

  /** The OpenID Connect sessions of the clusters that sign in that way, and the sign-in that runs. */
  val signIns by lazy { SignIns(appScope, oidcTokens::of, { KubeTls.issuerClient(it, baseHttp) }, oidcReturn(packageName), ::signedIn) }

  /** How [cluster] signs in with OpenID Connect, or null when it does not. */
  suspend fun oidcConfig(cluster: StoredCluster): OidcConfig? = if (cluster.oidcIssuer == null) null else (runCatching { clusters.resolve(cluster) }.getOrNull()?.auth as? Auth.Oidc)?.config

  /** The OpenID Connect session of [cluster], with its stored tokens read, or null when it signs in another way. */
  suspend fun oidcSession(cluster: StoredCluster): OidcSession? = oidcConfig(cluster)?.let { config -> withContext(Dispatchers.IO) { signIns.session(cluster.key, config) } }

  /** Starts a sign-in for [cluster], shown by the sign-in sheet. */
  suspend fun signIn(cluster: StoredCluster, way: SignInWay) {
    oidcConfig(cluster)?.let { signIns.start(cluster.key, it, way) }
  }

  private val cloudCredentials by lazy { CloudCredentialStore(this) }

  /** The AWS profiles imported from `~/.aws`, which the sign-in sheet of an EKS cluster starts from. */
  val awsProfiles by lazy { AwsProfileStore(this) }

  /** The cloud sessions of the clusters whose exec plugin Lookout stands in for, and the cloud sign-in that runs. */
  val cloudSignIns by lazy { CloudSignIns(appScope, cloudCredentials::of, CloudClients(baseHttp), oidcReturn(packageName), ::signedIn) }

  /** The cloud plugin [cluster] signs in with, or null when it signs in another way. */
  suspend fun cloudPlugin(cluster: StoredCluster): CloudPlugin? = if (cluster.cloud == null) null else (runCatching { clusters.resolve(cluster) }.getOrNull()?.auth as? Auth.Cloud)?.plugin

  /** The cloud session of [cluster], with its stored credentials read, or null when it signs in another way. */
  suspend fun cloudSession(cluster: StoredCluster): CloudSession? = cloudPlugin(cluster)?.let { plugin -> withContext(Dispatchers.IO) { cloudSignIns.session(cluster.key, plugin) } }

  /** The other cluster whose MFA code serves the sign-in of [cluster] by [way] too, if any, once the credentials of the other EKS clusters are read. */
  suspend fun mfaGiven(cluster: StoredCluster, way: AwsWay.Keys): MfaGiven {
    val user = way.mfaSerial?.let { MfaUser(way.keys.accessKeyId, it) } ?: return MfaGiven(null)
    val stored = clusters.clusters.value
    stored.filter { it.cloud == CloudProvider.EKS && it.key != cluster.key }.forEach { val _ = cloudSession(it) }
    val (key, credentials) = cloudSignIns.opened(user, cluster.key) ?: return MfaGiven(null)
    return MfaGiven(stored.firstOrNull { it.key == key }?.let(clusters::nameOf), credentials.expiresAt ?: 0)
  }

  /** Starts the cloud sign-in of [cluster] with what the person entered, shown by its sheet. */
  suspend fun cloudSignIn(cluster: StoredCluster, input: CloudInput) {
    cloudPlugin(cluster)?.let { cloudSignIns.start(cluster.key, it, input) }
  }

  /**
   * Key of the cluster a kubeconfig just brought that signs in at a cloud and has no credentials
   * yet, whose sheet asks for them once ([KubeImport.toSignIn]).
   */
  val cloudToAsk = MutableStateFlow<String?>(null)

  /** The key of a cluster the person just signed in to, for what is not a shared read: a log opens again what the end of the last sign-in stopped. */
  val signedInTo = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

  /** What failed for want of a token is read again, and integrations are looked for again. */
  private fun signedIn(clusterKey: String) {
    val _ = signedInTo.tryEmit(clusterKey)
    val cluster = clusters.clusters.value.firstOrNull { it.key == clusterKey } ?: return
    appScope.launch {
      val data = data(cluster)
      val _ = runCatching { data.refresh(data.nodes, data.pods) }
      data.retryRefused()
      if (clusters.selected.value?.key == clusterKey) {
        val _ = runCatching { data.discover(Priority.BACKGROUND) }
      }
    }
  }

  /**
   * The system is short of memory: what is held for pages opened again goes, the held logs and
   * keyed reads first. Not on a process merely gone to the background (`TRIM_MEMORY_BACKGROUND`,
   * sent soon after the app is left): a warm return offline needs exactly that. Android 14 and
   * later send neither level here; [onLowMemory] stands for them.
   */
  @Suppress("DEPRECATION")
  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    when {
      level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> clusterData.values.forEach { it.forgetHeld() }
      level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> clusterData.values.forEach { it.forgetHeld(all = false) }
    }
  }

  override fun onLowMemory() {
    super.onLowMemory()
    clusterData.values.forEach { it.forgetHeld() }
  }

  private val _foreground = MutableStateFlow(false)

  /** Whether a screen of the app is started now: what asks a cluster on its own (a server that does not answer, asked again) runs only then. */
  val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

  override fun onCreate() {
    super.onCreate()
    registerActivityLifecycleCallbacks(
      object : ActivityLifecycleCallbacks {
        private var started = 0

        override fun onActivityStarted(activity: Activity) {
          started++
          _foreground.value = true
        }

        override fun onActivityStopped(activity: Activity) {
          started = (started - 1).coerceAtLeast(0)
          _foreground.value = started > 0
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
      }
    )
    appScope.launch { foreground.collect { shown -> if (shown) DrainService.clearTold(this@LookoutApplication) } }
    appScope.launch {
      // A network found again, or another one (a VPN turned on, Wi-Fi left for mobile data): every cluster read is tried again at once, not at its next poll.
      networksFound(defaultNetwork, deviceOnline).collect { clusterData.values.forEach { it.networkBack() } }
    }
    // Failures worded by Lookout and the snapshots written to disk are put in words with these.
    Words.resources = resources
    clusters = ClusterStore(this)
    talos = TalosStore(this)
    recents = RecentStore(this)
    snoozes = SnoozeStore(this)
    val drafts = DraftStore(File(noBackupFilesDir, "drafts"), KeystoreBox())
    YamlDrafts.store = drafts
    appScope.launch(Dispatchers.IO) { drafts.prune() }
    machinesViews = MachinesViewStore(getSharedPreferences("machines", MODE_PRIVATE))
    integrations = Integrations(this).also { it.diagnose = ::failure }
    lock = AppLock(this)
    screenshots = Screenshots(this)
    theme = ThemeSetting(this)
    onboarding = Onboarding.of(this)
    val testSource = UpdateTestSource.read(this)
    updates = UpdateSettings(this, testSource)
    updater = Updater(this, appScope, updates, if (testSource == null) UpdateClient(baseHttp, online = ::online, appId = packageName) else UpdateClient(baseHttp, downloads = testSource, api = testSource, online = ::online, appId = packageName))
    updater.start()
    appScope.launch(Dispatchers.IO) { val _ = runCatching { IconShortcut.publish(this@LookoutApplication) } }
    // Shell session records may remain on disk from an install that stored them: nothing reads them.
    appScope.launch(Dispatchers.IO) { File(filesDir, SESSION_RECORDS).deleteRecursively() }
    // A copy of a machine file may remain from a download or a share the process did not see the end of.
    appScope.launch(Dispatchers.IO) { FileTransfers.clear(this@LookoutApplication) }
    // An etcd snapshot the process died writing holds every Secret of its cluster: it goes now.
    snapshotSweep = appScope.launch(Dispatchers.IO) { snapshotLeftover.value = SnapshotDocument.sweep(this@LookoutApplication) }
    appScope.launch {
      var discovery: Job? = null
      clusters.selected.collect { selected ->
        val id = selected?.key
        recents.use(id)
        integrations.use(id)
        // On its own, and dropped on a switch: a discovery still waiting on the cluster just left must not hold back the next one.
        discovery?.cancel()
        discovery =
          selected?.let { cluster ->
            launch {
              screenShown.first { shown -> shown }
              val data = data(cluster)
              // A discovery that failed is made again once the nodes and pods answer, read by whichever screen shows them:
              // the cluster's page would go on saying why it could not be read. Once each time that comes true, so a
              // discovery that fails again while they answer is not repeated at every poll.
              launch {
                val answer = combine(data.nodes.last, data.pods.last) { n, p -> answering(n, p) }
                val failed = integrations.known.map { it.cluster == cluster.key && it.problem != null }
                combine(answer, failed) { a, d -> a && d }.distinctUntilChanged().filter { it }.collect {
                  val _ = runCatching { data.discover(Priority.BACKGROUND) }
                }
              }
              val _ = runCatching { data.discover(Priority.BACKGROUND) }
              // An app opened again after a while may find what was installed meanwhile.
              var discoveredAt = System.currentTimeMillis()
              foreground.filter { shown -> shown && System.currentTimeMillis() - discoveredAt >= DISCOVER_AGAIN }.collect {
                val _ = runCatching { data.discover(Priority.BACKGROUND) }
                discoveredAt = System.currentTimeMillis()
              }
            }
          }
      }
    }
    appScope.launch {
      clusters.load()
      onboarding.decide(hasClusters = clusters.clusters.value.isNotEmpty())
    }
    appScope.launch { talos.load() }
    appScope.launch { awsProfiles.load() }
    appScope.launch { NowWidgets.follow(this@LookoutApplication) }
    appScope.launch { lock.locked.collect { locked -> if (locked) shell.close() } }
    // A cluster set read-only loses its port-forwards at once: their open connections end with them.
    appScope.launch { clusters.readOnly.collect { forwards.stopClusters(it) } }
  }

  /** The Talos context paired with [cluster], or null when there is none. The demo's own is always paired. */
  private suspend fun talosContext(cluster: StoredCluster): ResolvedTalosContext? {
    if (cluster.demo) return DEMO_TALOS_CONTEXT
    talos.awaitLoaded()
    // Its address may have changed since its data was made.
    val server = clusters.clusters.value.firstOrNull { it.key == cluster.key }?.server ?: cluster.server
    return talos.resolveFor(cluster.key, cluster.context)?.withEndpointFrom(server)
  }

  /**
   * Stores a kubeconfig, its new clusters [readOnly] or not, and returns the clusters it added or gave credentials to. A
   * file imported again brings new credentials, so every cluster connects anew; one whose `as` fields changed starts over
   * as [setActAs] does.
   */
  suspend fun importKubeconfig(text: String, readOnly: Boolean): List<StoredCluster> {
    val acted = clusters.clusters.value.associate { it.key to clusters.actAsOf(it) }
    return clusters.import(text, readOnly).also { stored ->
      clusterData.values.forEach { it.credentialsChanged() }
      val ask = stored.filter { it.cloud != null && cloudSession(it)?.status?.value == OidcStatus.SignedOut }.map { it.key }
      KubeImport.toSignIn(ask, clusters.selected.value?.key)?.let { cloudToAsk.value = it }
      clusters.clusters.value.filter { clusterData.containsKey(it.key) && acted[it.key].let { was -> was != null && was != clusters.actAsOf(it) } }.forEach { startOver(it) }
    }
  }

  /** Stores a talosconfig, pairs its current context with [cluster] when given, and reads again what the Talos API refused; returns its contexts. */
  suspend fun importTalosconfig(text: String, cluster: String?): List<String> = talos.import(text, cluster).also { clusterData.values.forEach { it.talosChanged() } }

  /** Pairs [cluster] with the Talos context [choice], or with none, and reads again what the one before failed. */
  fun pairTalos(cluster: String, choice: String?) {
    talos.pair(cluster, choice)
    appScope.launch { clusterData[cluster]?.talosChanged() }
  }

  /**
   * Forgets what was read and kept for [cluster]: the snapshots on disk, every read in memory and
   * the integrations found, which are looked for again. The person's choices stay:
   * pins, snoozes, recent objects, integration switches, the read-only switch, the sign-in and
   * the talosconfig pairing.
   */
  suspend fun clearCache(cluster: StoredCluster) {
    val one = listOf(cluster.key)
    val data = data(cluster)
    // The reads and the connection first: the generation they bump keeps a write on its way from landing after the forget below.
    data.clearCache()
    nowSnapshots.forget(one)
    eventSnapshots.forget(one)
    helmSnapshots.forget(one)
    integrations.forgetFound(cluster.key)
    // After the reads forgot their values: a list written by a read on its way is forgotten too.
    heldLists.forget(one)
    if (clusters.selected.value?.key == cluster.key) {
      val _ = runCatching { data.discover(Priority.USER) }
    }
  }

  /**
   * Sets who [cluster] acts as (null: the kubeconfig's `as` fields). Its shells and port-forwards,
   * which hold the identity before, close without asking: the sheet says so. What was read as
   * that identity is forgotten, as by a cleared cache, and screens read anew as the new one.
   */
  suspend fun setActAs(cluster: StoredCluster, impersonation: Impersonation?) {
    clusters.setActAs(cluster.key, impersonation)
    startOver(cluster)
  }

  /**
   * Reaches [cluster] at [address], or at the one of its kubeconfig when null. Another server may
   * answer there: what was read is forgotten, as for another identity.
   */
  suspend fun setServer(cluster: StoredCluster, address: String?) {
    clusters.setServer(cluster.key, address)
    startOver(clusters.clusters.value.firstOrNull { it.key == cluster.key } ?: cluster)
  }

  /** Forgets what was read as the identity [cluster] had, and closes the shells and port-forwards that hold it. */
  private suspend fun startOver(cluster: StoredCluster) {
    clearCache(cluster)
    forwards.stopClusters(listOf(cluster.key))
    if (shell.open.value?.cluster == cluster.key) shell.close()
  }

  /** Deletes a kubeconfig file and everything kept for its contexts. */
  suspend fun removeKubeconfig(fileId: String) {
    // A file that cannot be opened names no context: its Talos pairings are found by its id.
    val gone = (clusters.remove(fileId) + talos.pairs.value.keys.filter { it.startsWith("$fileId/") }).distinct()
    forwards.stopClusters(gone)
    gone.forEach {
      clusterData.remove(it)?.close()
      fetches.forget(it)
    }
    recents.forget(gone)
    snoozes.forget(gone)
    scaledDown.forget(gone)
    YamlDrafts.forget(gone)
    integrations.forget(gone)
    talos.forget(gone)
    nowSnapshots.forget(gone)
    eventSnapshots.forget(gone)
    helmSnapshots.forget(gone)
    heldLists.forget(gone)
    shellSettings.forget(gone)
    machinesViews.forget(gone)
    WidgetSettings(this).forgetClusters(gone.toSet())
    ReadStatuses(this).forget(gone)
    signIns.forget(gone)
    oidcTokens.forget(gone)
    cloudSignIns.forget(gone)
    cloudCredentials.forget(gone)
    if (cloudToAsk.value in gone) cloudToAsk.value = null
  }

  /**
   * The moment the demo cluster moves its times to, in place of the clock: set by the `demo_now`
   * extra, so screenshots read the same at every run. Only the demo cluster reads it.
   */
  @Volatile var demoNow: Instant? = null

  private val demoClock = { demoNow ?: Instant.now() }

  /**
   * How many made-up nodes the demo cluster lists after its own: set by the `demo_machines`
   * extra, to look at the Machines tab of a large cluster. Only the demo cluster reads it.
   */
  @Volatile var demoMachines: Int = 0

  /** Whether the demo cluster is on a day when nothing needs a person: set by the `demo_quiet` extra, for the pictures of a quiet Now. Only the demo cluster reads it. */
  @Volatile var demoQuiet: Boolean = false

  /** Whether the demo's Argo CD app `monitoring` is the busy one of `DemoBusy`: set by the `demo_busy` extra, for the pictures of an app's page. Only the demo cluster reads it. */
  @Volatile var demoBusy: Boolean = false

  /**
   * The story the demo cluster is on the day of, if any: set by the `demo_story` extra, for the
   * film of a journey, whose one change the demo then plays. Only the demo cluster reads it.
   */
  @Volatile var demoStory: DemoStory? = null

  /** What the demo cluster answers, read from the app's assets on its first call. */
  private val demo by lazy {
    val schemas =
      DemoSchemas { name ->
        try {
          assets.open(DemoSchemas.ASSETS + name)
        } catch (e: java.io.FileNotFoundException) {
          null
        }
      }
    assets.open(DEMO_DATA).use { DemoApi(DemoData.read(it), { demoQuiet }, { demoMachines }, demoClock, { demoStory }, { demoDown }, { demoBusy }, schemas) }
  }

  /**
   * The day the demo's Kubernetes API is down, if it is that day: set by the `demo_down` extra,
   * for the film of a journey, whose one change the demo then plays. Only the demo cluster reads it.
   */
  @Volatile var demoDown: DemoDown? = null

  /** What the demo's machines answer, read from the app's assets on their first call. */
  private val demoTalos by lazy { assets.open(DEMO_TALOS).use { DemoTalos.read(it, down = { demoDown }, clock = demoClock) } }

  private suspend fun kubeClient(cluster: StoredCluster, reach: Interceptor): KubeClient {
    if (cluster.demo) return KubeClient(DemoHttp.SERVER, DemoHttp.client(baseHttp) { demo }.newBuilder().addInterceptor(reach).build())
    val context = clusters.resolve(cluster).copy(impersonation = clusters.actAsOf(cluster))
    val auth = context.auth
    val bearer =
      when (auth) {
        is Auth.Oidc -> withContext(Dispatchers.IO) { signIns.session(cluster.key, auth.config) }
        is Auth.Cloud -> withContext(Dispatchers.IO) { cloudSignIns.session(cluster.key, auth.plugin) }
        else -> null
      }
    return KubeClient(context.server, KubeTls.client(context, baseHttp, bearer).newBuilder().addInterceptor(reach).build(), home = context.namespace ?: Access.DEFAULT, named = context.namespace != null) { clusters.namespaces.value[cluster.key].orEmpty() }
  }

  companion object {
    /**
     * Where the browser is sent after a sign-in, which `OidcReturnActivity` takes to bring the app
     * back: a scheme of the app's id ([appId]), so the dev app and the regular one never take each
     * other's.
     */
    fun oidcReturn(appId: String) = "$appId:/oidc"

    /** The demo cluster's data set, written by `dev/demo/capture.py`. */
    private const val DEMO_DATA = "demo/cluster.json"

    /** What the demo's Talos machines answered, written by `DemoTalosCapture`. */
    private const val DEMO_TALOS = "demo/talos.json"

    /** The talosconfig context of the demo: an endpoint that never resolves, no keys, answered by [DemoHttp.talos]. */
    private val DEMO_TALOS_CONTEXT = ResolvedTalosContext("lookout-demo", listOf(DemoHttp.TALOS_ENDPOINT), emptyList(), "", "", "")

    /** A directory of shell session records that may remain under the app's files. */
    private const val SESSION_RECORDS = "exec"

    /** How old a discovery of the integrations is before an app opened again makes another. */
    private const val DISCOVER_AGAIN = 60 * 60_000L
  }
}
