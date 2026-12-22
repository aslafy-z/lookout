package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.talos.TalosOps
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException

/**
 * Holds a change to the machine it was asked for. The Talos API sends a call that names no
 * machine to the endpoint's own, and an address may lead to another machine than the one a page
 * names: [hostname] asks the machine at an address for its name, before anything is sent to it.
 */
class TalosTarget(private val hostname: suspend (String) -> String?) {

  /** Fails in a few words unless [node] is the address of the machine named [machine]. */
  suspend fun check(node: String?, machine: String) {
    if (node == null) throw TxtException(txt(R.string.talos_target_no_address, machine))
    val answered =
      try {
        hostname(node)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        throw TxtException(TalosOps.failure(e))
      }
    // A machine no list gave a name goes by its address.
    if (machine == node) return
    if (answered.isNullOrBlank()) throw TxtException(txt(R.string.talos_target_unnamed, node, machine))
    if (!same(answered, machine)) throw TxtException(txt(R.string.talos_target_other, node, answered, machine))
  }

  companion object {
    /** Whether [a] and [b] name one machine: the same name, or one of them its short form, as a kubelet may register either. */
    fun same(a: String, b: String): Boolean {
      val (x, y) = a.trimEnd('.').lowercase() to b.trimEnd('.').lowercase()
      return x == y || x.startsWith("$y.") || y.startsWith("$x.")
    }
  }
}
