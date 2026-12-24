package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * A claim that asks for more room than its volume has: from [from], what it has, to [to]. Its
 * driver grows the volume, then a node grows the filesystem ([onNode] while that is what is
 * left). [refused] once one of them gave up.
 */
data class ClaimGrowth(val from: String, val to: String, val onNode: Boolean, val refused: Boolean) {
  companion object {
    /** The events that say why a claim did not grow. */
    val FAILURES = setOf("VolumeResizeFailed", "FileSystemResizeFailed")

    /**
     * The object that asks for the size of [claim], so where it is to be changed: what made it,
     * when that is of a custom kind (a database, a monitoring stack). A StatefulSet cannot change
     * the size its claims were made with, nor can a pod.
     */
    fun setBy(claim: JsonObject): ObjectFacts.Owner? = ObjectFacts.controller(claim)?.takeIf { '.' in it.group.orEmpty() }

    /** The growth of [claim]; null when it is not bound, or has the room it asks for. */
    fun of(claim: JsonObject): ClaimGrowth? {
      if (claim.at("status", "phase")?.text() != "Bound") return null
      val from = claim.at("status", "capacity", "storage")?.text() ?: return null
      val to = ObjectEdits.size(claim) ?: return null
      if ((NodeUsageParse.bytes(to) ?: return null) <= (NodeUsageParse.bytes(from) ?: return null)) return null
      val at = claim.at("status", "allocatedResourceStatuses", "storage")?.text().orEmpty()
      val waits = (claim.at("status", "conditions") as? JsonArray).orEmpty().any { it.at("type")?.text() == "FileSystemResizePending" && it.at("status")?.text() == "True" }
      return ClaimGrowth(from, to, onNode = waits || at.startsWith("NodeResize"), refused = at.endsWith("Infeasible") || at.endsWith("Failed"))
    }
  }
}
