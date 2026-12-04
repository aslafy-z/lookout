package casa.nerds.lookout.ui.machines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosEtcdMember
import casa.nerds.lookout.talos.TalosService
import casa.nerds.lookout.ui.components.ScreenCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

data class MachineRow(
  val name: String,
  val address: String,
  val controlPlane: Boolean,
  val kubeReady: Boolean?,
  val talosVersion: String?,
  val arch: String?,
  val services: List<TalosService>,
  val error: String?,
  /** Listed from Kubernetes, the Talos API not answered yet. */
  val pending: Boolean = false,
) {
  val unhealthyServices: List<TalosService>
    get() = services.filter { it.healthy == false || it.state !in setOf("Running", "Finished") }
}

sealed interface MachinesUiState {
  data object NoTalosconfig : MachinesUiState

  data object Loading : MachinesUiState

  /** [etcdPending] keeps the etcd card's slot while its slower call runs. */
  data class Loaded(
    val context: String,
    val machines: List<MachineRow>,
    val etcd: List<TalosEtcdMember>?,
    val etcdPending: Boolean,
    val note: String?,
    /** The control plane the etcd member list was asked of. */
    val etcdNode: String? = null,
    /** Why that control plane's etcd did not list its members. */
    val etcdError: String? = null,
  ) : MachinesUiState

  data class Failed(val message: String) : MachinesUiState
}

/**
 * Machines come from the selected Kubernetes cluster's nodes when one is reachable, else from
 * the talosconfig's nodes or endpoints. Each is then asked for its Talos version and services.
 */
class MachinesViewModel(private val app: LookoutApplication) : ViewModel() {

  private val _state = MutableStateFlow<MachinesUiState>(MachinesUiState.Loading)
  val state: StateFlow<MachinesUiState> = _state.asStateFlow()

  // Declared before init: the first refresh runs inside it.
  private var job: Job? = null
  private val _pulling = MutableStateFlow(false)

  /** A refresh the user asked for is still filling rows in. */
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()

  private val cacheKey: String
    get() = "${app.clusters.selected.value?.key}|machines"

  init {
    // The last list of this cluster shows at once; a fresh one is not read again.
    val cached = app.screens.get<MachinesUiState.Loaded>(cacheKey)
    if (cached != null) _state.value = cached.first
    var skip = cached != null && cached.second < ScreenCache.FRESH_MS
    viewModelScope.launch {
      combine(app.talos.pairs, app.clusters.selected) { _, _ -> }.collect {
        if (skip) skip = false else refresh(byUser = false)
      }
    }
  }

  /**
   * Lists the machines at once from Kubernetes (or the talosconfig), then fills each row and
   * the etcd card as its own Talos calls answer, so one slow or dead machine holds up nothing.
   * A refresh keeps the previous details on screen until the new ones land.
   */
  fun refresh(byUser: Boolean = true) {
    job?.cancel()
    if (byUser) _pulling.value = true
    val previous = (_state.value as? MachinesUiState.Loaded)?.machines.orEmpty().associateBy { it.address }
    if (previous.isEmpty()) _state.value = MachinesUiState.Loading
    job =
      viewModelScope.launch {
        val talosContext = app.currentTalosContext()
        if (talosContext == null) {
          _state.value = MachinesUiState.NoTalosconfig
          return@launch
        }
        try {
          val (targets, note) = targets(talosContext.nodes)
          val talos = TalosClient(talosContext)
          val rows =
            targets.map { t ->
              previous[t.node ?: "endpoint"]?.copy(kubeReady = t.ready, pending = true)
                ?: MachineRow(t.name, t.node ?: "endpoint", t.controlPlane, t.ready, null, null, emptyList(), null, pending = true)
            }
          val kubeEtcdNode = targets.firstOrNull { it.controlPlane }
          show(
            MachinesUiState.Loaded(
              talosContext.name,
              rows.sortedWith(compareByDescending<MachineRow> { it.controlPlane }.thenBy { it.name }),
              etcd = null,
              etcdPending = kubeEtcdNode != null,
              etcdNode = kubeEtcdNode?.node,
              note = note,
            )
          )
          kubeEtcdNode?.let { launch { loadEtcd(talos, it.node) } }
          targets.forEach { t ->
            launch {
              val row =
                runCatching { withTimeout(NODE_TIMEOUT) { talos.node(t.node) } }
                  .fold(
                    onSuccess = { MachineRow(it.hostname ?: t.name, t.node ?: "endpoint", t.controlPlane || it.runsEtcd, t.ready, it.version, it.arch, it.services, null) },
                    onFailure = {
                      val why = if (it is TimeoutCancellationException) "no answer in ${NODE_TIMEOUT / 1000} s" else it.message ?: "unreachable"
                      MachineRow(t.name, t.node ?: "endpoint", t.controlPlane, t.ready, null, null, emptyList(), "Talos API: $why")
                    },
                  )
              val loaded = updateLoaded { l -> l.copy(machines = l.machines.map { if (it.address == row.address) row else it }) }
              // Without Kubernetes, the first machine that runs etcd is where to ask for members.
              if (kubeEtcdNode == null && row.controlPlane && loaded != null && !loaded.etcdPending && loaded.etcd == null && loaded.etcdError == null) {
                updateLoaded { it.copy(etcdPending = true, etcdNode = t.node) }
                loadEtcd(talos, t.node)
              }
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.value = MachinesUiState.Failed(e.message ?: e::class.simpleName.orEmpty())
        }
      }
    // The job ends once every row's calls are done; a refresh that replaced it keeps the indicator.
    val current = job
    current?.invokeOnCompletion { if (job === current) _pulling.value = false }
  }

  private fun show(loaded: MachinesUiState.Loaded) {
    _state.value = loaded
    app.screens.put(cacheKey, loaded)
  }

  private suspend fun loadEtcd(talos: TalosClient, node: String?) {
    val etcd = runCatching { withTimeout(NODE_TIMEOUT) { talos.etcdMembers(node) } }
    val error = etcd.exceptionOrNull()?.let { e -> if (e is TimeoutCancellationException) "no answer in ${NODE_TIMEOUT / 1000} s" else e.message ?: e::class.simpleName }
    updateLoaded { it.copy(etcd = etcd.getOrNull(), etcdPending = false, etcdError = error) }
  }

  private fun updateLoaded(change: (MachinesUiState.Loaded) -> MachinesUiState.Loaded): MachinesUiState.Loaded? {
    val current = _state.value as? MachinesUiState.Loaded ?: return null
    return change(current).also(::show)
  }

  /** [node] is the value of the Talos `node` header; null talks to the endpoint itself. */
  private data class Target(val name: String, val node: String?, val controlPlane: Boolean, val ready: Boolean?)

  private suspend fun targets(talosNodes: List<String>): Pair<List<Target>, String?> {
    val fallback =
      if (talosNodes.isNotEmpty()) talosNodes.map { Target(it, it, controlPlane = false, ready = null) }
      else listOf(Target("endpoint", null, controlPlane = false, ready = null))
    val cluster = app.clusters.selected.value ?: return fallback to "No Kubernetes cluster selected; showing the talosconfig nodes"
    val nodes = runCatching { app.kubeClient(cluster).listNodes().items }
    val list = nodes.getOrElse { return fallback to "Kubernetes not reachable (${it.message}); showing the talosconfig nodes" }
    val talosNodes = list.filter { it.runsTalos }
    if (talosNodes.isEmpty()) return fallback to "${cluster.context} does not run Talos; showing the talosconfig nodes"
    return talosNodes.mapNotNull { n -> n.internalIp?.let { Target(n.metadata.name, it, n.isControlPlane, n.isReady) } } to null
  }

  private companion object {
    const val NODE_TIMEOUT = 10_000L
  }
}
