package casa.nerds.lookout.talos

import java.io.StringReader
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.openssl.PEMParser

/**
 * What the client certificate of a talosconfig context says of itself, read from the file and
 * never asked of a machine: the Talos [roles] it carries (its organizations: `os:admin`,
 * `os:operator`, `os:reader`, `os:etcd:backup`) and when it [expires], in seconds since the epoch.
 */
data class TalosCertificate(val roles: List<String>, val expires: Long) {

  /** How long a certificate still has. */
  sealed interface Left {
    data object Fine : Left

    /** In its last [SOON_DAYS] days: [days] whole days are left. */
    data class Soon(val days: Int) : Left

    data object Over : Left
  }

  fun left(now: Long): Left =
    when {
      now >= expires -> Left.Over
      expires - now <= SOON_DAYS * DAY -> Left.Soon(((expires - now) / DAY).toInt())
      else -> Left.Fine
    }

  companion object {
    private const val DAY = 24 * 3600L

    /** A talosconfig is made for a year at most, so a month is the time to make the next one. */
    const val SOON_DAYS = 30

    /** The first certificate of [pem], or null when it holds none that reads. */
    fun read(pem: String): TalosCertificate? =
      runCatching {
          val holder = PEMParser(StringReader(pem)).use { it.readObject() } as? X509CertificateHolder ?: return null
          val roles = holder.subject.getRDNs(BCStyle.O).flatMap { rdn -> rdn.typesAndValues.map { IETFUtils.valueToString(it.value) } }
          TalosCertificate(roles, holder.notAfter.time / 1000)
        }
        .getOrNull()
  }
}
