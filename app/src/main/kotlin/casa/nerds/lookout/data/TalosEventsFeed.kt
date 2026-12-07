package casa.nerds.lookout.data

import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.MachineEvent
import casa.nerds.lookout.talos.TalosEvent
import casa.nerds.lookout.talos.grpcFailure
import casa.nerds.lookout.text.Txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch

/** What is known of the events of a cluster's Talos machines. */
data class TalosEventsState(
  /** Null until a machine answered or failed. */
  val events: List<MachineEvent>? = null,
  /** Why the stream of a machine is down, by the machine's name. */
  val problems: Map<String, Txt> = emptyMap(),
  /** How many machines run Talos, and how many of them are followed. */
  val machines: Int = 0,
  val followed: Int = 0,
)

/**
 * The events of a cluster's Talos machines: one `Events` stream per machine, open only while a
 * screen collects [state]. Each stream starts with the last [TAIL] events the machine kept; one
 * that breaks is opened again after the last event it gave, so nothing shows twice. Events are
 * batched, and the newest [KEPT] of each machine are held. The first [MAX_MACHINES] machines
 * are followed: a stream each is a request held open on the one connection to the endpoint.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TalosEventsFeed(
  scope: CoroutineScope,
  /** The Talos machines by name, each with where the Talos API reaches it. */
  private val machines: suspend () -> List<Pair<String, String>>,
  /** The events of the machine at an address, after the event of the given id when there is one. */
  private val stream: suspend (node: String, after: String?) -> Flow<TalosEvent>,
  private val batch: Long = BATCH,
) {
  // Kept across restarts of the streams, so a screen opened again shows them at once and each stream resumes.
  private val kept = HashMap<String, ArrayDeque<MachineEvent>>()

  val state: SharedFlow<TalosEventsState> =
    channelFlow {
        val all = machines()
        val followed = all.take(MAX_MACHINES)
        kept.keys.retainAll(followed.map { it.first }.toSet())
        val problems = HashMap<String, Txt>()
        var answered = kept.isNotEmpty()
        fun publish() {
          trySend(TalosEventsState(if (answered) kept.values.flatten() else null, problems.toMap(), all.size, followed.size))
        }
        publish()
        if (followed.isEmpty()) {
          answered = true
          publish()
        }
        followed.forEach { (name, node) ->
          launch {
            var backoff = FIRST_RETRY
            while (true) {
              val after = kept[name]?.lastOrNull()?.event?.id
              try {
                stream(node, after).batched(batch).collect { events ->
                  add(name, node, events)
                  problems.remove(name)
                  answered = true
                  backoff = FIRST_RETRY
                  publish()
                }
                // A stream the machine ended is opened again, after its last event.
                delay(FIRST_RETRY)
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                // The machine may no longer keep the event to resume after: its tail is asked for again.
                if (after != null) kept.remove(name)
                // One sentence a machine: its kind's, else what Talos said, in the few words of its calls.
                val failure = ReadFailure.of(e)
                problems[name] = if (failure.kind == FailureKind.OTHER && e is GrpcException) grpcFailure(e.code, e.message.orEmpty()) else failure.sentence
                answered = true
                publish()
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(MAX_RETRY)
              }
            }
          }
        }
      }
      // One thread for the map and its writers, off the main thread.
      .flowOn(Dispatchers.Default.limitedParallelism(1))
      .shareIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER), replay = 1)

  private fun add(name: String, node: String, events: List<TalosEvent>) {
    val list = kept.getOrPut(name) { ArrayDeque() }
    events.forEach { list.addLast(MachineEvent(name, node, it)) }
    while (list.size > KEPT) list.removeFirst()
  }

  companion object {
    /** How many past events each machine is asked for when its stream opens. */
    const val TAIL = 200

    /** How many events of one machine are held. */
    const val KEPT = 500

    /** How many machines are followed at once. */
    const val MAX_MACHINES = 12
    private const val STOP_AFTER = 5_000L
    private const val BATCH = 300L
    private const val FIRST_RETRY = 2_000L
    private const val MAX_RETRY = 60_000L
  }
}
