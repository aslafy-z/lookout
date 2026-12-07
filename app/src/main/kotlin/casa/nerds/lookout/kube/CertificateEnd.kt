package casa.nerds.lookout.kube

import java.io.StringReader
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.openssl.PEMParser

/**
 * When a client certificate stops being accepted, [expires] in seconds since the epoch, read
 * from the config file and never asked of a server, and from how many days before that
 * ([soonDays]) it is flagged.
 */
data class CertificateEnd(val expires: Long, val soonDays: Int) {

  /** How long a certificate still has. */
  sealed interface Left {
    data object Fine : Left

    /** In its last days: [days] whole days are left. */
    data class Soon(val days: Int) : Left

    data object Over : Left
  }

  fun left(now: Long): Left =
    when {
      now >= expires -> Left.Over
      expires - now <= soonDays * DAY -> Left.Soon(((expires - now) / DAY).toInt())
      else -> Left.Fine
    }

  companion object {
    private const val DAY = 24 * 3600L

    /** A kubeconfig certificate (kubeadm, `talosctl kubeconfig`) lasts a year: two weeks is the time to fetch the next. */
    const val KUBECONFIG_SOON_DAYS = 14

    /** The end of a kubeconfig's `client-certificate-data`, flagged from [KUBECONFIG_SOON_DAYS] days before; null when it holds no certificate that reads. */
    fun kubeconfig(pem: String): CertificateEnd? = of(pem)?.let { CertificateEnd(it, KUBECONFIG_SOON_DAYS) }

    /** The end of the first certificate of [pem], the client's own before any chain, in seconds since the epoch; null when none reads. */
    fun of(pem: String): Long? = holder(pem)?.notAfter?.time?.div(1000)

    /** The first certificate of [pem], or null when it holds none that reads. */
    fun holder(pem: String): X509CertificateHolder? = runCatching { PEMParser(StringReader(pem)).use { it.readObject() } as? X509CertificateHolder }.getOrNull()
  }
}
