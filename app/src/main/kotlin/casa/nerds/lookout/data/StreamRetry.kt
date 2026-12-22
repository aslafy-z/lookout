package casa.nerds.lookout.data

import kotlinx.coroutines.delay

/**
 * The wait before a stream (a watch) is opened again: [first] ms, then twice as long after each
 * try, up to [most]. A stream that stayed open for [steady] ms starts the count over, and one of
 * those the server closed without a failure is opened again at once, as servers end every watch
 * after a while. One closed as soon as it opened waits like a failure, whatever it said.
 */
class StreamRetry(private val first: Long = 1_000, private val most: Long = 30_000, private val steady: Long = 5_000, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
  private var wait = first
  private var openedAt: Long? = null

  /** The stream answered. */
  fun opened() {
    if (openedAt == null) openedAt = clock()
  }

  /** Waits before the stream, which just ended, is opened again. */
  suspend fun again(failed: Boolean) {
    val lasted = openedAt?.let { clock() - it >= steady } == true
    openedAt = null
    if (lasted) wait = first
    if (lasted && !failed) return
    delay(wait)
    wait = (wait * 2).coerceAtMost(most)
  }
}
