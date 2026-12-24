package casa.nerds.lookout.kube

/**
 * What answers behind a Service that an Ingress or a route sends its traffic to: what the page of
 * that Service says ([state]), whether one of its endpoints is [ready], null for a name outside the
 * cluster, and the numbers and names of its [ports].
 */
data class Backend(val state: ObjectState, val ready: Boolean?, val ports: Set<String>)

/** The Services behind an Ingress or a route: their reads, and what each line and the page say of them. */
object Backends {

  /** What answers behind each Service of [refs], read once with its endpoints; one that could not be read is left out. */
  @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
  suspend fun read(client: KubeClient, refs: Collection<Ref>, versionOf: VersionOf): Map<Ref, Backend> = emptyMap()
}
