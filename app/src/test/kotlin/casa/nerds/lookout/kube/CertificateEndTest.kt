package casa.nerds.lookout.kube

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
    assertEquals(CertificateEnd(end.epochSecond, 14), certificateOf(kubeconfig(client.certificatePem())))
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
}
