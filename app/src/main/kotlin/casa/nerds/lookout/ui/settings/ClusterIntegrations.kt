package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.MetricsGap
import casa.nerds.lookout.ui.integrations.View
import casa.nerds.lookout.ui.integrations.Views

/** What the page of one cluster lists of its integrations. */
sealed interface ClusterIntegrations {
  /** Another cluster is in use: integrations are found and switched for the cluster in use only. */
  data object NotInUse : ClusterIntegrations

  /** In use, and what is known is not about it yet: discovery has not answered, or still holds the cluster used before. */
  data class Looking(val problem: ReadFailure?) : ClusterIntegrations

  /**
   * [all] is every integration found, Talos included; [rows] the ones listed, each with its switch
   * and the view it opens. [nodesRead]: discovery read the OS of a node. [gap]: why none of them is a metrics store.
   */
  data class Found(val all: List<Integration>, val rows: List<Row>, val problem: ReadFailure?, val nodesRead: Boolean = false, val gap: MetricsGap? = null) : ClusterIntegrations

  data class Row(val integration: Integration, val enabled: Boolean, val view: View?)

  /** Whether a node of the cluster reports Talos; false while discovery has not answered. */
  val talos: Boolean
    get() = this is Found && all.any { it.kind == IntegrationKind.TALOS }

  /**
   * Whether the cluster may run Talos, so a talosconfig is offered: a node reports Talos, or
   * the nodes could not be read (the API down, or their list refused) and nothing says it does
   * not. False while discovery has not answered, and once nodes were read and none runs Talos.
   */
  val mayRunTalos: Boolean
    get() =
      when (this) {
        is Found -> talos || !nodesRead
        is Looking -> problem != null
        NotInUse -> false
      }

  companion object {
    /** The integrations of the cluster [page] as its page shows them, with [inUse] the cluster in use and [known] what discovery holds. */
    fun of(page: String, inUse: String?, known: Integrations.Known): ClusterIntegrations {
      if (page != inUse) return NotInUse
      if (known.cluster != page) return Looking(null)
      val found = known.found ?: return Looking(known.problem)
      // Talos has its own row; etcd is the one view Talos adds, so no row needs it.
      val views = Views.list(found, known.disabled, etcd = null)
      val rows = found.filter { it.kind != IntegrationKind.TALOS }.map { i -> Row(i, i.id !in known.disabled, views.firstOrNull { it.kind == i.kind }) }
      return Found(found, rows, known.problem, known.nodesRead, known.gap)
    }
  }
}
