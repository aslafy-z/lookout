package casa.nerds.lookout.ui.events

import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.ui.components.pageScope
import androidx.compose.runtime.saveable.listSaver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.TalosEventsState
import casa.nerds.lookout.kube.EventBursts
import casa.nerds.lookout.kube.EventChips
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventIndex
import casa.nerds.lookout.kube.EventLine
import casa.nerds.lookout.kube.EventQuery
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.talos.TalosEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [talos] merges the events of the Talos machines into the list, where a talosconfig is paired. */
data class EventFilters(val warningsOnly: Boolean = true, val foldRepeats: Boolean = true, val query: EventQuery = EventQuery(), val talos: Boolean = true) {
  companion object {
    /** Keeps the filters with the screen's state, which outlives the process and with it the view model. */
    val Saver =
      listSaver<EventFilters, Any>(
        save = { listOf(it.warningsOnly, it.foldRepeats, it.talos, it.query.text, ArrayList(it.query.namespaces), ArrayList(it.query.kinds), ArrayList(it.query.reasons)) },
        restore = {
          fun set(at: Int) = (it[at] as List<*>).filterIsInstance<String>().toSet()
          EventFilters(it[0] as Boolean, it[1] as Boolean, EventQuery(set(4), set(5), set(6), it[3] as String), it[2] as Boolean)
        },
      )
  }
}

/** The three kinds of chips the list is narrowed by. */
enum class EventFacet {
  NAMESPACE,
  KIND,
  REASON,
}

sealed interface EventsUiState {
  data object NoCluster : EventsUiState

  data class Loading(val cluster: String) : EventsUiState

  data class Live(
    val cluster: String,
    /** The key of the cluster [rows] are of: for a moment after a switch, the one before. */
    val key: String,
    val rows: List<EventRow>,
    /** [rows] as the list shows them: what is said of many objects at once is one line. */
    val lines: List<EventLine>,
    /** Events the cluster holds, whatever the filters. */
    val total: Int,
    /** Rows before the chips and the text narrow them. */
    val unfiltered: Int,
    /** The chips the rows offer, from before the chips and the text narrow them. */
    val chips: EventChips,
    /** The chips and the text [rows] were narrowed by. */
    val query: EventQuery,
    val connected: Boolean,
    val problem: ReadFailure?,
    /** Since when the rows are not followed because of [problem] (epoch milliseconds). */
    val problemSince: Long? = null,
    /** Shown from the last visit while the list is read again. */
    val stale: Boolean = false,
    /** When the events shown were read, while they are [stale] (epoch milliseconds). */
    val asOf: Long? = null,
    /** A talosconfig is paired: the events of the Talos machines can be merged in. */
    val talosPaired: Boolean = false,
    /** What is known of the Talos events while they are merged in; null otherwise. */
    val talos: TalosEventsState? = null,
  ) : EventsUiState

  data class Failed(val cluster: String, val problem: ReadFailure, val key: String) : EventsUiState
}

/** The selected cluster's events from the shared feed, folded and filtered off the main thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class EventsViewModel(private val app: LookoutApplication, page: PageReads?, kept: EventFilters = EventFilters()) : ViewModel(pageScope(page)) {

  val filters = MutableStateFlow(kept)

  /** The events stay on screen while the list is read again. */
  fun refresh() {
    val cluster = app.clusters.selected.value ?: return
    viewModelScope.launch { app.data(cluster).events.refresh(Priority.USER) }
  }

  val state: StateFlow<EventsUiState> =
    app.clusters.selected
      .flatMapLatest { cluster ->
        if (cluster == null) flowOf(EventsUiState.NoCluster)
        else
          // Folding runs when the events or its two toggles change; a chip or a keystroke only narrows the folded rows.
          combine(app.data(cluster).events.state, talosEvents(app.data(cluster)), filters.map { it.warningsOnly to it.foldRepeats }.distinctUntilChanged()) { feed, talos, (warningsOnly, foldRepeats) ->
              val machines = talos.second?.events.orEmpty()
              val rows = feed.events?.let { EventFold.rows(it, warningsOnly, foldRepeats) }
              // One list of both, newest first.
              val merged = rows?.let { if (machines.isEmpty()) it else (it + TalosEvents.rows(machines, warningsOnly, foldRepeats)).sortedWith(compareByDescending<EventRow> { r -> r.lastSeen }.thenBy { r -> r.key }) }
              Triple(feed, talos, merged?.let(::EventIndex))
            }
            .combine(filters.map { it.query to it.foldRepeats }.distinctUntilChanged()) { (feed, talos, index), (query, foldRepeats) ->
              val events = feed.events
              when {
                events == null || index == null ->
                  if (feed.problem != null) EventsUiState.Failed(app.clusters.nameOf(cluster), feed.problem, cluster.key) else EventsUiState.Loading(app.clusters.nameOf(cluster))
                else -> {
                  val rows = index.filter(query)
                  EventsUiState.Live(
                    cluster = app.clusters.nameOf(cluster),
                    key = cluster.key,
                    rows = rows,
                    lines = EventBursts.lines(rows, foldRepeats),
                    total = events.size + (talos.second?.events?.size ?: 0),
                    unfiltered = index.rows.size,
                    chips = index.chips,
                    query = query,
                    connected = feed.connected,
                    problem = feed.problem,
                    problemSince = feed.since,
                    stale = feed.stale,
                    asOf = feed.asOf.takeIf { feed.stale },
                    talosPaired = talos.first,
                    talos = talos.second,
                  )
                }
              }
            }
      }
      .flowOn(Dispatchers.Default)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventsUiState.NoCluster)

  /**
   * Whether a talosconfig is paired with the cluster, and the events of its Talos machines while
   * the chip asks for them. The streams run only while this is collected: while the tab shows.
   */
  private fun talosEvents(data: ClusterData): Flow<Pair<Boolean, TalosEventsState?>> =
    data.talosPaired
      .flatMapLatest { paired ->
        if (!paired) flowOf<Pair<Boolean, TalosEventsState?>>(false to null)
        else
          filters.map { it.talos }.distinctUntilChanged().flatMapLatest { on ->
            val off: Pair<Boolean, TalosEventsState?> = true to null
            // The Kubernetes events do not wait for the first answer of the machines.
            if (on) data.talosEvents.state.map<TalosEventsState, Pair<Boolean, TalosEventsState?>> { true to it }.onStart { emit(off) } else flowOf(off)
          }
      }

  fun toggleTalos() = filters.update { it.copy(talos = !it.talos) }

  fun toggleWarnings() = filters.update { it.copy(warningsOnly = !it.warningsOnly) }

  fun toggleFold() = filters.update { it.copy(foldRepeats = !it.foldRepeats) }

  /** Adds [value] to the chosen ones of [facet], or takes it off. */
  fun toggle(facet: EventFacet, value: String) =
    filters.update { f ->
      fun Set<String>.flip() = if (value in this) this - value else this + value
      val q = f.query
      f.copy(
        query =
          when (facet) {
            EventFacet.NAMESPACE -> q.copy(namespaces = q.namespaces.flip())
            EventFacet.KIND -> q.copy(kinds = q.kinds.flip())
            EventFacet.REASON -> q.copy(reasons = q.reasons.flip())
          }
      )
    }

  fun setText(text: String) = filters.update { it.copy(query = it.query.copy(text = text)) }

  /** Takes off the chips and the text; the two toggles stay. */
  fun clearQuery() = filters.update { it.copy(query = EventQuery()) }
}
