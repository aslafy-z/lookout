package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What goes with a NodePool or a NodeClaim of Karpenter: a pool owns the claims of its machines, and
 * Karpenter holds each claim with a finalizer until it has drained the machine and stopped it.
 */
internal object KarpenterDeletes {
  private const val POOL = "NodePool"
  private const val CLAIM = "NodeClaim"

  /** What is said of the delete of [kind] of [group] until it is read. A null group (an event names no group) may be Karpenter's. */
  fun unread(kind: String, group: String?): ModuleDelete? =
    when {
      group != null && group != Karpenter.GROUP -> null
      kind == POOL -> ModuleDelete(warning = txt(R.string.delete_karpenter_pool).takeIf { group != null }, typed = true)
      kind == CLAIM -> ModuleDelete()
      else -> null
    }

  /** The same read now, of the object at [path]; null when it is not Karpenter's. */
  suspend fun read(kube: KubeClient, kind: String, path: String): ModuleDelete? {
    val obj = kube.raw(path)
    if (obj.text("apiVersion")?.substringBefore('/') != Karpenter.GROUP) return null
    return if (kind == POOL) pool(kube.raw(claimsOf(path, obj.text("metadata", "name").orEmpty()))) else claim(obj)
  }

  /** What goes with a pool whose claims are [list]. */
  fun pool(list: JsonObject): ModuleDelete {
    val machines = list.list("items").count { machine(it) != null && it.at("metadata", "deletionTimestamp") == null }
    if (machines == 0) return ModuleDelete()
    return ModuleDelete(warning = plural(R.plurals.delete_karpenter_machines, machines, machines), note = txt(R.string.delete_karpenter_pods), typed = true)
  }

  /** What goes with [claim]. */
  fun claim(claim: JsonObject): ModuleDelete = ModuleDelete(warning = machine(claim)?.let { txt(R.string.delete_karpenter_claim, it) })

  /** Whether [obj], a pool or a claim, takes a machine with it: a pool by the count of its status. */
  fun reaches(obj: JsonObject): Boolean = if (obj.text("kind") == POOL) obj.text("status", "resources", "nodes").let { it != null && it != "0" } else machine(obj) != null

  /** The machine a claim stands for, by its node or by what the cloud calls it until it has one; null before it is launched. */
  private fun machine(claim: JsonElement): String? = listOf("nodeName", "providerID").firstNotNullOfOrNull { claim.text("status", it)?.ifEmpty { null } }

  /** Where the claims of the pool [name], itself at [path], are listed. */
  private fun claimsOf(path: String, name: String): String =
    path.substringBeforeLast("/nodepools/") + "/nodeclaims?labelSelector=" + URLEncoder.encode("${Karpenter.NODEPOOL_LABEL}=$name", "UTF-8")
}
