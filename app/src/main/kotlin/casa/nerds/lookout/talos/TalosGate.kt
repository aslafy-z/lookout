package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.TxtException

/** A read Lookout declines to send: the type is unknown to the cluster. */
class TalosRefused(type: String) : TxtException(txt(R.string.talos_resource_refused, type))

/** A read of a type that holds secrets, asked for where it would be kept, or before the device unlock. */
class TalosLocked(type: String) : TxtException(txt(R.string.talos_resource_locked, type))

/**
 * What Lookout reads of a machine's resources. A talosconfig is usually `os:admin`, so the
 * server hands over certificates, keys and the machine configuration to whoever asks: which
 * types hold secrets is decided here, and nowhere else. Such a type is listed and marked, and
 * read only once the device unlock confirmed it, each time, for the screen that asked.
 */
object TalosGate {
  private const val SECRETS_NAMESPACE = "secrets"

  /**
   * Secrets whatever the resource definition says of its sensitivity: the machine configuration,
   * the control plane's manifests, which hold the bootstrap token's Secret, and the token a
   * machine presents over SideroLink to prove which machine it is.
   */
  private const val CONFIG = "machineconfigs.config.talos.dev"
  private const val MANIFESTS = "manifests.kubernetes.talos.dev"
  private val TOKENS = setOf("uniquemachinetokens")

  /**
   * Why [type] holds secrets, or null when it does not: marked sensitive by its definition, kept
   * in the `secrets` namespace, or one of the types named above. Such a type is read only after
   * the device unlock, never kept, and shown only behind a secure window.
   */
  fun locked(type: TalosType): Txt? {
    val id = type.type.lowercase()
    return when {
      id == CONFIG -> txt(R.string.talos_file_config)
      id == MANIFESTS -> txt(R.string.talos_locked_manifests)
      type.name.lowercase() in TOKENS -> txt(R.string.talos_locked_token)
      type.defaultNamespace.equals(SECRETS_NAMESPACE, ignoreCase = true) -> txt(R.string.talos_locked_secrets)
      type.sensitive -> txt(R.string.talos_locked_sensitive)
      else -> null
    }
  }

  /**
   * Whether the resource [id] of [type] is read without the unlock: [type] holds no secrets, or
   * [id] is the META key of a staged upgrade, an image reference. Talos 1.15 marks the type of
   * the META keys sensitive for what the others hold.
   */
  fun open(type: TalosType, id: String): Boolean = locked(type) == null || (type.type == FleetHealth.META_KEY && id == FleetHealth.STAGED_UPGRADE_ID)

  /**
   * The definition to send a read with: the one [catalog] holds under the id [type], so the
   * namespace is the cluster's and never the caller's. Any other type is refused, and so is one
   * that holds secrets unless the read is [unlocked]: the device unlock was just given for it,
   * and what it answers is kept nowhere.
   */
  fun admit(catalog: TalosCatalog, type: String, unlocked: Boolean = false): TalosType {
    val found = catalog.find(type) ?: throw TalosRefused(type)
    if (!unlocked && locked(found) != null) throw TalosLocked(type)
    return found
  }

  /** Whether values of [type] stay masked until a person asks to see them, on top of the unlock. */
  fun masked(type: TalosType): Boolean = type.name.lowercase() in TOKENS
}
