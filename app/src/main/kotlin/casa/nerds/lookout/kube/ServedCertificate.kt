package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import java.net.InetAddress
import java.time.Duration
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.X509CertificateHolder

/** What the certificate a server shows says of itself, read from the public half of a TLS Secret or from a connection: the [names] it holds for, and its [end]. */
data class ServedCertificate(val names: List<String>, val end: CertificateEnd) {
  /**
   * Whether a client that asks for [host] takes it: a wildcard stands for one label, the first. A
   * [host] that is a wildcard itself is covered by any name under it, which may be the only one
   * served. A certificate whose names do not read is not judged.
   */
  fun covers(host: String): Boolean = names.isEmpty() || names.any { it.equals(host, ignoreCase = true) || if (host.startsWith("*.")) it.endsWith(host.drop(1), ignoreCase = true) else it.startsWith("*.") && it.drop(2).equals(host.substringAfter('.', ""), ignoreCase = true) }

  companion object {
    /** The longest before its end that a certificate is flagged. */
    private val SOON: Duration = Duration.ofDays(14)

    /**
     * The same for one that an object of the cluster renews ([IntegrationModules.renews]), maybe
     * later than most: that object says when it is late, and is not always there any more.
     */
    private val RENEWED_SOON: Duration = Duration.ofDays(7)

    /**
     * The first certificate of [pem], the server's own before its chain; null when none reads. A
     * certificate renewed on its own is renewed with a third of its life left, so one in its last
     * quarter is late.
     */
    fun of(pem: String): ServedCertificate? = CertificateEnd.holder(pem)?.let { of(it) }

    /** The first certificate in the `tls.crt` of [secret], as [of] reads one; null when none reads. */
    fun ofSecret(secret: JsonObject): ServedCertificate? {
      val pem = runCatching { Base64.getDecoder().decode(secret.text("data", "tls.crt").orEmpty()).decodeToString() }.getOrNull() ?: return null
      val renewed = IntegrationModules.renews((secret.at("metadata", "annotations") as? JsonObject)?.keys.orEmpty())
      return CertificateEnd.holder(pem)?.let { of(it, if (renewed) RENEWED_SOON else SOON) }
    }

    /** What [holder] says, as the first certificate of a PEM does, flagged at [most] that long before its end. */
    fun of(holder: X509CertificateHolder, most: Duration = SOON): ServedCertificate {
      val end = holder.notAfter.time / 1000
      return ServedCertificate(names(holder), CertificateEnd(end, CertificateEnd.quarter(holder.notBefore.time / 1000, end, most)))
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
