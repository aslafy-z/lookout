package casa.nerds.lookout.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SearchUiState(
  val cluster: String? = null,
  val indexing: Boolean = true,
  val indexed: Int = 0,
  val query: String = "",
  val kindFilter: String? = null,
  val kindCounts: List<Pair<String, Int>> = emptyList(),
  val hits: List<SearchHit> = emptyList(),
  val completions: List<String> = emptyList(),
  val problem: String? = null,
)

/**
 * Indexes object names of the selected cluster, then searches them as the user types. Pods come
 * from the shared list and follow it while the screen shows; other kinds are read once.
 */
class SearchViewModel(private val app: LookoutApplication) : ViewModel() {

  private val others = MutableStateFlow<List<IndexedObject>?>(null)

  /** Only collected while the screen shows, so the shared pod list is not polled behind it. */
  private val index: Flow<List<IndexedObject>?> =
    flow {
        val cluster = app.currentKube()?.first ?: return@flow emit(emptyList())
        val key = "${cluster.key}|search-index"
        // The index of this cluster from an earlier visit answers at once; a fresh one replaces it.
        app.screens.get<List<IndexedObject>>(key)?.let { emit(it.first) }
        val pods = app.data(cluster).pods.state.map { it.value ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        emitAll(
          combine(pods, others) { p, o -> if (p == null || o == null) null else withProblems(p.map { it.asPod() }, o).also { app.screens.put(key, it) } }.filterNotNull()
        )
      }
      .flowOn(Dispatchers.Default)
  private val problem = MutableStateFlow<String?>(null)
  val query = MutableStateFlow("")
  val kindFilter = MutableStateFlow<String?>(null)

  val state: StateFlow<SearchUiState> =
    combine(index, query, kindFilter, problem) { idx, q, kind, p ->
        val parsed = Search.parse(q)
        val completions =
          Search.completing(q)?.let { (prefix, typed) ->
            val kind = if (prefix == "on:") "Node" else "Namespace"
            idx.orEmpty().filter { it.kind == kind && it.name.startsWith(typed) }.map { prefix + it.name }.sorted().take(30)
          }.orEmpty()
        val all = if (idx == null || parsed.isEmpty) emptyList() else Search.search(idx, parsed, limit = 200)
        SearchUiState(
          cluster = app.clusters.selected.value?.context,
          indexing = idx == null,
          indexed = idx?.size ?: 0,
          query = q,
          kindFilter = kind,
          kindCounts = all.groupingBy { it.obj.kind }.eachCount().toList().sortedByDescending { it.second },
          hits = all.filter { kind == null || it.obj.kind == kind }.take(50),
          completions = completions,
          problem = p,
        )
      }
      // Matching runs off the main thread; a newer keystroke drops the stale result.
      .flowOn(Dispatchers.Default)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

  /** Pods with their machine and problem, and workloads marked failing through their pods. */
  private fun withProblems(pods: List<KubePod>, others: List<IndexedObject>): List<IndexedObject> {
    val troubles = pods.mapNotNull { p -> (p.problem ?: if (p.isUnschedulable) "Unschedulable" else null)?.let { p to it } }
    val byWorkload = troubles.groupBy({ it.first.workload }, { it.second })
    val workloads =
      others.map { o ->
        val reasons = o.namespace?.let { byWorkload[WorkloadRef(o.kind, it, o.name)] }
        if (reasons == null) o else o.copy(problem = "${reasons.size} pod${if (reasons.size > 1) "s" else ""} ${reasons.first()}")
      }
    val problems = troubles.associate { it.first.metadata.uid to it.second }
    return pods.map { p ->
      IndexedObject("Pod", p.metadata.namespace, p.metadata.name, p.metadata.labels, p.spec.nodeName, problems[p.metadata.uid])
    } + workloads
  }

  init {
    viewModelScope.launch {
      try {
        val client = app.currentKube()?.second ?: throw IllegalStateException("No cluster selected")
        val failures = mutableListOf<String>()
        val all =
          coroutineScope {
            ResourceTypes.searchable
              .filter { it.kind != "Pod" }
              .map { type -> async { runCatching { client.listMetadata(type) }.getOrElse { failures += type.kind; emptyList() } } }
              .awaitAll()
              .flatten()
          }
        // Kinds the cluster does not serve (no Gateway API, say) fail quietly; only report all-failed.
        if (failures.size == ResourceTypes.searchable.size - 1) problem.value = "The cluster refused every list"
        others.value = all
      } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        others.value = emptyList()
        problem.value = e.message
      }
    }
  }
}
