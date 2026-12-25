package casa.nerds.lookout.ui.now

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [work] done one turn at a time in the order asked, so what it shows is never older than what
 * it showed before. A turn reads what it works on as it starts: the calls made while one waits
 * for the turn before it share that one. A call returns when its turn is over; one that is
 * cancelled meanwhile leaves its turn to be done, as what it was asked for changed all the same.
 * Called from the thread of [scope] only.
 */
internal class InTurn(private val scope: CoroutineScope, private val work: suspend () -> Unit) {
  private val turn = Mutex()
  private var waiting: Job? = null

  suspend operator fun invoke() = (waiting ?: next()).join()

  // Held before it starts: on the main thread a turn nothing holds back starts within `start`.
  private fun next(): Job {
    val job =
      scope.launch(start = CoroutineStart.LAZY) {
        turn.withLock {
          waiting = null
          work()
        }
      }
    waiting = job
    val _ = job.start()
    return job
  }
}
