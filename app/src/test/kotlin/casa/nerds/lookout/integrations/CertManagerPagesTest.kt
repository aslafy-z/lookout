package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertManagerPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val now = Instant.parse("2026-12-05T12:00:00Z")

  private fun certificate(notAfter: String, renewal: String, ready: String = "True", extra: String = "") =
    json(
      """{"metadata":{"namespace":"media","name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},
      "spec":{"secretName":"tv-tls","dnsNames":["tv.lab","*.tv.lab"],"issuerRef":{"name":"letsencrypt","kind":"ClusterIssuer"},"duration":"2160h","renewBefore":"720h"},
      "status":{"notAfter":"$notAfter","renewalTime":"$renewal","notBefore":"2026-10-01T00:00:00Z",
      "conditions":[{"type":"Ready","status":"$ready","reason":"Because","message":"said so"}$extra]}}"""
    )

  @Test
  fun aHealthyCertificate() {
    val page = CertManagerPages.certificate(certificate("2027-02-05T12:00:00Z", "2027-01-06T12:00:00Z"), now).en()
    assertEquals("Ready", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("Ready", "status"), Stat("62 d", "to expiry"), Stat("32 d", "to renewal")), page.stats)
    assertEquals(listOf("tv.lab", "*.tv.lab"), page.entries.map { it.title })
    assertEquals(
      listOf("issuer" to Ref("ClusterIssuer", null, "letsencrypt", "cert-manager.io"), "secret" to Ref("Secret", "media", "tv-tls")),
      page.links,
    )
    assertEquals("2160h · renewed 720h before the end", page.rows.first { it.first == "Duration" }.second)
  }

  @Test
  fun aCertificateThatIsNotReady() {
    val cert = certificate("2027-02-05T12:00:00Z", "2027-01-06T12:00:00Z", ready = "False")
    assertEquals(Trouble("Because: said so", failing = true), CertManagerPages.certificateTrouble(cert, now)?.en())
    val page = CertManagerPages.certificate(cert, now).en()
    assertEquals("Not ready", page.headline)
    assertEquals(Stat("Not ready", "status", true), page.stats[0])
  }

  @Test
  fun aCertificateJustCreatedIsStillBeingIssued() {
    val cert = json("""{"metadata":{"namespace":"media","name":"new","creationTimestamp":"2026-12-05T11:58:00Z"},"spec":{"secretName":"new-tls"},"status":{"conditions":[{"type":"Ready","status":"False","reason":"DoesNotExist"}]}}""")
    assertNull(CertManagerPages.certificateTrouble(cert, now)?.en())
    assertEquals("Issuing", CertManagerPages.certificate(cert, now).en().headline)
  }

  @Test
  fun aCertificateCloseToItsEndWithRenewalOverdue() {
    val cert = certificate("2026-12-08T12:00:00Z", "2026-11-08T12:00:00Z", extra = """,{"type":"Issuing","status":"False","reason":"Failed","message":"acme: rate limited"}""")
    assertEquals(Trouble("Expires in 3 d, not renewed: acme: rate limited", failing = false), CertManagerPages.certificateTrouble(cert, now)?.en())
    val page = CertManagerPages.certificate(cert, now).en()
    assertEquals("Expiring", page.headline)
    assertEquals(Stat("3 d", "to expiry", true), page.stats[1])
    assertEquals(Stat("27 d ago", "renewal due", true), page.stats[2])
  }

  @Test
  fun aShortLivedCertificateWithRenewalAheadIsFine() {
    assertNull(CertManagerPages.certificateTrouble(certificate("2026-12-06T12:00:00Z", "2026-12-06T04:00:00Z"), now)?.en())
  }

  @Test
  fun anExpiredCertificate() {
    val cert = certificate("2026-12-03T12:00:00Z", "2026-11-03T12:00:00Z")
    assertEquals(Trouble("Expired 2 d ago", failing = true), CertManagerPages.certificateTrouble(cert, now)?.en())
    assertEquals(Stat("2 d ago", "expired", failed = true), CertManagerPages.certificate(cert, now).en().stats[1])
  }

  @Test
  fun anAcmeIssuerAndOneThatIsNotReady() {
    val acme =
      CertManagerPages.issuer(
        json(
          """{"metadata":{"name":"letsencrypt"},"spec":{"acme":{"server":"https://acme-v02.api.letsencrypt.org/directory","email":"ops@example.com",
          "privateKeySecretRef":{"name":"le-key"},"solvers":[{"dns01":{"cloudflare":{}}},{"http01":{"ingress":{}}}]}},
          "status":{"acme":{"uri":"https://acme/acct/1"},"conditions":[{"type":"Ready","status":"True"}]}}"""
        )
      ).en()
    assertEquals(listOf(Stat("Ready", "status"), Stat("ACME", "type")), acme.stats)
    assertEquals("dns01 cloudflare\nhttp01 ingress", acme.rows.first { it.first == "Solvers" }.second)
    assertTrue(acme.links.isEmpty())
    val ca =
      CertManagerPages.issuer(
        json("""{"metadata":{"name":"internal","namespace":"pki"},"spec":{"ca":{"secretName":"root-ca"}},"status":{"conditions":[{"type":"Ready","status":"False","reason":"ErrGetKeyPair","message":"secret pki/root-ca not found"}]}}""")
      ).en()
    assertEquals("Not ready", ca.headline)
    assertEquals("ErrGetKeyPair: secret pki/root-ca not found", ca.problem)
    assertEquals(listOf("ca" to Ref("Secret", "pki", "root-ca")), ca.links)
  }

  @Test
  fun certificateRequestsApprovedIssuedAndDenied() {
    val issued =
      CertManagerPages.certificateRequest(
        json(
          """{"metadata":{"namespace":"media","ownerReferences":[{"kind":"Certificate","name":"tv"}]},"spec":{"issuerRef":{"name":"internal"},"username":"system:serviceaccount:cert-manager:cert-manager"},
          "status":{"conditions":[{"type":"Approved","status":"True"},{"type":"Ready","status":"True","reason":"Issued"}]}}"""
        )
      ).en()
    assertEquals("Issued", issued.headline)
    assertEquals(listOf(Stat("Approved", "approval"), Stat("Issued", "certificate")), issued.stats)
    assertEquals(listOf("certificate" to Ref("Certificate", "media", "tv", "cert-manager.io"), "issuer" to Ref("Issuer", "media", "internal", "cert-manager.io")), issued.links)
    val denied = CertManagerPages.certificateRequest(json("""{"metadata":{"namespace":"media"},"status":{"conditions":[{"type":"Denied","status":"True","reason":"policy","message":"no wildcard"}]}}""")).en()
    assertEquals("Denied", denied.headline)
    assertEquals("policy: no wildcard", denied.problem)
    val waiting = CertManagerPages.certificateRequest(json("""{"metadata":{"namespace":"media"}}""")).en()
    assertEquals("Waiting for approval", waiting.headline)
    assertNull(waiting.problem)
  }
}
