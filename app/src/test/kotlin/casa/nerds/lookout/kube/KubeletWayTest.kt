package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the API server says when a kubelet does not answer it. */
class KubeletWayTest {
  private fun log(why: String) = "Get \"https://192.0.2.5:10250/containerLogs/shop/web/app?follow=true\": $why"

  @Test
  fun aMachineThatIsNotReachedAndACertificateThatIsMissingAreToldApart() {
    val unreached = "The API server does not reach the kubelet of this machine: the machine is off, or a firewall closes its port 10250."
    assertEquals(unreached, KubeletWay.said(log("dial tcp 192.0.2.5:10250: i/o timeout"))?.en())
    assertEquals("a shell or a forward", unreached, KubeletWay.said("error dialing backend: dial tcp 192.0.2.5:10250: connect: no route to host")?.en())
    assertEquals("a tunnel to the machines", unreached, KubeletWay.said(log("proxy error from 127.0.0.1:6443 while dialing 192.0.2.5:10250, code 502: 502 Bad Gateway"))?.en())
    val certificate = "The kubelet of this machine has no certificate to answer the API server with: its CertificateSigningRequest waits for an approval."
    assertEquals(certificate, KubeletWay.said(log("remote error: tls: internal error"))?.en())
    assertEquals(certificate, KubeletWay.said("error dialing backend: remote error: tls: internal error")?.en())
    assertEquals("The API server does not trust the certificate of the kubelet of this machine.", KubeletWay.said(log("tls: failed to verify certificate: x509: certificate signed by unknown authority"))?.en())
  }

  @Test
  fun whatIsNotAboutTheKubeletStaysInItsWords() {
    for (words in listOf("etcdserver: request timed out", "error trying to reach service: dial tcp 10.96.0.9:9090: connect: connection refused", "unable to upgrade connection: container not found (\"app\")")) {
      assertNull(words, KubeletWay.said(words))
      assertEquals(words, KubeletWay.told(words))
    }
    assertNull(KubeletWay.told(null))
  }
}
