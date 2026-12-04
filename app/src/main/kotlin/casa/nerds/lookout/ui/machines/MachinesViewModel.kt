package casa.nerds.lookout.ui.machines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosEtcdMember
import casa.nerds.lookout.talos.TalosService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class MachineRow(
  val name: String,
  val address: String,
  val controlPlane: Boolean,
  val kubeReady: Boolean?,
  val talosVersion: String?,
  val arch: String?,
  val services: List<TalosService>,
  val error: String?,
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

  init {
    viewModelScope.launch { combine(app.talos.pairs, app.clusters.selected) { _, _ -> }.collect { refresh() } }
  }

  fun refresh() {
    _state.value = MachinesUiState.Loading
    viewModelScope.launch {
      val talosContext = app.currentTalosContext()
      if (talosContext == null) {
        _state.value = MachinesUiState.NoTalosconfig
        return@launch
      }
      try {
        val (targets, note) = targets(talosContext.nodes)
        TalosClient(talosContext).let { talos ->
          val rows =
            targets
              .map { t ->
                async {
                  runCatching { talos.node(t.node) }
                    .fold(
                      onSuccess = { MachineRow(it.hostname ?: t.name, t.node ?: "endpoint", t.controlPlane || it.runsEtcd, t.ready, it.version, it.arch, it.services, null) },
                      onFailure = { MachineRow(t.name, t.node ?: "endpoint", t.controlPlane, t.ready, null, null, emptyList(), "Talos API: ${it.message ?: "unreachable"}") },
                    )
                }
              }
              .awaitAll()
          val etcdNode = rows.firstOrNull { it.controlPlane }?.let { row -> targets.first { (it.node ?: "endpoint") == row.address } }
          val loaded =
            MachinesUiState.Loaded(
              talosContext.name,
              rows.sortedWith(compareByDescending<MachineRow> { it.controlPlane }.thenBy { it.name }),
              etcd = null,
              etcdPending = etcdNode != null,
              etcdNode = etcdNode?.node,
              note = note,
            )
          _state.value = loaded
          // etcd can take a full timeout to answer on a sick control plane, so it fills in after.
          val etcd = etcdNode?.let { runCatching { talos.etcdMembers(it.node) } }
          if (_state.value === loaded) {
            _state.value = loaded.copy(etcd = etcd?.getOrNull(), etcdPending = false, etcdError = etcd?.exceptionOrNull()?.let { it.message ?: it::class.simpleName })
          }
        }
      } catch (e: Exception) {
        _state.value = MachinesUiState.Failed(e.message ?: e::class.simpleName.orEmpty())
      }
    }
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
}
