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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import casa.nerds.lookout.R
import casa.nerds.lookout.text.plural

/** What is known of the events of a cluster's Talos machines. */
data class TalosEventsState(
  /** Null until a machine answered or failed. */
  val events: List<MachineEvent>? = null,
  /** Why the stream of a machine is down, by the machine's name, put in its kind. */
  val problems: Map<String, ReadFailure> = emptyMap(),
  /** How many machines run Talos, and how many of them are followed. */
  val machines: Int = 0,
  val followed: Int = 0,
)

/**
 * The events of a cluster's Talos machines: one `Events` stream per machine, open only while a
 * screen collects [state]. Each stream starts with the last [TAIL] events the machine kept; one
 * that breaks is opened again after the last event it gave, so nothing shows twice; where that
 * fails too, its tail is asked for, which takes the place of what was held once it comes. An event held already
 * is left out, whatever a stream gives again. Events are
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
        val problems = HashMap<String, ReadFailure>()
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
            val retry = StreamRetry(FIRST_RETRY, MAX_RETRY)
            var fromTail = false
            while (true) {
              val after = if (fromTail) null else kept[name]?.lastOrNull()?.event?.id
              var failed = false
              try {
                stream(node, after).batched(batch).collect { events ->
                  if (fromTail) kept.remove(name)
                  fromTail = false
                  retry.opened()
                  add(name, node, events)
                  problems.remove(name)
                  answered = true
                  publish()
                }
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                // The machine may no longer keep the event to resume after: its tail is asked for again.
                if (after != null) fromTail = true
                failed = true
                // One sentence a machine: its kind's, else what Talos said, in the few words of its calls.
                val failure = ReadFailure.of(e)
                problems[name] = if (failure.kind == FailureKind.OTHER && e is GrpcException) failure.copy(sentence = grpcFailure(e.code, e.message.orEmpty())) else failure
                answered = true
                publish()
              }
              retry.again(failed)
            }
          }
        }
      }
      // One thread for the map and its writers, off the main thread.
      .flowOn(Dispatchers.Default.limitedParallelism(1))
      .shareIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER), replay = 1)

  private fun add(name: String, node: String, events: List<TalosEvent>) {
    val list = kept.getOrPut(name) { ArrayDeque() }
    val held = list.mapTo(HashSet()) { it.event.id }
    events.forEach { if (it.id.isEmpty() || held.add(it.id)) list.addLast(MachineEvent(name, node, it)) }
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

/**
 * The followed machines whose Talos events do not come, as one partial notice of the [machines]
 * followed: one part per failure, naming the machines it holds, so an expired talosconfig is one
 * part for every machine it stops, and a role a machine refuses is gray, apart from a machine that
 * does not answer. Null when every machine answers.
 */
fun talosEventsNotice(problems: Map<String, ReadFailure>, machines: Int): Notice? {
  if (problems.isEmpty()) return null
  // A machine down while others answer says nothing of the talosconfig's address.
  val othersAnswer = problems.size < machines
  val parts =
    problems.entries
      .groupBy({ (_, f) -> f.kind to f.sentence }, { it.key })
      .map { (key, names) ->
        val (kind, sentence) = key
        val part = kind.toNotice().onTalos().copy(title = Txt.Raw(names.sorted().joinToString(", ")), body = sentence, scope = Scope.ROW)
        if (othersAnswer && kind in DOWN) part.copy(fixes = part.fixes - Fix.TALOS_SETTINGS) else part
      }
      // The loudest part and its fix lead.
      .sortedWith(compareByDescending<Notice> { it.tone }.thenBy { (it.title as Txt.Raw).value })
  val fixes = parts.flatMap { it.fixes }.distinct()
  return Notice(Cause.FAILED, plural(R.plurals.events_talos_partial, machines, problems.size, machines), tone = Tone.NEUTRAL, recovery = if (Fix.RETRY in fixes) Recovery.AUTOMATIC else Recovery.PERSON, scope = Scope.SECTION, fixes = fixes, parts = parts)
}

/** Failures of a machine that does not answer at its address. */
private val DOWN = setOf(FailureKind.REFUSED, FailureKind.NO_NAME)
