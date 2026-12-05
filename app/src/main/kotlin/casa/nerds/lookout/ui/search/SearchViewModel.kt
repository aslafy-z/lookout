package casa.nerds.lookout.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.ui.integrations.View
import casa.nerds.lookout.ui.integrations.viewsOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class SearchUiState(
  val cluster: String? = null,
  val indexing: Boolean = true,
  val indexed: Int = 0,
  val query: String = "",
  val kindFilter: String? = null,
  val kindCounts: List<Pair<String, Int>> = emptyList(),
  val hits: List<SearchHit> = emptyList(),
  /** Matches past [hits], shown on request. */
  val more: Int = 0,
  /** How [hits] are grouped under headers while browsing; null for a ranked list. */
  val groupBy: Grouping? = null,
  val completions: List<String> = emptyList(),
  /** Every indexed kind and the namespaces holding the most objects, for browsing with an empty query. */
  val kinds: List<Pair<String, Int>> = emptyList(),
  val namespaces: List<Pair<String, Int>> = emptyList(),
  /** How many kinds beyond the indexed ones the cluster serves (CRDs, mostly). */
  val otherKinds: Int = 0,
  /** Whether a talosconfig is paired: browsing offers the Talos resources of every machine. */
  val talos: Boolean = false,
  /** While `kind:` is being typed: the kinds that match, to pick one. */
  val kindChoices: List<KindChoice> = emptyList(),
  val problem: String? = null,
)

/** A kind to pick while typing `kind:`, and the token that selects it. */
data class KindChoice(val token: String, val kind: String, val group: String, val namespaced: Boolean)

/** A custom kind the query asks for, and its objects once read. */
private class CustomList(val kind: ApiKind, val objects: List<IndexedObject>?, val error: String?)

enum class Grouping {
  NAMESPACE,
  KIND,
}

/**
 * Searches the selected cluster's object names as the user types. The index is built from the
 * shared pod list and metadata index, followed only while the screen shows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(private val app: LookoutApplication) : ViewModel() {

  // The view model outlives a cluster switch on the Search tab, so everything follows the selection.
  private val clusterData: Flow<ClusterData?> =
    flow {
        app.clusters.awaitLoaded()
        emitAll(app.clusters.selected)
      }
      .map { it?.let(app::data) }
      .distinctUntilChanged()

  /** The index, null until both lists answered once, and why a list could not be read. */
  private val index: Flow<Pair<List<IndexedObject>?, String?>> =
    clusterData
      .flatMapLatest { data ->
        if (data == null) return@flatMapLatest flowOf(emptyList<IndexedObject>() to "No cluster selected")
        // A list that failed before it ever answered counts as empty, so the other still searches.
        val pods = data.pods.state.map { it.value ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        val others = data.metadata.state.map { it.value?.objects ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        val problem = combine(data.pods.state, data.metadata.state) { p, m -> m.error ?: p.error }.distinctUntilChanged()
        // Node addresses come with the shared node list, so an IP finds its machine.
        val nodeAddresses = data.nodes.state.map { l -> l.value?.associate { n -> n.metadata.name to n.status.addresses.map { it.address } }.orEmpty() }.distinctUntilChanged()
        val objects =
          combine(pods, others, nodeAddresses) { p, o, addr ->
            if (p == null || o == null) null
            else withProblems(p.map { it.asPod() }, o.map { if (it.kind == "Node") it.copy(addresses = addr[it.name].orEmpty()) else it })
          }
        combine(objects, problem) { o, e -> o to e }
      }
      .flowOn(Dispatchers.Default)

  /** The views of the cluster in use, to browse by title: Search reads none of their lists. */
  val views: StateFlow<List<View>> =
    flow {
        app.clusters.awaitLoaded()
        emitAll(app.clusters.selected)
      }
      .flatMapLatest { cluster -> cluster?.let { viewsOf(app, it, live = false) } ?: flowOf(emptyList()) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  val query = MutableStateFlow("")
  val kindFilter = MutableStateFlow<String?>(null)

  private val catalog: Flow<ApiCatalog?> = clusterData.flatMapLatest { it?.catalog?.state?.map { l -> l.value } ?: flowOf(null) }.distinctUntilChanged { a, b -> a === b }

  /** Objects of a custom kind are not indexed: they are read when a query names their kind. */
  private val custom: Flow<CustomList?> =
    combine(clusterData, catalog, query.map { Search.parse(it).kind }.distinctUntilChanged()) { data, cat, word -> Triple(data, cat, word) }
      .map { (data, cat, word) -> data to word?.let { cat?.resolve(it) }?.takeIf { !it.builtIn } }
      .distinctUntilChanged()
      .flatMapLatest { (data, kind) ->
        if (data == null || kind == null) flowOf(null) else data.objectsOf(kind).state.map { CustomList(kind, it.value, it.error) }
      }
      .flowOn(Dispatchers.Default)

  private val talos: Flow<Boolean> = clusterData.map { it?.hasTalos() == true }.distinctUntilChanged()

  private val extras = combine(catalog, custom, talos) { c, l, t -> Triple(c, l, t) }

  /** How many matches to show, for the query they were asked for. */
  private val shown = MutableStateFlow("" to PAGE)

  fun showMore() {
    val q = query.value
    shown.value = q to ((shown.value.takeIf { it.first == q }?.second ?: PAGE) + PAGE * 2)
  }

  val state: StateFlow<SearchUiState> =
    combine(index, query, kindFilter, shown, extras) { (idx, p), q, kind, (shownFor, count), (cat, customList, talos) ->
        val parsed = Search.parse(q)
        val completing = Search.completing(q)
        val kindChoices =
          completing?.takeIf { it.first == "kind:" }?.let { (_, typed) -> cat?.matching(typed)?.take(KIND_CHOICES)?.map { KindChoice(cat.token(it), it.kind, it.type.group, it.type.namespaced) } }.orEmpty()
        val completions =
          completing?.let { (prefix, typed) ->
            when (prefix) {
              "kind:" ->
                if (kindChoices.isNotEmpty()) kindChoices.take(BAR).map { prefix + it.token }
                else idx.orEmpty().map { Search.short(it.kind) }.distinct().filter { it.startsWith(typed) }.sorted().map { prefix + it }
              else -> {
                val target = if (prefix == "on:") "Node" else "Namespace"
                idx.orEmpty().filter { it.kind == target && it.name.startsWith(typed) }.map { prefix + it.name }.sorted().take(30)
              }
            }
          }.orEmpty()
        // A custom kind searches its own objects, read on demand; everything else, the index.
        val own = customList?.takeIf { it.kind == parsed.kind?.let { w -> cat?.resolve(w) } }
        val source = if (own != null) own.objects else idx
        val asked = if (own != null) parsed.copy(kind = own.kind.kind) else parsed
        val all = if (source == null || asked.isEmpty) emptyList() else Search.search(source, asked)
        val filtered = all.filter { kind == null || it.obj.kind == kind }
        val limit = if (shownFor == q) count else PAGE
        val blank = q.isBlank() && idx != null
        SearchUiState(
          cluster = app.clusters.selected.value?.context,
          indexing = source == null && own?.error == null,
          indexed = idx?.size ?: 0,
          query = q,
          kindFilter = kind,
          kindCounts = all.groupingBy { it.obj.kind }.eachCount().toList().sortedByDescending { it.second },
          hits = filtered.take(limit),
          more = (filtered.size - limit).coerceAtLeast(0),
          groupBy =
            when {
              parsed.text.isNotEmpty() -> null
              parsed.kind != null && parsed.namespace == null -> Grouping.NAMESPACE
              parsed.namespace != null && parsed.kind == null -> Grouping.KIND
              else -> null
            },
          completions = completions,
          kinds = if (blank) idx.orEmpty().groupingBy { it.kind }.eachCount().toList().sortedByDescending { it.second } else emptyList(),
          namespaces = if (blank) idx.orEmpty().mapNotNull { it.namespace }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.take(NAMESPACES) else emptyList(),
          otherKinds = if (blank) cat?.kinds?.count { !it.builtIn } ?: 0 else 0,
          talos = talos,
          kindChoices = kindChoices,
          problem = own?.error ?: p,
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
      IndexedObject("Pod", p.metadata.namespace, p.metadata.name, p.metadata.labels, p.spec.nodeName, problems[p.metadata.uid], addresses = listOfNotNull(p.status.podIP))
    } + workloads
  }

  private companion object {
    const val PAGE = 50

    /** Kinds listed while typing `kind:`; a cluster can serve hundreds. */
    const val KIND_CHOICES = 100

    /** Kind completions in the bar above the keyboard. */
    const val BAR = 8
    const val NAMESPACES = 12
  }
}
