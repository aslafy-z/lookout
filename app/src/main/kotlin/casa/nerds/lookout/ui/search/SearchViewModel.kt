package casa.nerds.lookout.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.IndexedObject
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
        val all = if (idx == null || parsed.isEmpty) emptyList() else Search.search(idx, parsed, limit = 200)
        SearchUiState(
          cluster = app.clusters.selected.value?.context,
          indexing = idx == null,
          indexed = idx?.size ?: 0,
          query = q,
          kindFilter = kind,
          kindCounts = all.groupingBy { it.obj.kind }.eachCount().toList().sortedByDescending { it.second },
          hits = all.filter { kind == null || it.obj.kind == kind }.take(50),
          problem = p,
        )
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

  init {
    viewModelScope.launch {
      try {
        val (_, client) = app.currentKube() ?: throw IllegalStateException("No cluster selected")
        val failures = mutableListOf<String>()
        index.value = coroutineScope {
          ResourceTypes.searchable
            .map { type -> async { runCatching { client.listMetadata(type) }.getOrElse { failures += type.kind; emptyList() } } }
            .awaitAll()
            .flatten()
        }
        // Kinds the cluster does not serve (no Gateway API, say) fail quietly; only report all-failed.
        if (failures.size == ResourceTypes.searchable.size) problem.value = "The cluster refused every list"
      } catch (e: Exception) {
        index.value = emptyList()
        problem.value = e.message
      }
    }
  }
}
