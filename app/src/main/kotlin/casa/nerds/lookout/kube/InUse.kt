package casa.nerds.lookout.kube

/**
 * What Kubernetes itself keeps from going while it is used, by the [finalizer] it holds it with
 * and takes off on its own. Taken off by hand, the data goes under what still uses it.
 */
enum class InUse(val finalizer: String) {
  /** A claim, until no pod mounts it. */
  CLAIM("kubernetes.io/pvc-protection"),

  /** A volume, until the claim bound to it is gone. */
  VOLUME("kubernetes.io/pv-protection");

  companion object {
    /** The use one of [finalizers] waits for; null when none does. */
    fun of(finalizers: List<String>): InUse? = entries.firstOrNull { it.finalizer in finalizers }
  }
}
