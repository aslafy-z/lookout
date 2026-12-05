package casa.nerds.lookout.ui.events

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EventFilters(val warningsOnly: Boolean = true, val foldRepeats: Boolean = true)

sealed interface EventsUiState {
  data object NoCluster : EventsUiState

  data class Loading(val cluster: String) : EventsUiState

  data class Live(
    val cluster: String,
    val rows: List<EventRow>,
    val total: Int,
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
          combine(app.data(cluster).events.state, filters) { feed, f ->
            val events = feed.events
            when {
              events == null && feed.problem != null -> EventsUiState.Failed(cluster.context, feed.problem)
              events == null -> EventsUiState.Loading(cluster.context)
              else ->
                EventsUiState.Live(
                  cluster = cluster.context,
                  rows = EventFold.rows(events, f.warningsOnly, f.foldRepeats),
                  total = events.size,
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
}
