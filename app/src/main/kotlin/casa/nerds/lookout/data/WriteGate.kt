package casa.nerds.lookout.data

/** A change or a shell refused before anything reached the cluster, because the cluster is set read-only. */
class ReadOnlyException : IllegalStateException(MESSAGE) {
  companion object {
    const val MESSAGE = "This cluster is read-only in Lookout: nothing was sent to it."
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
