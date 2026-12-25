package casa.nerds.lookout.ui.now

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [work] done once for each call, one at a time in the order asked, so what it shows is never
 * older than what it showed before. A call returns when its turn is over; one that is cancelled
 * meanwhile leaves its turn to be done, as what it was asked for changed all the same.
 */
internal class InTurn(private val scope: CoroutineScope, private val work: suspend () -> Unit) {
  private val turn = Mutex()

  suspend operator fun invoke() = scope.launch { turn.withLock { work() } }.join()
}
