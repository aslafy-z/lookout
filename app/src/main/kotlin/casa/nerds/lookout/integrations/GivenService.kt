package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable

/**
 * A Service of the cluster a person named, for what discovery does not find or takes for something
 * else: what answers there ([kind]) and what goes before every path ([prefix], empty for the root).
 */
@Serializable
data class GivenService(val kind: IntegrationKind, val service: ServiceRef, val prefix: String = "") {

  /** The address as it is typed, whole. */
  val address: String
    get() = "${if (service.https) "https" else "http"}://${service.name}.${service.namespace}:${service.port}$prefix"

  companion object {
    /** What may be given: the integrations that are nothing but a Service that answers. */
    val KINDS = listOf(IntegrationKind.PROMETHEUS, IntegrationKind.VICTORIA_METRICS, IntegrationKind.MIMIR, IntegrationKind.LOKI, IntegrationKind.VICTORIA_LOGS, IntegrationKind.ALERTMANAGER)

    private const val LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"

    /** A URL as the cluster knows it: `name.namespace`, with or without `.svc` and the cluster's domain. */
    private val ADDRESS = Regex("(?:(https?)://)?($LABEL)\\.($LABEL)(?:\\.svc(?:\\.$LABEL)*)?(?::([0-9]{1,5}))?(/.*)?")

    private val PORTS = 1..65_535

    /**
     * [typed] as the Service where a [kind] answers; null when it is no address of one. The port
     * is the scheme's own when none is typed, and a Mimir keeps its usual path.
     */
    fun of(kind: IntegrationKind, typed: String): GivenService? {
      val (scheme, name, namespace, port, path) = ADDRESS.matchEntire(typed.trim())?.destructured ?: return null
      val https = scheme == "https"
      val number = if (port.isEmpty()) (if (https) 443 else 80) else port.toInt()
      if (number !in PORTS) return null
      val prefix = Operated.path(path) ?: return null
      return GivenService(kind, ServiceRef(namespace, name, number, https), if (kind == IntegrationKind.MIMIR && prefix.isEmpty()) Mimir.PATH_PREFIX else prefix)
    }

    /** [found] with the [given] ones first, each in the place of what discovery took its Service for. */
    fun into(found: List<Integration>, given: List<GivenService>): List<Integration> {
      val named = given.map { it.service.toString() }.toSet()
      val replaced = found.filter { it.service?.toString() in named }
      return given.map { g ->
        Integration(g.kind, txt(R.string.integration_given), g.service, g.prefix, operated = replaced.any { it.operated && it.service.toString() == g.service.toString() }, given = g)
      } + (found - replaced.toSet())
    }
  }
}
