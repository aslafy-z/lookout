package casa.nerds.lookout.data

import casa.nerds.lookout.kube.WriteAction

/**
 * The shared lists a change sent to the API server makes stale, beyond the page that sent it,
 * which reads its object again itself: the nodes and the pods the Machines list, a machine's
 * page and Now show.
 */
object AfterWrite {
  enum class Shared {
    NODES,
    PODS,
  }

  private const val NODES_PATH = "/api/v1/nodes/"

  fun of(action: WriteAction): Set<Shared> =
    when (action) {
      is WriteAction.Cordon -> setOf(Shared.NODES)
      is WriteAction.Edit -> if (action.path.startsWith(NODES_PATH)) setOf(Shared.NODES) else emptySet()
      is WriteAction.EditYaml -> if (action.path.startsWith(NODES_PATH)) setOf(Shared.NODES) else emptySet()
      is WriteAction.Delete ->
        when {
          action.kind == "Node" && action.group.isNullOrEmpty() -> setOf(Shared.NODES, Shared.PODS)
          action.kind == "Pod" && action.group.isNullOrEmpty() -> setOf(Shared.PODS)
          else -> emptySet()
        }
      is WriteAction.Evict, is WriteAction.DeleteNodeShell -> setOf(Shared.PODS)
      else -> emptySet()
    }
}
