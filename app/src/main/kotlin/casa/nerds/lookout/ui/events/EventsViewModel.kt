package casa.nerds.lookout.ui.events

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.WatchEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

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
  ) : EventsUiState

  data class Failed(val cluster: String, val message: String) : EventsUiState
}

/** Lists the selected cluster's events, then keeps them current with a watch. */
@OptIn(ExperimentalCoroutinesApi::class)
class EventsViewModel(private val app: LookoutApplication) : ViewModel() {

  val filters = MutableStateFlow(EventFilters())

  private val stream =
    app.clusters.selected.flatMapLatest { cluster ->
      if (cluster == null) flowOf(Snapshot.None) else liveEvents(cluster.context) { app.kubeClient(cluster) }
    }

  val state: StateFlow<EventsUiState> =
    combine(stream, filters) { snapshot, f ->
        when (snapshot) {
          Snapshot.None -> EventsUiState.NoCluster
          is Snapshot.Loading -> EventsUiState.Loading(snapshot.cluster)
          is Snapshot.Failed -> EventsUiState.Failed(snapshot.cluster, snapshot.message)
          is Snapshot.Events ->
            EventsUiState.Live(
              cluster = snapshot.cluster,
              rows = EventFold.rows(snapshot.events, f.warningsOnly, f.foldRepeats),
              total = snapshot.events.size,
              connected = snapshot.connected,
              problem = snapshot.problem,
            )
        }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventsUiState.NoCluster)

  fun toggleWarnings() = filters.update { it.copy(warningsOnly = !it.warningsOnly) }

  fun toggleFold() = filters.update { it.copy(foldRepeats = !it.foldRepeats) }

  private sealed interface Snapshot {
    data object None : Snapshot

    data class Loading(val cluster: String) : Snapshot

    data class Failed(val cluster: String, val message: String) : Snapshot

    data class Events(
      val cluster: String,
      val events: Collection<KubeEvent>,
      val connected: Boolean,
      val problem: String?,
    ) : Snapshot
  }

  private fun liveEvents(cluster: String, connect: suspend () -> KubeClient) = channelFlow {
    send(Snapshot.Loading(cluster))
    val client =
      try {
        connect()
      } catch (e: Exception) {
        send(Snapshot.Failed(cluster, e.message ?: e::class.simpleName.orEmpty()))
        return@channelFlow
      }
    val events = LinkedHashMap<String, KubeEvent>()
    var resourceVersion: String? = null
    var backoffMs = 1_000L
    var first = true
    while (true) {
      try {
        if (resourceVersion == null) {
          val list = client.listEvents()
          events.clear()
          list.items.forEach { events[it.metadata.uid] = it }
          resourceVersion = list.metadata.resourceVersion
        }
        send(Snapshot.Events(cluster, events.values.toList(), connected = true, problem = null))
        first = false
        backoffMs = 1_000L
        client.watchEvents(resourceVersion).collect { event ->
          when (event) {
            is WatchEvent.Added -> events[event.obj.metadata.uid] = event.obj
            is WatchEvent.Modified -> events[event.obj.metadata.uid] = event.obj
            is WatchEvent.Deleted -> events.remove(event.obj.metadata.uid)
            is WatchEvent.Bookmark -> Unit
            is WatchEvent.Error -> throw KubeApiException(event.code, event.message)
          }
          resourceVersion =
            when (event) {
              is WatchEvent.Added -> event.obj.metadata.resourceVersion
              is WatchEvent.Modified -> event.obj.metadata.resourceVersion
              is WatchEvent.Deleted -> event.obj.metadata.resourceVersion
              is WatchEvent.Bookmark -> event.resourceVersion
              is WatchEvent.Error -> null
            } ?: resourceVersion
          send(Snapshot.Events(cluster, events.values.toList(), connected = true, problem = null))
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        val message = e.message ?: e::class.simpleName.orEmpty()
        if (first) send(Snapshot.Failed(cluster, message))
        else send(Snapshot.Events(cluster, events.values.toList(), connected = false, problem = message))
        if (e is KubeApiException && e.code == 410) resourceVersion = null
        delay(backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
      }
    }
  }
}
