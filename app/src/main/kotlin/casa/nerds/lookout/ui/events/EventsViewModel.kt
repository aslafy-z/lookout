package casa.nerds.lookout.ui.events

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.EventChips
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventIndex
import casa.nerds.lookout.kube.EventQuery
import casa.nerds.lookout.kube.EventRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EventFilters(val warningsOnly: Boolean = true, val foldRepeats: Boolean = true, val query: EventQuery = EventQuery())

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
    val rows: List<EventRow>,
    /** Events the cluster holds, whatever the filters. */
    val total: Int,
    /** Rows before the chips and the text narrow them. */
    val unfiltered: Int,
    /** The chips the rows offer, from before the chips and the text narrow them. */
    val chips: EventChips,
    /** The chips and the text [rows] were narrowed by. */
    val query: EventQuery,
    val connected: Boolean,
    val problem: String?,
    /** Shown from the last visit while the list is read again. */
    val stale: Boolean = false,
    /** When the events shown were read, while they are [stale] (epoch milliseconds). */
    val asOf: Long? = null,
  ) : EventsUiState

  data class Failed(val cluster: String, val message: String) : EventsUiState
}

/** The selected cluster's events from the shared feed, folded and filtered off the main thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class EventsViewModel(private val app: LookoutApplication) : ViewModel() {

  val filters = MutableStateFlow(EventFilters())

  private val _pulling = MutableStateFlow(false)

  /** A refresh the user pulled for is running. */
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()

  /** The events stay on screen while the list is read again. */
  fun refresh() {
    val cluster = app.clusters.selected.value ?: return
    _pulling.value = true
    viewModelScope.launch {
      try {
        app.data(cluster).events.refresh(Priority.USER)
      } finally {
        _pulling.value = false
      }
    }
  }

  val state: StateFlow<EventsUiState> =
    app.clusters.selected
      .flatMapLatest { cluster ->
        if (cluster == null) flowOf(EventsUiState.NoCluster)
        else
          // Folding runs when the events or its two toggles change; a chip or a keystroke only narrows the folded rows.
          combine(app.data(cluster).events.state, filters.map { it.warningsOnly to it.foldRepeats }.distinctUntilChanged()) { feed, (warningsOnly, foldRepeats) ->
              feed to feed.events?.let { EventIndex(EventFold.rows(it, warningsOnly, foldRepeats)) }
            }
            .combine(filters.map { it.query }.distinctUntilChanged()) { (feed, index), query ->
              val events = feed.events
              when {
                events == null || index == null ->
                  if (feed.problem != null) EventsUiState.Failed(cluster.context, feed.problem) else EventsUiState.Loading(cluster.context)
                else ->
                  EventsUiState.Live(
                    cluster = cluster.context,
                    rows = index.filter(query),
                    total = events.size,
                    unfiltered = index.rows.size,
                    chips = index.chips,
                    query = query,
                    connected = feed.connected,
                    problem = feed.problem,
                    stale = feed.stale,
                    asOf = feed.asOf.takeIf { feed.stale },
                  )
              }
            }
      }
      .flowOn(Dispatchers.Default)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventsUiState.NoCluster)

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
