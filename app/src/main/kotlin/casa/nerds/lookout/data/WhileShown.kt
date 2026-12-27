package casa.nerds.lookout.data

import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Shares what is worked out from [source] while it is collected. The last value stays for the next
 * collector, but for one whose [source] was cleared meanwhile ([Resource.clear]): it may be what
 * another identity was told.
 */
internal fun whileShown(source: StateFlow<Loaded<*>>) = SharingStarted { collectors ->
  combine(collectors.map { it > 0 }, source.map { it.value == null }) { shown, cleared ->
    when {
      shown -> SharingCommand.START
      cleared -> SharingCommand.STOP_AND_RESET_REPLAY_CACHE
      else -> SharingCommand.STOP
    }
  }
}
