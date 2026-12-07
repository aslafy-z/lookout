package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.TxtException

/** A read Lookout declines to send: the type is unknown to the cluster, or holds secrets. */
class TalosRefused(type: String) : TxtException(txt(R.string.talos_resource_refused, type))

/**
 * What Lookout reads of a machine's resources. A talosconfig is usually `os:admin`, so the
 * server hands over certificates, keys and the machine configuration to whoever asks: the
 * decision to leave them alone is taken here, and nowhere else.
 */
object TalosGate {
  /**
   * Refused whatever the resource definition says of its sensitivity: the machine configuration,
   * and the control plane's manifests, which hold the bootstrap token's Secret.
   */
  private const val SECRETS_NAMESPACE = "secrets"
  private val DENIED_TYPES = setOf("machineconfigs.config.talos.dev", "manifests.kubernetes.talos.dev")

  /**
   * Not marked sensitive by Talos, yet a credential: the token a machine presents over
   * SideroLink to prove which machine it is.
   */
  private val MASKED_NAMES = setOf("uniquemachinetokens")

  /** Whether [type] may be listed and read at all. */
  fun allows(type: TalosType): Boolean =
    !type.sensitive && !type.defaultNamespace.equals(SECRETS_NAMESPACE, ignoreCase = true) && type.type.lowercase() !in DENIED_TYPES

  /**
   * The definition to send a read with: the one [catalog] holds under the id [type], so the
   * namespace is the cluster's and never the caller's. Any other type is refused.
   */
  fun admit(catalog: TalosCatalog, type: String): TalosType = catalog.find(type) ?: throw TalosRefused(type)

  /** Whether values of [type] stay masked until a person asks to see them. */
  fun masked(type: TalosType): Boolean = type.name.lowercase() in MASKED_NAMES
}
