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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

/** Indexes object names of the selected cluster once, then searches them as the user types. */
class SearchViewModel(private val app: LookoutApplication) : ViewModel() {

  private val index = MutableStateFlow<List<IndexedObject>?>(null)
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
        val (cluster, client) = app.currentKube() ?: throw IllegalStateException("No cluster selected")
        // The index of this cluster from an earlier visit answers at once; a fresh one replaces it.
        val cacheKey = "${cluster.key}|search-index"
        app.screens.get<List<IndexedObject>>(cacheKey)?.let { index.value = it.first }
        val failures = mutableListOf<String>()
        val fresh = coroutineScope {
          // Pods as table lines, which carry their machine and problem; the rest as metadata only.
          val pods = async { runCatching { client.podSummaries().map { it.asPod() } }.getOrElse { failures += "Pod"; emptyList() } }
          val others =
            ResourceTypes.searchable
              .filter { it.kind != "Pod" }
              .map { type -> async { runCatching { client.listMetadata(type) }.getOrElse { failures += type.kind; emptyList() } } }
          withProblems(pods.await(), others.awaitAll().flatten())
        }
        // Kinds the cluster does not serve (no Gateway API, say) fail quietly; only report all-failed.
        if (failures.size == ResourceTypes.searchable.size) {
          problem.value = "The cluster refused every list"
          if (index.value == null) index.value = emptyList()
        } else {
          index.value = fresh
          app.screens.put(cacheKey, fresh)
        }
      } catch (e: Exception) {
        if (index.value == null) index.value = emptyList()
        problem.value = e.message
      }
    }
  }
}
