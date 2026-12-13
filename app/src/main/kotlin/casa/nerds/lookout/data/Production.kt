package casa.nerds.lookout.data

import casa.nerds.lookout.store.ClusterColor

/**
 * A cluster the person marked as production: every change to it waits for its name typed on the
 * sheet that sends it, so the person reads which cluster it goes to at the moment it matters.
 * Reads (a shell, a forward) do not ask.
 */
object Production {
  /** Whether a change may be confirmed: on a production cluster only once [typed] is its [name]. */
  fun passes(production: Boolean, name: String, typed: String): Boolean = !production || typed.trim() == name

  /**
   * What turning production on offers, ticked: read-only when the cluster can still be changed,
   * and red when it has no color yet. Either is left alone when already set.
   */
  data class Offer(val readOnly: Boolean, val red: Boolean)

  fun offer(readOnly: Boolean, color: ClusterColor?): Offer = Offer(readOnly = !readOnly, red = color == null)
}
