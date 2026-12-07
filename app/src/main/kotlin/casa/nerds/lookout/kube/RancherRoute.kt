package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * How a context of a kubeconfig Rancher wrote reaches its cluster. Rancher lists the cluster
 * through its own proxy and, when the cluster's authorized cluster endpoint (ACE) is on, adds a
 * context per control plane node (or one for the endpoint's FQDN) that goes to the cluster's API
 * server with the cluster's own CA and the same token.
 */
sealed interface RancherRoute {
  /** The host of Rancher, when the file tells it. */
  val rancher: String?

  /** Rancher's id of the cluster, `c-m-…` or `local`, when the file tells it. */
  val clusterId: String?

  /** `https://<rancher>/k8s/clusters/<id>`: Rancher checks the token and passes the request on. */
  data class ThroughRancher(override val rancher: String, override val clusterId: String) : RancherRoute

  /** The authorized cluster endpoint: the cluster's own API server, which checks the token with Rancher's `kube-api-auth` there. */
  data class Direct(override val rancher: String?, override val clusterId: String?) : RancherRoute

  /** The way this context goes, in plain words, for the import sheet. */
  val words: Txt
    get() =
      when (this) {
        is ThroughRancher -> txt(R.string.rancher_route_proxy, rancher)
        is Direct -> txt(R.string.rancher_route_direct)
      }

  companion object {
    private val PROXY = Regex("""^https?://([^/?#]+)(?:/[^?#]*?)?/k8s/clusters/([^/?#]+)/?$""")

    /** The route of a [server] address of Rancher's proxy; null for any other address. */
    fun proxied(server: String): ThroughRancher? = PROXY.find(server.trim())?.let { ThroughRancher(it.groupValues[1], it.groupValues[2]) }
  }
}
