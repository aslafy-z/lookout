package casa.nerds.lookout.ui.search

import casa.nerds.lookout.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.kube.SearchQuery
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
  /** The kind the query names, which the kind chips show selected. */
  val kindFilter: String? = null,
  val kindCounts: List<Pair<String, Int>> = emptyList(),
  val hits: List<SearchHit> = emptyList(),
  /** Matches past [hits], shown on request. */
  val more: Int = 0,
  /** How [hits] are grouped under headers while browsing; null for a ranked list. */
  val groupBy: Grouping? = null,
  val completions: List<String> = emptyList(),
  /** Every indexed kind and every namespace, most objects first, for browsing with an empty query. */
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
internal class CustomList(val kind: ApiKind, val objects: List<IndexedObject>?, val error: String?)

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
        if (data == null) return@flatMapLatest flowOf(emptyList<IndexedObject>() to app.getString(R.string.error_no_cluster))
        // A list that failed before it ever answered counts as empty, so the other still searches.
        val pods = data.pods.state.map { it.value ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        val others = data.metadata.state.map { it.value?.objects ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        val problem = combine(data.pods.state, data.metadata.state) { p, m -> m.error ?: p.error }.distinctUntilChanged()
        // Node addresses come with the shared node list, so an IP finds its machine.
        val nodeAddresses = data.nodes.state.map { l -> l.value?.associate { n -> n.metadata.name to n.status.addresses.map { it.address } }.orEmpty() }.distinctUntilChanged()
        // Helm releases are no API kind: they join the index from their own list while Helm is found and on.
        val helmOn = combine(app.integrations.found, app.integrations.disabled) { found, disabled -> found.orEmpty().any { it.kind == IntegrationKind.HELM && it.id !in disabled && !it.unread } }.distinctUntilChanged()
        val releases =
          helmOn.flatMapLatest { on -> if (!on) flowOf(emptyList()) else data.helmReleases.state.map { it.value }.distinctUntilChanged { a, b -> a === b }.map { Helm.indexed(it?.releases.orEmpty()) } }
        val objects =
          combine(pods, others, nodeAddresses, releases) { p, o, addr, helm ->
            if (p == null || o == null) null else Search.index(p, o + helm, addr)
          }
        combine(objects, problem) { o, e -> o to e }
      }
      .flowOn(Dispatchers.Default)

  val query = MutableStateFlow("")

  private val catalog: Flow<ApiCatalog?> = clusterData.flatMapLatest { it?.catalog?.state?.map { l -> l.value } ?: flowOf(null) }.distinctUntilChanged { a, b -> a === b }

  /** Objects of a custom kind are not indexed: they are read when a query names their kind, in `kind:` or as its one word. */
  private val custom: Flow<CustomList?> =
    combine(clusterData, catalog, query.map { Search.parse(it).let { q -> q.kind ?: kindWord(q) } }.distinctUntilChanged()) { data, cat, word -> Triple(data, cat, word) }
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
    combine(index, query, shown, extras) { (idx, p), q, (shownFor, count), (cat, customList, talos) ->
        searchUiState(app.clusters.selected.value?.context, idx, p, q, if (shownFor == q) count else PAGE, cat, customList, talos)
      }
      // Matching runs off the main thread; a newer keystroke drops the stale result.
      .flowOn(Dispatchers.Default)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

  private companion object {
    const val PAGE = 50
  }
}

/** The one word of a query with nothing else in it but filters, which may name a kind. */
private fun kindWord(q: SearchQuery): String? = q.text.trim().takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }

/** Kinds listed while typing `kind:`; a cluster can serve hundreds. */
private const val KIND_CHOICES = 100

/** Kind completions in the bar above the keyboard. */
private const val BAR = 8

/**
 * What the screen shows for [q] typed over the index [idx] (null while it is read): the matches
 * up to [limit], the completions of an unfinished `ns:`, `on:` or `kind:`, and what browsing
 * offers while nothing is typed.
 */
internal fun searchUiState(cluster: String?, idx: List<IndexedObject>?, p: String?, q: String, limit: Int, cat: ApiCatalog?, customList: CustomList?, talos: Boolean): SearchUiState {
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
  // A typed word that names a custom kind lists that kind's objects first, then the name matches.
  val named = customList?.takeIf { parsed.kind == null && it.kind == kindWord(parsed)?.let { w -> cat?.resolve(w) } }?.objects?.let { o -> Search.search(o, parsed.copy(text = "", kind = customList.kind.kind)) }.orEmpty()
  // So does a word that names the Helm releases, which are in the index.
  val releases = if (parsed.kind == null && kindWord(parsed)?.let(Search::kindFor) == Helm.KIND) Search.search(idx.orEmpty(), parsed.copy(text = "", kind = Helm.KIND)) else emptyList()
  val first = named + releases
  val listed = first.mapTo(HashSet()) { it.obj }
  val all = first + (if (source == null || asked.isEmpty) emptyList() else Search.search(source, asked)).filter { it.obj !in listed }
  // The kind chips count the query without its kind, so the others stay there to switch to.
  val broad = parsed.copy(kind = null)
  val counted = if (own != null || parsed.kind == null) all else if (idx == null || broad.isEmpty) emptyList() else Search.search(idx, broad)
  val blank = q.isBlank() && idx != null
  return SearchUiState(
    cluster = cluster,
    indexing = source == null && own?.error == null,
    indexed = idx?.size ?: 0,
    query = q,
    kindFilter = asked.kind,
    kindCounts = counted.groupingBy { it.obj.kind }.eachCount().toList().sortedByDescending { it.second },
    hits = all.take(limit),
    more = (all.size - limit).coerceAtLeast(0),
    groupBy =
      when {
        parsed.text.isNotEmpty() -> null
        parsed.kind != null && parsed.namespace == null -> Grouping.NAMESPACE
        parsed.namespace != null && parsed.kind == null -> Grouping.KIND
        else -> null
      },
    completions = completions,
    kinds = if (blank) idx.orEmpty().groupingBy { it.kind }.eachCount().toList().sortedByDescending { it.second } else emptyList(),
    namespaces = if (blank) idx.orEmpty().mapNotNull { it.namespace }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second } else emptyList(),
    otherKinds = if (blank) cat?.kinds?.count { !it.builtIn } ?: 0 else 0,
    talos = talos,
    kindChoices = kindChoices,
    problem = own?.error ?: p,
  )
}
