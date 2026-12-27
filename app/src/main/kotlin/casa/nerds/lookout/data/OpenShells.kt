package casa.nerds.lookout.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A shell session, or a line that runs, in the pod or on the machine [name] of the cluster stored under [clusterKey]. */
data class OpenShell(val id: Int, val clusterKey: String, val name: String)

/** The shell sessions that are open, for what keeps their connection while the app is left. [onOpen] is called when one opens. */
class OpenShells(private val onOpen: () -> Unit) {
  private val _open = MutableStateFlow<List<OpenShell>>(emptyList())

  /** The sessions that are open, oldest first. */
  val open: StateFlow<List<OpenShell>> = _open.asStateFlow()

  private val ids = AtomicInteger()

  /** Runs [session], listed in [open] until it ends. */
  suspend fun during(clusterKey: String, name: String, session: suspend () -> Unit) {
    val shell = OpenShell(ids.incrementAndGet(), clusterKey, name)
    _open.update { it + shell }
    try {
      onOpen()
      session()
    } finally {
      _open.update { it - shell }
    }
  }
}
