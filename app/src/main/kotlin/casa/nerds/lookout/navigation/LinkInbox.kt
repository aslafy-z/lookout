package casa.nerds.lookout.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One arrival of a `lookout://` link. Equal only to itself: the same link sent twice is two arrivals. */
class IncomingLink(val text: String)

/**
 * The `lookout://` link that came in and waits to be opened, once the app is unlocked. A state
 * flow drops a value equal to the one before, and the screen may not collect between the link
 * it opened and the next: each arrival is its own [IncomingLink], so the same link sent again
 * is followed again.
 */
class LinkInbox {
  private val _pending = MutableStateFlow<IncomingLink?>(null)
  val pending: StateFlow<IncomingLink?> = _pending

  /** Any app can send one: it waits, as text, for the unlocked app to read it. */
  fun send(text: String) {
    _pending.value = IncomingLink(text)
  }

  /** [link] was followed; one that came after it still waits. */
  fun done(link: IncomingLink) {
    _pending.compareAndSet(link, null)
  }
}
