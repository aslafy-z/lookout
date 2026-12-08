package casa.nerds.lookout.kube

/**
 * The API versions a designed page was built and tested for, by group and kind. A page reads its
 * object in the first version the cluster serves that it knows, even when a newer one is served:
 * a new version may move or rename fields. A kind served only in versions it does not know opens
 * on the generic page. Kinds missing here are not tied to a version.
 */
object DesignedVersions {
  const val GATEWAY = "gateway.networking.k8s.io"
  const val DISCOVERY = "discovery.k8s.io"

  /**
   * Most preferred first. The Gateway API ones are those of its experimental channel v1.7.0, where
   * the routes of v1alpha2 and v1alpha3 are deprecated but served, with the same fields as v1.
   */
  private val KNOWN: Map<Pair<String, String>, List<String>> =
    mapOf(
      (GATEWAY to "GatewayClass") to listOf("v1", "v1beta1"),
      (GATEWAY to "Gateway") to listOf("v1", "v1beta1"),
      (GATEWAY to "HTTPRoute") to listOf("v1", "v1beta1"),
      (GATEWAY to "GRPCRoute") to listOf("v1"),
      (GATEWAY to "TLSRoute") to listOf("v1", "v1alpha3", "v1alpha2"),
      (GATEWAY to "TCPRoute") to listOf("v1", "v1alpha2"),
      (GATEWAY to "UDPRoute") to listOf("v1", "v1alpha2"),
      (GATEWAY to "ReferenceGrant") to listOf("v1", "v1beta1"),
      (DISCOVERY to "EndpointSlice") to listOf("v1"),
    )

  /** How a page reads a kind: in [version], or on the generic page when [designed] is false. */
  data class Pick(val version: String, val designed: Boolean, val known: List<String> = emptyList())

  /** The versions the page of [kind] in [group] knows; null when it is not tied to one. */
  fun known(group: String, kind: String): List<String>? = KNOWN[group to kind]

  /**
   * The version to read [kind] of [group] in, of those the cluster [served] (most preferred
   * first): the first the designed page knows. When it knows none, the most preferred one, on the
   * generic page.
   */
  fun pick(group: String, kind: String, served: List<String>): Pick {
    val known = known(group, kind) ?: return Pick(served.first(), designed = true)
    return served.firstOrNull { it in known }?.let { Pick(it, designed = true, known) } ?: Pick(served.first(), designed = false, known)
  }

  /** [type] in the version its designed page knows, when the cluster serves one, else null. */
  fun typeFor(kind: ApiKind): ResourceType? = pick(kind.type.group, kind.kind, kind.versions).takeIf { it.designed }?.let { kind.type.copy(version = it.version) }
}
