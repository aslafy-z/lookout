package casa.nerds.lookout.ui.search

import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.Carried
import casa.nerds.lookout.kube.Carrier
import casa.nerds.lookout.kube.Carriers
import casa.nerds.lookout.ui.components.pageScope
import casa.nerds.lookout.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.kube.LabelCompletion
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.data.refused
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.toNotice
import java.time.Instant
import kotlinx.coroutines.launch
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.NodePools
import casa.nerds.lookout.kube.PoolSubject
import casa.nerds.lookout.kube.ReplicaCount
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.WorkloadWarning
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.kube.SearchQuery
import casa.nerds.lookout.kube.Typos
import casa.nerds.lookout.talos.TalosCatalog
import casa.nerds.lookout.store.Uses
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.talos.TalosType
import casa.nerds.lookout.text.txt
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
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

data class SearchUiState(
  val cluster: String? = null,
  /** The key of the cluster the index is of: for a moment after a switch, the one before. */
  val key: String? = null,
  val indexing: Boolean = true,
  val indexed: Int = 0,
  val query: String = "",
  /** The kind the query names, which the kind chips show selected. */
  val kindFilter: String? = null,
  val kindCounts: List<Pair<String, Int>> = emptyList(),
  val hits: List<SearchHit> = emptyList(),
  /** The word nothing is named by, while [hits] are names near it; null when they hold what was typed. */
  val closeTo: String? = null,
  /** Matches past [hits], shown on request. */
  val more: Int = 0,
  /** Whether the query names the namespace of [hits]: their rows do not say it again. */
  val inNamespace: Boolean = false,
  val completions: List<String> = emptyList(),
  /** The label keys the word being typed may start, as `key=`. */
  val labelKeys: List<String> = emptyList(),
  /** Every indexed kind and every namespace, most objects first, for browsing with an empty query. */
  val kinds: List<Pair<String, Int>> = emptyList(),
  /** How many objects of a kind of [kinds] have a problem, for the kinds with some. */
  val failing: Map<String, Int> = emptyMap(),
  val namespaces: List<Pair<String, Int>> = emptyList(),
  /** The word that names a kind of [kinds] where its own name is another group's kind in this cluster. */
  val kindWords: Map<String, String> = emptyMap(),
  /** How many kinds beyond the indexed ones the cluster serves (CRDs, mostly). */
  val otherKinds: Int = 0,
  /** Whether a talosconfig is paired: Search then finds the Talos resource types too. */
  val talos: Boolean = false,
  /** Whether a node of the cluster has a pool: `pool:` is then among the filters offered. */
  val pools: Boolean = false,
  /** The kind of the API server the query's one word names, listed before the objects; null while the query keeps to one kind already. */
  val kindNamed: KindHit? = null,
  /** The Talos type the query names, listed before the objects. */
  val talosNamed: TalosTypeHit? = null,
  /** The Talos types the query could name, listed after [talosNamed]. */
  val talosTypes: List<TalosTypeHit> = emptyList(),
  /** Types past [talosTypes], which `is:talos` with [typeWord] lists. */
  val talosMore: Int = 0,
  /** The word of the query that may name a type, marked in the names that hold it. */
  val typeWord: String = "",
  /** Whether the query is an `is:talos` one, which lists types only. */
  val talosScope: Boolean = false,
  /** Words after the type of an `is:talos` query, handed to the view of a type as its value filter. */
  val talosFilter: String = "",
  /** While `kind:` is being typed: the kinds that match, to pick one. */
  val kindChoices: List<KindChoice> = emptyList(),
  /** The namespaces, machines or pools to pick from while `ns:`, `on:` or `pool:` is typed ([ValueChoices]). */
  val valueChoices: List<ValueChoice> = emptyList(),
  /** The filter the cursor was put in, whose other values the page lists. */
  val touched: TouchedFilter? = null,
  /** The filters that leave nothing of a query that finds nothing, to change or to take out ([TouchedFilter.emptying]). */
  val emptied: List<TouchedFilter> = emptyList(),
  /** What `of:` or `uses:` names when the cluster has no such object, as the query wrote it. */
  val notFound: String? = null,
  /** The kinds the query covers that the credentials may not list, so they were not searched. */
  val notSearched: List<String> = emptyList(),
  /** The kinds the query covers whose read failed (a timeout, a 5xx), so they were not searched this time. */
  val notRead: List<String> = emptyList(),
  /** How many pods may run the image the query names and are not read yet. */
  val podsUnread: Int = 0,
  /** Before a word is typed: nothing was found, and some kinds were refused. The cluster may hold what the credentials may not read. */
  val limited: Boolean = false,
  /** The query's `kind:`, `of:` or `uses:` names one of [notSearched] or [notRead]: that, not "No objects match.", is why nothing is listed. */
  val kindNotSearched: Boolean = false,
  /** Why a read the results need failed, in one plain sentence. */
  val problem: Txt? = null,
  /** Why the index was not read again while it holds what an earlier read gave: it stays searchable, dated by that read. */
  val stale: Notice? = null,
) {
  /** Whether [indexed] counts what the cluster holds: no object found is no count where a list was refused or failed. */
  val counted: Boolean
    get() = indexed > 0 || !limited && notRead.isEmpty() && problem == null

  /** Whether the results are of both sides, so `is:talos` and `is:kubernetes` tell them apart. */
  val mixed: Boolean
    get() = (talosNamed != null || talosTypes.isNotEmpty()) && (hits.isNotEmpty() || kindChoices.isNotEmpty())

  /** Whether the types found stand over objects, each group under its header. */
  val typesOverObjects: Boolean
    get() = hits.isNotEmpty() && (kindNamed != null || talosNamed != null || talosTypes.isNotEmpty())
}

/**
 * Why a list of the index failed ([failure]), and since when what it holds is old: [since] is
 * the time of the older of the failed lists, null when one of them holds nothing.
 */
internal data class IndexProblem(val failure: ReadFailure, val since: Long?) {
  /** The stale line over what the index holds, or null when it holds nothing to keep. */
  val stale: Notice?
    get() = since?.let { failure.toNotice().stale(Instant.ofEpochMilli(it)) }

  companion object {
    /** The problem of the index read from [pods] and [metadata]; a list the credentials may not read is none. */
    fun of(pods: Loaded<*>, metadata: Loaded<*>): IndexProblem? {
      val failed = listOfNotNull(metadata.takeIf { it.error != null }, pods.takeIf { it.error != null && !it.refused })
      val failure = failed.firstOrNull()?.error ?: return null
      return IndexProblem(failure, failed.takeIf { lists -> lists.all { it.value != null } }?.minOf { it.fetchedAt })
    }
  }
}

/** A kind to pick while typing `kind:`, and the token that selects it. */
data class KindChoice(val token: String, val kind: String, val group: String, val namespaced: Boolean)

/** A kind of the API server among the results: how many objects the query finds of it ([count], null until they are read), and the [query] that lists them. */
data class KindHit(val kind: String, val group: String, val count: Int?, val query: String)

/** A Talos resource type among the results: it opens on every machine. */
data class TalosTypeHit(val type: String, val name: String, val group: String)

/** The Talos resource types of the cluster's machines once read, or why they could not be. */
internal class TalosTypes(val catalog: TalosCatalog?, val error: Txt?)

/** A kind out of the index the query asks for, and its objects once read. */
internal class CustomList(val kind: ApiKind, val objects: List<IndexedObject>?, val error: Txt?)

/** The pods (`namespace/name`) that read what `uses:` names once read, or why they could not be. */
internal class UsesRead(val users: Set<String>?, val error: Txt?)

/** What carries the hosts or the images a query asks for, null for the ones still read, why one could not be, and how many pods are [unread] so far. */
internal class CarriedRead(val lists: Map<Carried, List<Carrier>?>, val error: Txt?, val unread: Int = 0)

/**
 * Searches the selected cluster's object names as the user types. The index is built from the
 * shared pod list and metadata index, followed only while the screen shows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(private val app: LookoutApplication, page: PageReads?) : ViewModel(pageScope(page)) {

  // The view model outlives a cluster switch on the Search tab, so everything follows the selection.
  private val clusterData: Flow<ClusterData?> =
    flow {
        app.clusters.awaitLoaded()
        emitAll(app.clusters.selected)
      }
      .map { it?.let(app::data) }
      .distinctUntilChanged()

  /** The index of a cluster, null until both lists answered once, and why a list could not be read. */
  private val index: Flow<Indexed> =
    clusterData
      .flatMapLatest { data ->
        if (data == null) return@flatMapLatest flowOf(Indexed(null, emptyList(), txt(R.string.error_no_cluster), emptyList(), emptyList()))
        // A list that failed before it ever answered counts as empty, so the other still searches.
        val pods = data.pods.state.map { it.value ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        val others = data.metadata.state.map { it.value?.objects ?: if (it.error != null) emptyList() else null }.distinctUntilChanged { a, b -> a === b }
        // A kind the credentials may not list is told as not searched, not as a failure of the search.
        val problem = combine(data.pods.state, data.metadata.state) { p, m -> IndexProblem.of(p, m) }.distinctUntilChanged()
        val refused = combine(data.pods.state, data.metadata.state) { p, m -> (m.value?.refused.orEmpty() + listOfNotNull("Pod".takeIf { p.refused })).distinct() }.distinctUntilChanged()
        val unread = data.metadata.state.map { it.value?.unread.orEmpty() }.distinctUntilChanged()
        // Node addresses come with the shared node list, so an IP finds its machine.
        val nodeAddresses = data.nodes.state.map { l -> l.value?.associate { n -> n.metadata.name to n.status.addresses.map { it.address } }.orEmpty() }.distinctUntilChanged()
        // And their pools, as Machines groups them, with the label chosen for this cluster.
        val nodePools =
          combine(data.nodes.state.map { it.value }.distinctUntilChanged { a, b -> a === b }, app.machinesViews.views.map { it[data.key]?.poolLabel }.distinctUntilChanged()) { nodes, label ->
              NodePools.of(nodes.orEmpty().map { PoolSubject(it.metadata.name, it.metadata.labels, it.metadata.annotations, it.isControlPlane) }, label).mapValues { it.value.name }
            }
            .distinctUntilChanged()
        // The objects of an integration that are no API kind join the index from its own list while it is found and on.
        val unserved =
          combine(
            IntegrationModules.all.filter { it.unserved.isNotEmpty() }.map { module ->
              combine(app.integrations.found, app.integrations.disabled) { found, disabled -> found.orEmpty().any { it.kind in module.kinds && it.id !in disabled && !it.unread } }
                .distinctUntilChanged()
                .flatMapLatest { on ->
                  if (!on) flowOf(emptyList()) else data.moduleTrouble.getValue(module.kind).state.map { it.value }.distinctUntilChanged { a, b -> a === b }.map { it?.indexed.orEmpty() }
                }
            }
          ) {
            it.toList().flatten()
          }
        // Workloads short of pods with no pod to blame, as Now lists them: read while the query asks for what is failing.
        val short =
          query.map { Search.parse(it).failing }.distinctUntilChanged().flatMapLatest { failing ->
            if (!failing) flowOf(ShortReads())
            else
              combine(
                data.shortWorkloads.state.map { it.value.orEmpty() }.distinctUntilChanged(),
                data.events.state.map { it.events }.distinctUntilChanged { a, b -> a === b }.map { EventFold.lastWorkloadWarnings(it.orEmpty()) }.onStart { emit(emptyMap()) },
              ) { counts, warnings -> ShortReads(counts, warnings) }
          }
        // As Now last read them: the Jobs that failed, and the ones over, whose failed pods are no trouble.
        val jobRuns = data.jobRuns.last.map { it.value ?: JobHistory() }.distinctUntilChanged()
        val objects =
          combine(pods, others, combine(nodeAddresses, nodePools, jobRuns) { a, p, j -> Triple(a, p, j) }, unserved, short) { p, o, (addr, pools, jobs), listed, s ->
            if (p == null || o == null) null else Search.index(p, o + listed, addr, s.replicas + jobs.counts, s.warnings, nodePools = pools, jobsOver = jobs.over, failedJobs = jobs.failed)
          }
        // What the index holds stays searchable when its read fails: dated by the stale line, not replaced by the failure.
        combine(objects, problem, refused, unread) { o, e, r, u -> Indexed(data.key, o, e?.takeIf { it.since == null }?.failure?.sentence, r, u, e?.stale) }
      }
      .flowOn(Dispatchers.Default)

  private val steps = QuerySteps()
  val query: StateFlow<String> = steps.query
  val replaced: StateFlow<List<String>> = steps.replaced

  /** The query a tap put the cursor in, and where; another query has no filter touched. */
  private val cursor = MutableStateFlow<Pair<String, Int>?>(null)

  /** The person put the cursor at [at] in the query, or left it when null. */
  fun touch(at: Int?) {
    cursor.value = at?.let { query.value to it }
  }

  fun ask(query: String) {
    touch(null)
    steps.ask(query)
  }

  fun narrow(query: String) {
    touch(null)
    steps.narrow(query)
  }

  fun back(): Boolean {
    touch(null)
    return steps.back()
  }

  private val catalog: Flow<ApiCatalog?> = clusterData.flatMapLatest { it?.catalog?.state?.map { l -> l.value } ?: flowOf(null) }.distinctUntilChanged { a, b -> a === b }

  /** Objects of a kind the index does not hold are read when a query names their kind, in `kind:` or as its one word. */
  private val custom: Flow<CustomList?> =
    combine(clusterData, catalog, query.map { Search.parse(it).let { q -> q.kind ?: kindWord(q) } }.distinctUntilChanged()) { data, cat, word -> Triple(data, cat, word) }
      .map { (data, cat, word) -> data to word?.let { cat?.resolve(it) }?.takeIf { !it.indexed } }
      .distinctUntilChanged()
      .flatMapLatest { (data, kind) ->
        val stating = kind?.let { IntegrationModules.stating(it.type.group, it.type.kind) }
        when {
          data == null || kind == null -> flowOf(null)
          // A row says in a word what is wrong with its object, from what Now reads of the integration.
          stating != null ->
            combine(data.objectsOf(kind).state, data.moduleTrouble.getValue(stating.kind).state.map { it.value?.states.orEmpty() }.distinctUntilChanged()) { l, states ->
              CustomList(kind, l.value?.map { o -> states[o.name]?.let { o.copy(problem = Words.say(it)) } ?: o }, l.error?.sentence)
            }
          else -> data.objectsOf(kind).state.map { CustomList(kind, it.value, it.error?.sentence) }
        }
      }
      .flowOn(Dispatchers.Default)

  /**
   * The pods of a `uses:` query are read from the pod specs of the namespaces it names, which the
   * index does not hold, while the query shows.
   */
  private val uses: Flow<UsesRead?> =
    clusterData
      .flatMapLatest { data ->
        if (data == null) return@flatMapLatest flowOf(null)
        // The namespaces come from the objects `uses:` names, which are in the metadata index.
        val objects = data.metadata.state.map { it.value?.objects }.distinctUntilChanged { a, b -> a === b }
        combine(objects, query.map { Search.parse(it) }.distinctUntilChanged()) { o, q -> q.uses?.let { it to Search.usesNamespaces(o.orEmpty(), q) } }
          .distinctUntilChanged()
          .flatMapLatest { asked ->
            val (named, namespaces) = asked ?: return@flatMapLatest flowOf(null)
            if (namespaces.isEmpty()) flowOf(null)
            else
              combine(namespaces.map { ns -> data.podRefs(ns).state.map { ns to it } }) { reads ->
                val error = reads.firstNotNullOfOrNull { it.second.error }?.sentence
                val refs = reads.associate { (ns, l) -> ns to l.value }
                UsesRead(if (refs.values.any { it == null }) null else Search.users(refs.mapValues { it.value.orEmpty() }, named), error)
              }
          }
      }
      .flowOn(Dispatchers.Default)

  /** What takes a host or runs an image is read while the query names one: the index holds neither. */
  private val carried: Flow<CarriedRead?> =
    combine(clusterData, query.map { kindWord(Search.parse(it))?.let(Carriers::asked)?.keys.orEmpty() }.distinctUntilChanged()) { data, asked -> data to asked }
      .distinctUntilChanged()
      .flatMapLatest { (data, asked) ->
        if (data == null || asked.isEmpty()) flowOf(null)
        else
          combine(asked.map { what -> data.carriers(what).state.map { what to it } }) { reads ->
            CarriedRead(reads.associate { (what, l) -> what to l.value?.carriers }, reads.firstNotNullOfOrNull { it.second.error }?.sentence, reads.sumOf { it.second.value?.unread ?: 0 })
          }
      }
      .flowOn(Dispatchers.Default)

  private val talos: Flow<Boolean> = clusterData.flatMapLatest { it?.talosPaired ?: flowOf(false) }.distinctUntilChanged()

  /**
   * The Talos types are asked of the Talos API only while the query may name one: a word, or a
   * `kind:` being typed, or `is:talos`. Browsing and filtered searches leave the machines alone.
   */
  private val talosTypes: Flow<TalosTypes?> =
    combine(clusterData, talos, query.map { talosWord(it) != null }.distinctUntilChanged()) { data, paired, wanted -> data.takeIf { paired && wanted } }
      .distinctUntilChanged()
      .flatMapLatest { data -> data?.talosCatalog?.state?.map { TalosTypes(it.value, it.error?.sentence) } ?: flowOf(null) }

  private val extras = combine(combine(catalog, custom, talos, talosTypes, uses) { c, l, t, types, u -> Extras(c, l, t, types, u) }, carried) { x, c -> x.copy(carried = c) }

  private class ShortReads(val replicas: List<ReplicaCount> = emptyList(), val warnings: Map<WorkloadRef, WorkloadWarning> = emptyMap())

  private data class Extras(val catalog: ApiCatalog?, val custom: CustomList?, val talos: Boolean, val talosTypes: TalosTypes?, val uses: UsesRead?, val carried: CarriedRead? = null)

  /** How many matches to show, for the query they were asked for. */
  private val shown = MutableStateFlow("" to PAGE)

  fun showMore() {
    val q = query.value
    shown.value = q to ((shown.value.takeIf { it.first == q }?.second ?: PAGE) + PAGE * 2)
  }

  /** The query, and what the person used most as it was asked: an object opened from a list does not move the rows under it. */
  private val asked: Flow<Asked> = combine(query, app.clusters.selected.map { it?.key }.distinctUntilChanged(), cursor) { q, _, c -> Asked(q, app.recents.uses.value, c?.takeIf { it.first == q }?.second) }

  private data class Asked(val query: String, val used: Uses, val cursor: Int?)

  val state: StateFlow<SearchUiState> =
    combine(index, asked, shown, extras, app.clusters.names) { (key, idx, p, refused, unread, stale), (q, used, touchedAt), (shownFor, count), x, names ->
        searchUiState(app.clusters.selected.value?.let { names[it.key] ?: it.context }, idx, p, q, if (shownFor == q) count else PAGE, x.catalog, x.custom, x.talos, x.talosTypes, x.uses, refused, unread, stale, used, touchedAt, x.carried).copy(key = key)
      }
      // Matching runs off the main thread; a newer keystroke drops the stale result.
      .flowOn(Dispatchers.Default)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

  /** The index of the cluster of [key], and the kinds it lacks: those the credentials may not list, and those whose read failed. */
  private data class Indexed(val key: String?, val objects: List<IndexedObject>?, val problem: Txt?, val refused: List<String>, val unread: List<String>, val stale: Notice? = null)

  /** Reads the index again ahead of background reads: the Retry of its stale line. */
  fun retry() {
    viewModelScope.launch { app.currentData()?.let { data -> data.refresh(data.pods, data.metadata) } }
  }

  private companion object {
    const val PAGE = 50
  }
}

/** The one word of a query with nothing else in it but filters, which may name a kind. */
private fun kindWord(q: SearchQuery): String? = q.text.trim().takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }

/**
 * The word of [q] that may name a Talos resource type, null when none can: the one of an
 * `is:talos` query, a `kind:` being typed or one alone, or a single word with no filter beside it.
 */
internal fun talosWord(q: String): String? {
  val parsed = Search.parse(q)
  if (parsed.talos != null) return parsed.talos
  if (parsed.kubernetes) return null
  Search.completing(q)?.let { (prefix, typed) -> return typed.takeIf { prefix == "kind:" && it.isNotEmpty() } }
  if (parsed.namespace != null || parsed.node != null || parsed.failing || parsed.labels.isNotEmpty() || parsed.owner != null || parsed.uses != null) return null
  return if (parsed.kind != null) parsed.kind.takeIf { parsed.text.isEmpty() } else kindWord(parsed)
}

/** [this] as a result row. */
private fun TalosType.hit() = TalosTypeHit(type, name, type.substringAfter('.'))

/** What a row of the results is told by: one object is one row, though the index and a read of its kind may hold it at two moments. */
internal fun rowKey(o: IndexedObject): String = "${o.group}/${o.kind}/${o.namespace}/${o.name}"

/** Talos types listed by a search that did not ask for them. */
private const val TALOS_TYPES = 5

/** The same over objects, the type the query names included: the first objects stay in sight. */
private const val TALOS_TYPES_OVER = 3

/** The fewest letters that list the Talos types they start; fewer only name one by its alias. */
private const val TALOS_PREFIX = 3

/** Kinds listed while typing `kind:`; a cluster can serve hundreds. */
private const val KIND_CHOICES = 100

/** The kinds a pod reads, which `uses:` completes. */
private val USED_KINDS = setOf("ConfigMap", "Secret", "PersistentVolumeClaim")

/** The [names] that [typed] starts, or those near it when it starts none: a namespace typed with a mistake is still offered. */
private fun started(names: List<String>, typed: String): List<String> {
  val exact = names.filter { it.startsWith(typed, ignoreCase = true) }
  val typos = Typos(typed.lowercase())
  return exact.ifEmpty { names.filter { typos.find(it.lowercase()) != null } }.sorted().take(30)
}

/** Kind completions in the bar above the keyboard. */
private const val BAR = 8

/**
 * What the screen shows for [q] typed over the index [idx] (null while it is read): the matches
 * up to [limit], what is [used] often before its likes, the completions of an unfinished `ns:`, `on:`, `pool:`, `kind:`, `of:`, `uses:` or label, and
 * what browsing offers while nothing is typed. [uses] is the read of the pods a `uses:` names, [carried]
 * that of what takes the host or runs the image it names.
 */
internal fun searchUiState(
  cluster: String?,
  idx: List<IndexedObject>?,
  p: Txt?,
  q: String,
  limit: Int,
  cat: ApiCatalog?,
  customList: CustomList?,
  talos: Boolean,
  talosTypes: TalosTypes? = null,
  uses: UsesRead? = null,
  refused: List<String> = emptyList(),
  unread: List<String> = emptyList(),
  stale: Notice? = null,
  used: Uses = Uses.NONE,
  cursor: Int? = null,
  carried: CarriedRead? = null,
): SearchUiState {
  val parsed = Search.parse(q)
  val completing = Search.completing(q)
  val talosScope = parsed.talos != null
  val matching = completing?.takeIf { it.first == "kind:" && !talosScope }?.let { (_, typed) -> cat?.matching(typed) }.orEmpty()
  // Before a letter is typed, the kinds Browse has no row for come first: the others are a tap away there.
  val rows = if (matching.isNotEmpty() && completing?.second.isNullOrEmpty()) idx.orEmpty().mapTo(HashSet()) { it.kind } else emptySet()
  val kindChoices = matching.sortedBy { it.kind in rows }.take(KIND_CHOICES).mapNotNull { k -> cat?.let { KindChoice(it.token(k), k.kind, k.type.group, k.type.namespaced) } }
  // Names and kinds are lower case; a phone keyboard may capitalize what is typed.
  val completions =
    completing?.let { (prefix, typed) ->
      when (prefix) {
        "kind:" ->
          if (talosScope) emptyList()
          else if (cat != null && matching.isNotEmpty()) matching.take(BAR).map { prefix + cat.token(it) }
          else idx.orEmpty().map { Search.short(it.kind) }.distinct().filter { it.startsWith(typed, ignoreCase = true) }.sorted().map { prefix + it }
        "talos:" -> emptyList()
        "pool:" -> started(idx.orEmpty().mapNotNull { it.pool }.distinct(), typed).map { prefix + it }
        "of:", "uses:" -> {
          // `of:` offers what owns something; `uses:` what a pod can read.
          val owning = if (prefix == "of:") idx.orEmpty().flatMapTo(HashSet()) { it.owners } else emptySet()
          idx.orEmpty()
            .filter { o -> if (prefix == "of:") o.uid in owning else o.kind in USED_KINDS }
            .map(Search::token)
            .filter { it.startsWith(typed, ignoreCase = true) || it.substringAfter('/').startsWith(typed, ignoreCase = true) }
            .distinct()
            .sorted()
            .take(30)
            .map { prefix + it }
        }
        else -> {
          val target = if (prefix == "on:") "Node" else "Namespace"
          started(idx.orEmpty().filter { it.kind == target }.map { it.name }, typed).map { prefix + it }
        }
      }
    }.orEmpty()
  // A kind out of the index searches its own objects, read on demand; everything else, the index.
  val own = customList?.takeIf { it.kind == parsed.kind?.let { w -> cat?.resolve(w) } }
  val source = if (own != null) own.objects else idx
  // Any name the cluster gives a kind of the index names it too.
  val asked = parsed.copy(kind = own?.kind?.kind ?: parsed.kind?.let { w -> cat?.resolve(w)?.takeIf { it.indexed }?.kind ?: w })
  // A label completes from the objects the rest of the query keeps. ReplicaSets, which Search does not list, repeat those of their pods.
  val typing = typedWord(q)
  val labelled =
    if (completing != null || talosScope || typing.isEmpty() || source == null) emptyList()
    else {
      // Read with a label in place of the word being typed, so a kind word before it still names the kind.
      val rest = Search.parse(q.dropLast(typing.length) + "x=").let { r -> r.copy(kind = r.kind?.let { asked.kind }, labels = r.labels - "x") }
      if (rest.isEmpty) source.filter { it.kind != "ReplicaSet" } else Search.search(source, rest, uses?.users).map { it.obj }
    }
  val labelValues = if (LabelCompletion.hasKey(typing)) LabelCompletion.values(typing, labelled) else emptyList()
  val labelKeys = LabelCompletion.keys(typing, labelled, source.orEmpty(), parsed.labels.keys)
  // The page lists the values of the filter being typed, with what the rest of the query finds in each.
  val valueChoices =
    if (completing == null || talosScope || idx == null) emptyList()
    else {
      val rest = Search.parse(q.dropLast(typing.length)).let { r -> r.copy(kind = r.kind?.let { asked.kind }) }
      ValueChoices.of(completing.first, completing.second, idx, if (rest.isEmpty) idx.filter { it.kind != "ReplicaSet" } else Search.search(source.orEmpty(), rest, uses?.users).map { it.obj }) { name ->
        when (completing.first) {
          "ns:" -> used.ofNamespace(name)
          "on:" -> used.of("Node", null, name)
          else -> 0.0
        }
      }
    }
  val kept: (SearchQuery) -> List<IndexedObject> = { query ->
    // Without its kind, the query is again one of the index.
    val kind = query.kind?.let { asked.kind }
    if (query.isEmpty) idx.orEmpty().filter { it.kind != "ReplicaSet" } else Search.search(if (kind != null) source.orEmpty() else idx.orEmpty(), query.copy(kind = kind), uses?.users).map { it.obj }
  }
  val touched = idx?.let { TouchedFilter.of(q, cursor, it, { filter, name -> if (filter == "ns:") used.ofNamespace(name) else if (filter == "on:") used.of("Node", null, name) else 0.0 }, kept) }
  // A typed word that names a custom kind lists that kind's objects first, then the name matches.
  val named = customList?.takeIf { parsed.kind == null && it.kind == kindWord(parsed)?.let { w -> cat?.resolve(w) } }?.objects?.let { o -> Search.search(o, parsed.copy(text = "", kind = customList.kind.kind)) }.orEmpty()
  // So does a word that names a kind the API server does not serve, whose objects are in the index.
  val unserved = kindWord(parsed)?.takeIf { parsed.kind == null }?.let(Search::kindFor)?.takeIf(IntegrationModules::unserved)
  // A host or an image is in no name: what takes the one or runs the other comes first, as the index has it.
  val alone = kindWord(parsed).takeIf { !talosScope }.orEmpty()
  val carries = Carriers.asked(alone)
  val carriers =
    if (alone.isEmpty()) emptyList()
    else {
      val found = Carriers.local(alone, idx.orEmpty()) + carries.flatMap { (what, asking) -> Carriers.find(carried?.lists?.get(what).orEmpty(), what, asking) }
      val held = if (found.isEmpty()) emptyMap() else idx.orEmpty().associateBy(::rowKey)
      found.map { hit -> held[rowKey(hit.obj)]?.let { hit.copy(obj = it) } ?: hit }.filter { Search.search(listOf(it.obj), asked.copy(text = "")).isNotEmpty() }
    }
  val readingCarried = carried?.error == null && carries.keys.any { carried?.lists?.get(it) == null }
  val first = carriers + named + unserved?.let { Search.search(idx.orEmpty(), parsed.copy(text = "", kind = it)) }.orEmpty()
  val often: (IndexedObject) -> Double = { used.of(it.kind, it.namespace, it.name) }
  val listed = first.mapTo(HashSet()) { rowKey(it.obj) }
  val ofKind = if (talosScope) emptyList() else first + (if (source == null || asked.isEmpty) emptyList() else Search.search(source, asked, uses?.users, often)).filter { rowKey(it.obj) !in listed && !(it.close && carriers.isNotEmpty()) }
  // A bare word that names a kind may be a part of a name (`node exporter`): what holds every word follows.
  val byWords = parsed.words?.let { w -> ofKind.mapTo(HashSet()) { rowKey(it.obj) }.let { shown -> Search.search(idx.orEmpty(), parsed.copy(text = w, kind = null), uses?.users, often).filter { rowKey(it.obj) !in shown } } }.orEmpty()
  val all = ofKind + byWords
  // The kind chips count the query without its kind, so the others stay there to switch to.
  val broad = parsed.copy(kind = null)
  val counted = if (own != null || parsed.kind == null || byWords.isNotEmpty()) all else if (idx == null || broad.isEmpty) emptyList() else Search.search(idx, broad, uses?.users)
  // `of:` or `uses:` naming a kind the credentials may not list cannot tell its object is absent: that kind was not searched.
  val skipped = refused + unread
  val refersUnlisted = listOfNotNull(parsed.owner, parsed.uses).flatMap { n -> if (n.kind == null) skipped else skipped.filter { it == n.kind } }.distinct().sorted()
  val notFound = if (completing == null && refersUnlisted.isEmpty()) idx?.let { Search.missing(it, parsed) } else null
  val readingUsers = parsed.uses != null && notFound == null && uses?.users == null && uses?.error == null
  val blank = q.isBlank() && idx != null
  // Worked out only when nothing is found, so a search that finds something costs nothing more.
  val lacking = all.isEmpty() && !talosScope && source != null && notFound == null && !readingUsers && !readingCarried && touched == null && valueChoices.isEmpty() && kindChoices.isEmpty()
  val emptied = if (lacking && idx != null) TouchedFilter.emptying(q, idx, kept) else emptyList()
  // The kind one word names. With a `kind:`, the list is of that kind alone and has no row for it.
  val kindNamed =
    kindWord(parsed)?.takeIf { !talosScope && completing == null && parsed.kind == null }?.let { w ->
      cat?.resolve(w)?.let { k ->
        val count = if (k.indexed) idx?.let { Search.search(it, parsed.copy(text = "", kind = k.kind)).size } else named.size.takeIf { customList?.kind == k && customList.objects != null }
        val rest = q.trim().split(' ').filter { it.isNotEmpty() && !it.equals(w, ignoreCase = true) }
        KindHit(k.kind, k.type.group, count, (rest + "kind:${cat.token(k)}").joinToString(" ", postfix = " "))
      }
    }
  // Talos types: the one the word names goes first, then the ones it starts.
  val word = talosWord(q).takeIf { talos }
  val types = talosTypes?.catalog?.takeIf { word != null }
  // A `kind:` that lists objects has the Talos type of that name over them, and is not read as naming it.
  val kindOnly = !talosScope && completing == null && parsed.kind != null
  val sameName = if (kindOnly && all.isNotEmpty()) types?.resolve(word.orEmpty()) else null
  val talosNamed = if (word == null || completing?.first == "kind:" && !talosScope || (kindOnly && all.isNotEmpty())) null else types?.resolve(word)
  val wide = talosScope || word.orEmpty().length >= TALOS_PREFIX
  // Words after a named type are for its rows: the other types would only repeat them.
  val startable = if (sameName != null) listOf(sameName) else if (word == null || kindOnly || !wide || (talosNamed != null && talosScope && parsed.text.isNotEmpty())) emptyList() else types?.matching(word).orEmpty().filter { it != talosNamed }
  val talosListed = if (talosScope) startable else startable.take(if (all.isEmpty()) TALOS_TYPES else TALOS_TYPES_OVER - (if (talosNamed != null) 1 else 0))
  val typeCompletions = if (completing == null || types == null) emptyList() else (listOfNotNull(talosNamed) + startable).map { completing.first + types.token(it) }
  val reading = talos && talosTypes?.catalog == null && talosTypes?.error == null
  // Kinds the credentials may not list were not searched: all of them, or the one the query asks for.
  fun covered(kinds: List<String>) =
    when {
      talosScope || own != null || q.isBlank() -> emptyList()
      refersUnlisted.isNotEmpty() -> kinds.filter { it in refersUnlisted }.sorted()
      asked.kind != null && parsed.words == null -> kinds.filter { it == asked.kind }
      else -> kinds.sorted()
    }
  val notSearched = covered(refused)
  val nothing = blank && idx.isNullOrEmpty()
  val notRead = if (nothing) unread.sorted() else covered(unread)
  return SearchUiState(
    cluster = cluster,
    indexing = if (talosScope) reading else (source == null && own?.error == null) || readingUsers || (readingCarried && all.isEmpty()),
    indexed = idx?.size ?: 0,
    query = q,
    kindFilter = asked.kind.takeIf { byWords.isEmpty() },
    kindCounts = counted.groupingBy { it.obj.kind }.eachCount().toList().sortedByDescending { it.second },
    hits = all.take(limit),
    closeTo = parsed.text.takeIf { all.firstOrNull()?.close == true },
    more = (all.size - limit).coerceAtLeast(0),
    inNamespace = parsed.namespace != null,
    completions = if (typeCompletions.isEmpty()) completions + labelValues else (completions + typeCompletions).distinct().take(BAR),
    labelKeys = labelKeys,
    kinds = if (blank) idx.orEmpty().groupingBy { it.kind }.eachCount().toList().sortedByDescending { it.second } else emptyList(),
    failing = if (blank) idx.orEmpty().filter { it.problem != null }.groupingBy { it.kind }.eachCount() else emptyMap(),
    namespaces = if (blank) idx.orEmpty().mapNotNull { it.namespace }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second } else emptyList(),
    kindWords = if (blank && cat != null) idx.orEmpty().filter { it.group != null }.distinctBy { it.kind }.mapNotNull { o -> cat.find(o.kind, o.group)?.takeIf { it != cat.resolve(o.kind) }?.let { o.kind to cat.token(it) } }.toMap() else emptyMap(),
    otherKinds = if (blank) idx.orEmpty().mapTo(HashSet()) { it.kind to it.group }.let { shown -> cat?.kinds?.count { !it.indexed && (it.kind to it.type.group) !in shown } } ?: 0 else 0,
    talos = talos,
    pools = idx.orEmpty().any { it.pool != null },
    kindNamed = kindNamed,
    talosNamed = talosNamed?.hit(),
    talosTypes = talosListed.map { it.hit() },
    talosMore = startable.size - talosListed.size,
    typeWord = talosWord(q) ?: kindWord(parsed).orEmpty(),
    talosScope = talosScope,
    talosFilter = if (talosScope) parsed.text else "",
    kindChoices = kindChoices,
    valueChoices = valueChoices,
    touched = touched,
    emptied = emptied,
    notFound = notFound,
    notSearched = notSearched,
    notRead = notRead,
    limited = nothing && refused.isNotEmpty(),
    podsUnread = carried?.takeIf { Carried.POD_IMAGE in carries }?.unread ?: 0,
    kindNotSearched = ((asked.kind != null && parsed.words == null) || refersUnlisted.isNotEmpty()) && (notSearched + notRead).isNotEmpty(),
    problem = if (talosScope) talosTypes?.error else own?.error ?: uses?.error ?: carried?.error ?: p,
    stale = stale.takeIf { !talosScope },
  )
}
