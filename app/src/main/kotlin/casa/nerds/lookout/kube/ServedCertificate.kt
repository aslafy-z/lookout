package casa.nerds.lookout.kube

import java.net.InetAddress
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.X509CertificateHolder

/** What the certificate a server shows says of itself, read from the public half of a TLS Secret: the [names] it holds for, and its [end]. */
data class ServedCertificate(val names: List<String>, val end: CertificateEnd) {
  companion object {
    private const val DAY_MS = 24 * 3600 * 1000L

    /** The most days before its end that a certificate is flagged from. */
    private const val SOON_DAYS = 14

    /**
     * The first certificate of [pem], the server's own before its chain; null when none reads. A
     * certificate renewed on its own is renewed with a third of its life left, so one in its last
     * quarter is late.
     */
    fun of(pem: String): ServedCertificate? {
      val holder = CertificateEnd.holder(pem) ?: return null
      val life = (holder.notAfter.time - holder.notBefore.time) / DAY_MS
      return ServedCertificate(names(holder), CertificateEnd(holder.notAfter.time / 1000, minOf(SOON_DAYS, (life / 4).toInt())))
    }

    /** The DNS names and addresses of [holder]; its common name when it has none, as older clients read it. */
    private fun names(holder: X509CertificateHolder): List<String> =
      runCatching {
          alternativeNames(holder.extensions).ifEmpty { holder.subject.getRDNs(BCStyle.CN).map { IETFUtils.valueToString(it.first.value) } }
        }
        .getOrDefault(emptyList())

    /** The DNS names and addresses among [extensions], of a certificate or of a request for one. */
    fun alternativeNames(extensions: Extensions?): List<String> = extensions?.let { GeneralNames.fromExtensions(it, Extension.subjectAlternativeName) }?.names.orEmpty().mapNotNull(::name)

    private fun name(name: GeneralName): String? =
      when (name.tagNo) {
        GeneralName.dNSName -> name.name.toString()
        GeneralName.iPAddress -> InetAddress.getByAddress(ASN1OctetString.getInstance(name.name).octets).hostAddress
        else -> null
      }
  }
}
