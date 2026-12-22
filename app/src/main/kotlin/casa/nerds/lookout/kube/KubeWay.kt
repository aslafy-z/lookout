package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.security.MessageDigest

/**
 * How a kubeconfig has a cluster reached, beside its name and its address: what another file
 * with the same two may change. It holds no secret.
 */
data class KubeWay(
  /** True with `insecure-skip-tls-verify`: the certificate of the API server is not checked. */
  val unchecked: Boolean = false,
  /** The `tls-server-name` of the cluster: the name its certificate is checked against, in place of the host of its address. */
  val tlsServerName: String? = null,
  /** The `proxy-url` of the cluster, its password masked. */
  val proxy: String? = null,
  /** A digest of the CAs the API server and the OpenID Connect issuer are checked against, null for those of the system. */
  val ca: String? = null,
  /** True when the certificate of the OpenID Connect issuer is not checked. */
  val issuerUnchecked: Boolean = false,
  /** Who the kubeconfig's user acts as. */
  val actAs: Impersonation = Impersonation.NONE,
) {
  /** What leaves a credential open to others on that way. */
  val cautions: List<Txt>
    get() = listOfNotNull(txt(R.string.way_unchecked).takeIf { unchecked }, txt(R.string.way_issuer_unchecked).takeIf { issuerUnchecked })

  /** What else the kubeconfig sets that its address does not tell. */
  val told: List<Txt>
    get() =
      listOfNotNull(
        proxy?.let { txt(R.string.way_proxy, it) },
        actAs.takeIf { !it.empty }?.let { txt(R.string.way_acts_as, it.user?.ifBlank { null } ?: it.groups.joinToString(", ")) },
      )

  /** The parts of it that differ from [stored], each in a few words. */
  fun changes(stored: KubeWay): List<Txt> =
    listOfNotNull(
      txt(R.string.way_part_check).takeIf { unchecked != stored.unchecked },
      txt(R.string.way_part_issuer_check).takeIf { issuerUnchecked != stored.issuerUnchecked },
      txt(R.string.way_part_proxy).takeIf { proxy != stored.proxy },
      txt(R.string.way_part_ca).takeIf { ca != stored.ca },
      txt(R.string.way_part_server_name).takeIf { tlsServerName != stored.tlsServerName },
      txt(R.string.way_part_identity).takeIf { actAs != stored.actAs },
    )

  companion object {
    fun of(context: ResolvedContext): KubeWay {
      val oidc = (context.auth as? Auth.Oidc)?.config
      return KubeWay(context.insecureSkipTlsVerify, context.tlsServerName, context.proxy?.shown, digest(context.caPem, oidc?.caPem), oidc?.insecureSkipTlsVerify == true, context.impersonation)
    }

    private fun digest(server: String?, issuer: String?): String? {
      if (server == null && issuer == null) return null
      // Lines alone tell nothing: the same certificate comes with other line ends.
      val text = listOf(server, issuer).joinToString("|") { it.orEmpty().filterNot(Char::isWhitespace) }
      return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
  }
}
