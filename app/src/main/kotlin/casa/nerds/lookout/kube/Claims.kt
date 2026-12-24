package casa.nerds.lookout.kube

import kotlinx.serialization.Serializable

/** The fields of a PersistentVolumeClaim that tell whether it waits for a volume, and why. */
@Serializable data class Claim(val metadata: ClaimMeta = ClaimMeta(), val spec: ClaimSpec = ClaimSpec(), val status: ClaimStatus = ClaimStatus())

@Serializable
data class ClaimMeta(
  val name: String = "",
  val namespace: String = "",
  val creationTimestamp: String? = null,
  val annotations: Map<String, String> = emptyMap(),
  val deletionTimestamp: String? = null,
  val finalizers: List<String> = emptyList(),
)

/** [storageClassName] is null when the claim names no class, and empty when it asks for a volume made by hand. */
@Serializable data class ClaimSpec(val storageClassName: String? = null, val volumeName: String? = null)

/** [capacity] is the size of the volume bound, `storage` to its quantity. */
@Serializable data class ClaimStatus(val phase: String = "", val capacity: Map<String, String> = emptyMap())

@Serializable data class ClaimList(val items: List<Claim> = emptyList())

/** The claim bound to each PersistentVolume, as `namespace/name`, by the name of the volume. */
fun claimsByVolume(claims: List<Claim>): Map<String, String> =
  claims.mapNotNull { c -> c.spec.volumeName?.takeIf { it.isNotEmpty() }?.let { it to "${c.metadata.namespace}/${c.metadata.name}" } }.toMap()

/** [allowVolumeExpansion] says whether a claim of the class may be given more room. */
@Serializable data class StorageClass(val metadata: ClaimMeta = ClaimMeta(), val volumeBindingMode: String? = null, val allowVolumeExpansion: Boolean? = null)

@Serializable data class StorageClassList(val items: List<StorageClass> = emptyList())
