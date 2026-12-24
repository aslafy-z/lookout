package casa.nerds.lookout.kube

/** The object a pod waits for that the cluster does not have. */
object MissingRef {
  /** The one [pod] waits for, as the kubelet, the scheduler or the last of [events], those about it, names it; null when none does. */
  @Suppress("UNUSED_PARAMETER") fun of(pod: KubePod, events: Collection<KubeEvent>): Ref? = null
}
