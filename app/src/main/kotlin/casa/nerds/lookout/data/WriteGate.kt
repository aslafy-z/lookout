package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException

/** A change or a shell refused before anything reached the cluster, because the cluster is set read-only. */
class ReadOnlyException : TxtException(MESSAGE) {
  companion object {
    val MESSAGE: Txt = txt(R.string.error_read_only)
  }
}

/**
 * What stands between a person and everything that acts on a cluster: writes and commands run
 * in containers. [readOnly] is asked at every pass, so the switch applies to the next action.
 */
class WriteGate(private val readOnly: () -> Boolean) {

  fun check() {
    if (readOnly()) throw ReadOnlyException()
  }

  suspend fun <T> pass(action: suspend () -> T): T {
    check()
    return action()
  }
}
