package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.CertificateEnd
import java.time.Duration
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils

/**
 * What the client certificate of a talosconfig context says of itself, read from the file and
 * never asked of a machine: the Talos [roles] it carries (its organizations: `os:admin`,
 * `os:operator`, `os:reader`, `os:etcd:backup`) and when it [expires], in seconds since the epoch.
 */
data class TalosCertificate(val roles: List<String>, val expires: Long) {

  val end: CertificateEnd
    get() = CertificateEnd(expires, SOON)

  fun left(now: Long): CertificateEnd.Left = end.left(now)

  companion object {
    /** A talosconfig is made for a year at most, so a month is the time to make the next one. */
    val SOON: Duration = Duration.ofDays(30)

    /** The first certificate of [pem], or null when it holds none that reads. */
    fun read(pem: String): TalosCertificate? {
      val holder = CertificateEnd.holder(pem) ?: return null
      val roles = runCatching { holder.subject.getRDNs(BCStyle.O).flatMap { rdn -> rdn.typesAndValues.map { IETFUtils.valueToString(it.value) } } }.getOrNull() ?: return null
      return TalosCertificate(roles, holder.notAfter.time / 1000)
    }
  }
}
