package casa.nerds.lookout.talos

/** One event of a COSI watch, as the State API sends it. */
sealed interface CosiEvent {
  /** The resource was created or changed: this is what it holds now. */
  data class Put(val resource: CosiResource) : CosiEvent

  data class Gone(val id: String) : CosiEvent

  /** Every resource that already existed has been sent: what follows are changes. */
  data object Bootstrapped : CosiEvent

  /** The server ended the watch with this reason. */
  data class Failed(val message: String) : CosiEvent
}

/** A watch the server gave up on; the reason is the server's. */
class CosiWatchFailed(message: String) : IllegalStateException(message)

/**
 * What a watch has told so far. A watch of one type sends what exists, then
 * [CosiEvent.Bootstrapped], then changes, so [ready] waits for that marker; a watch of one
 * resource ([single]) starts with its state, or with its absence, and is ready from there.
 */
data class CosiWatchState(val single: Boolean = false, val resources: Map<String, CosiResource> = emptyMap(), val ready: Boolean = false) {

  /** The resources by id, the order a list is shown in. */
  val list: List<CosiResource>
    get() = resources.values.sortedBy { it.id }

  /** This state after [events], in the order they came. Throws [CosiWatchFailed] on a failure the server reported. */
  fun fold(events: List<CosiEvent>): CosiWatchState {
    if (events.isEmpty()) return this
    val next = LinkedHashMap(resources)
    var ready = ready
    for (event in events) {
      when (event) {
        is CosiEvent.Put -> next[event.resource.id] = event.resource
        is CosiEvent.Gone -> next.remove(event.id)
        CosiEvent.Bootstrapped -> ready = true
        is CosiEvent.Failed -> throw CosiWatchFailed(event.message)
      }
      if (single && event !is CosiEvent.Bootstrapped) ready = true
    }
    return copy(resources = next, ready = ready)
  }
}
