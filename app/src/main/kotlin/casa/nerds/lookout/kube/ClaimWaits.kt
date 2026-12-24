package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * What a Pending claim waits for, as its StorageClass tells it: [words], null when the class says
 * nothing of it. [noClass] when no class can make its volume. [remake] when it can be made again
 * with another class, as nothing would bring the wrong one back.
 */
data class ClaimWait(val words: Txt?, val noClass: Boolean, val remake: Boolean)

object ClaimWaits {

  /**
   * What [claim] waits for among the [classes] of the cluster, null when they were not read.
   * [users] are the pods that mount it, null when unknown. A claim made by an operator ([maker],
   * see [ClaimGrowth.setBy]) or by a StatefulSet comes back with the class written there.
   */
  fun of(claim: Claim, classes: List<StorageClass>?, users: List<KubePod>?, maker: String?): ClaimWait? {
    if (claim.status.phase != "Pending" || claim.metadata.deletionTimestamp != null) return null
    val by = maker ?: users?.firstNotNullOfOrNull { p -> p.workload.takeIf { it.kind == "StatefulSet" && claim.metadata.name.endsWith("-${p.metadata.name}") }?.let { "${it.kind} ${it.name}" } }
    val name = claim.spec.storageClassName
    val found = name?.let { n -> classes?.firstOrNull { it.metadata.name == n } }
    val noClass =
      when {
        name == "" -> txt(R.string.claim_wait_by_hand)
        classes == null -> null
        name == null -> if (classes.none { it.metadata.annotations[DEFAULT] == "true" }) txt(R.string.claim_wait_no_default) else null
        found == null -> txt(R.string.now_claim_class_missing, name)
        else -> null
      }
    val words =
      when {
        noClass != null -> if (by == null) noClass else txt(R.string.claim_wait_set_by, noClass, by)
        found == null || found.volumeBindingMode != Attention.WAIT_FOR_CONSUMER || Attention.SELECTED_NODE in claim.metadata.annotations -> null
        users.isNullOrEmpty() -> txt(R.string.claim_wait_pod, found.metadata.name)
        else -> txt(R.string.claim_wait_node, users.first().metadata.name)
      }
    return ClaimWait(words, noClass != null, remake = by == null && claim.spec.volumeName.isNullOrEmpty())
  }

  /** The annotation of the class given to the claims that name none. */
  private const val DEFAULT = "storageclass.kubernetes.io/is-default-class"
}
