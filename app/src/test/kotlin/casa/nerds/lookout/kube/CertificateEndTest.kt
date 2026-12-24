package casa.nerds.lookout.kube

import casa.nerds.lookout.oidc.jwt
import java.time.Duration
import java.time.Instant
import java.util.Base64
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CertificateEndTest {
  private val day = 24 * 3600L
  private val end = Instant.parse("2027-03-01T12:00:00Z")

  private val client =
    HeldCertificate.Builder().commonName("kubernetes-admin").organizationalUnit("system:masters").validityInterval(end.minusSeconds(365 * day).toEpochMilli(), end.toEpochMilli()).build()
  private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("kubernetes").build()

  private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

  private fun kubeconfig(certificatePem: String) =
    """
    apiVersion: v1
    kind: Config
    clusters:
    - name: lab
      cluster:
        server: https://10.0.0.1:6443
        certificate-authority-data: ${b64(ca.certificatePem())}
    users:
    - name: admin
      user:
        client-certificate-data: ${b64(certificatePem)}
        client-key-data: ${b64(client.privateKeyPkcs8Pem())}
    contexts:
    - name: admin@lab
      context: {cluster: lab, user: admin}
    """
      .trimIndent()

  private fun certificateOf(text: String): CertificateEnd? = (Kubeconfig.parse(text).resolve("admin@lab").auth as Auth.ClientCertificate).let { CertificateEnd.kubeconfig(it.certificatePem) }

  @Test
  fun readsTheEndOfTheKubeconfigClientCertificate() {
    assertEquals(CertificateEnd(end.epochSecond, Duration.ofDays(14)), certificateOf(kubeconfig(client.certificatePem())))
  }

  @Test
  fun theClientsOwnCertificateComesBeforeItsChain() {
    // kubeadm and some clouds write the issuing CA after the client certificate.
    assertEquals(end.epochSecond, certificateOf(kubeconfig(client.certificatePem() + ca.certificatePem()))?.expires)
  }

  @Test
  fun whatIsNotACertificateHasNoEnd() {
    assertNull(CertificateEnd.kubeconfig("-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"))
    assertNull(CertificateEnd.kubeconfig(""))
  }

  @Test
  fun aKubeconfigCertificateIsFlaggedInItsLastTwoWeeksAndOnceOver() {
    val certificate = CertificateEnd.kubeconfig(client.certificatePem())!!
    val at = end.epochSecond
    assertEquals(CertificateEnd.Left.Fine, certificate.left(at - 15 * day))
    assertEquals(CertificateEnd.Left.Soon(14), certificate.left(at - 14 * day))
    assertEquals(CertificateEnd.Left.Soon(0), certificate.left(at - 3600))
    assertEquals(CertificateEnd.Left.Over, certificate.left(at))
  }

  @Test
  fun nowListsTheCertificateInItsLastDaysAmberThenRed() {
    val certificate = CertificateEnd.kubeconfig(client.certificatePem())
    val at = end.epochSecond
    assertEquals(emptyList<AttentionItem>(), Attention.kubeconfigCertificate(null, at))
    assertEquals(emptyList<AttentionItem>(), Attention.kubeconfigCertificate(certificate, at - 15 * day))
    val soon = Attention.kubeconfigCertificate(certificate, at - 3 * day).single()
    assertEquals(AttentionItem.KubeconfigCertificate(at, ended = false), soon)
    assertEquals(Severity.WARN, soon.severity)
    val over = Attention.kubeconfigCertificate(certificate, at + day).single()
    assertEquals(Severity.FAIL, over.severity)
    // A snooze of the coming end does not hide the end itself.
    assertEquals(Reason.EXPIRING, soon.trouble)
    assertEquals(Reason.FAILING, over.trouble)
    assertEquals(soon.id, over.id)
  }

  /** A token of [days] days that ends at [end]. */
  private fun token(days: Long, end: Long) = CertificateEnd.of(Auth.Token(jwt("""{"iat":${end - days * day},"exp":$end,"sub":"system:serviceaccount:kube-system:lookout"}""")))

  @Test
  fun aTokenIsFlaggedInTheLastQuarterOfItsLifeTwoWeeksAtMost() {
    val at = 1_800_000_000L
    val month = token(30, at)!!
    assertEquals(CertificateEnd.Left.Fine, month.left(at - 8 * day))
    assertEquals(CertificateEnd.Left.Soon(7), month.left(at - 7 * day))
    assertEquals(CertificateEnd.Left.Over, month.left(at))
    assertEquals(CertificateEnd.Left.Soon(14), token(365, at)!!.left(at - 14 * day))
    assertEquals(CertificateEnd.Left.Fine, token(365, at)!!.left(at - 15 * day))
    // One of a day in its last six hours.
    assertEquals(CertificateEnd.Left.Fine, token(1, at)!!.left(at - 7 * 3600))
    assertEquals(CertificateEnd.Left.Soon(0), token(1, at)!!.left(at - 6 * 3600))
    // Without the time it was made, as for a certificate.
    assertEquals(CertificateEnd(at, Duration.ofDays(14), token = true), CertificateEnd.of(Auth.Token(jwt("""{"exp":$at}"""))))
  }

  @Test
  fun aTokenThatTellsNoEndIsSilent() {
    assertNull(CertificateEnd.of(Auth.Token("opaque")))
    assertNull(CertificateEnd.of(Auth.Token(jwt("""{"sub":"system:serviceaccount:kube-system:lookout"}"""))))
    assertNull(CertificateEnd.of(null))
  }

  @Test
  fun nowSaysThatItIsTheTokenThatEnds() {
    val at = 1_800_000_000L
    assertEquals(AttentionItem.KubeconfigCertificate(at, ended = false, token = true), Attention.kubeconfigCertificate(token(30, at), at - day).single())
    // Told ahead for twice as long as it is flagged, not for its whole life.
    fun ahead(days: Long) = QuietNow.kubeconfigCertificate(token(30, at), Instant.ofEpochSecond(at - days * day))
    assertNull(ahead(17))
    assertEquals(ComingUp.KubeconfigCertificate(Instant.ofEpochSecond(at), token = true), ahead(15))
    assertNull(ahead(7))
    // One of a day is not said to end "in 0 days".
    assertNull(QuietNow.kubeconfigCertificate(token(1, at), Instant.ofEpochSecond(at - 8 * 3600)))
  }
}
