package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    assertEquals(listOf(Stat("62 d", "to expiry"), Stat("32 d", "to renewal")), page.stats)
    assertEquals(listOf("tv.lab", "*.tv.lab"), page.entries.map { it.title })
    assertEquals(
      listOf("issuer" to Ref("ClusterIssuer", null, "letsencrypt", "cert-manager.io"), "secret" to Ref("Secret", "media", "tv-tls")),
      page.links,
    )
    assertEquals("a tile says in how long", clockOf(Instant.parse("2027-02-05T12:00:00Z"), now).en(), page.rows.first { it.first == "Not after" }.second)
    assertEquals("90 d · renewed 30 d before the end", page.rows.first { it.first == "Duration" }.second)
  }

  @Test
  fun aCertificateThatIsNotReady() {
    val cert = certificate("2027-02-05T12:00:00Z", "2027-01-06T12:00:00Z", ready = "False")
    assertEquals(Trouble("Because: said so", failing = true), CertManagerPages.certificateTrouble(cert, now)?.en())
    val page = CertManagerPages.certificate(cert, now).en()
    assertEquals("Not ready", page.headline)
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
    assertEquals(listOf(Stat("3 d", "to expiry", true), Stat("27 d ago", "renewal due", true)), page.stats)
  }

  @Test
  fun aShortLivedCertificateWithRenewalAheadIsFine() {
    assertNull(CertManagerPages.certificateTrouble(certificate("2026-12-06T12:00:00Z", "2026-12-06T04:00:00Z"), now)?.en())
  }

  @Test
  fun anExpiredCertificate() {
    val cert = certificate("2026-12-03T12:00:00Z", "2026-11-03T12:00:00Z")
    assertEquals(Trouble("Expired 2 d ago", failing = true), CertManagerPages.certificateTrouble(cert, now)?.en())
    val page = CertManagerPages.certificate(cert, now).en()
    assertEquals("Expired 2 d ago" to emptyList<Stat>(), page.headline to page.stats)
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
    assertEquals(listOf(Stat("ACME", "type")), acme.stats)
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
    assertTrue("the headline says it", issued.stats.isEmpty())
    assertEquals(listOf("certificate" to Ref("Certificate", "media", "tv", "cert-manager.io"), "issuer" to Ref("Issuer", "media", "internal", "cert-manager.io")), issued.links)
    val denied = CertManagerPages.certificateRequest(json("""{"metadata":{"namespace":"media"},"status":{"conditions":[{"type":"Denied","status":"True","reason":"policy","message":"no wildcard"}]}}""")).en()
    assertEquals("Denied", denied.headline)
    assertEquals("policy: no wildcard", denied.problem)
    val failed = CertManagerPages.certificateRequest(json("""{"metadata":{"namespace":"media"},"status":{"conditions":[{"type":"Ready","status":"False","reason":"Failed","message":"the order is in errored state"}]}}""")).en()
    assertEquals("Failed" to "the order is in errored state", failed.headline to failed.problem)
    val waiting = CertManagerPages.certificateRequest(json("""{"metadata":{"namespace":"media"}}""")).en()
    assertEquals("Waiting for approval", waiting.headline)
    assertNull(waiting.problem)
  }

  /** A challenge of the certificate above for [host], of the issuer it names. */
  private fun challenge(host: String, state: String?, reason: String, type: String = "HTTP-01", wildcard: Boolean = false, issuer: String = "letsencrypt", at: String = "2026-12-05T11:00:00Z", namespace: String = "media") =
    json(
      """{"metadata":{"namespace":"$namespace","name":"$host-$at","creationTimestamp":"$at","ownerReferences":[{"kind":"Order","name":"tv-1"}]},
      "spec":{"dnsName":"$host","wildcard":$wildcard,"type":"$type","token":"tok","issuerRef":{"name":"$issuer","kind":"ClusterIssuer"},"solver":{"${if (type == "HTTP-01") "http01" else "dns01"}":{"cloudflare":{}}}},
      "status":{"presented":true,"processing":true,${state?.let { """"state":"$it",""" }.orEmpty()}"reason":"$reason"}}"""
    )

  private val waiting = certificate("2027-02-05T12:00:00Z", "2027-01-06T12:00:00Z", ready = "False")

  @Test
  fun aChallengeThatFailedIsToldBeforeOneStillTried() {
    val tried = challenge("tv.lab", "pending", "connection refused")
    assertEquals("tv.lab, HTTP-01: connection refused", CertManagerAcme.reason(waiting, listOf(tried)))
    val failed = challenge("tv.lab", "invalid", "no TXT record", type = "DNS-01", wildcard = true)
    assertEquals("*.tv.lab, DNS-01: no TXT record", CertManagerAcme.reason(waiting, listOf(tried, failed)))
    assertEquals(Trouble("*.tv.lab, DNS-01: no TXT record", failing = true), CertManagerPages.certificateTrouble(waiting, now, listOf(tried, failed))?.en())
  }

  @Test
  fun aChallengeOfAnotherCertificateSaysNothingOfThisOne() {
    val others = listOf(challenge("tv.lab", "pending", "x", issuer = "staging"), challenge("tv.lab", "pending", "x", namespace = "shop"), challenge("other.lab", "pending", "x"))
    assertNull(CertManagerAcme.reason(waiting, others))
    assertNull("one that passed holds nothing back", CertManagerAcme.reason(waiting, listOf(challenge("tv.lab", "valid", "Successfully authorized domain"))))
    val again = listOf(challenge("tv.lab", "invalid", "old"), challenge("tv.lab", "pending", "new", at = "2026-12-05T11:30:00Z"))
    assertEquals("the last one counts", "tv.lab, HTTP-01: new", CertManagerAcme.reason(waiting, again))
  }

  @Test
  fun theNamesOfACertificateBeingIssuedOpenTheirChallenge() {
    val page = CertManagerPages.certificate(waiting, now, CertManagerPages.Issuance("tv-7", listOf(challenge("tv.lab", "pending", "connection refused")))).en()
    assertEquals("tv.lab, HTTP-01: connection refused", page.problem)
    assertEquals(listOf("tv.lab" to "HTTP-01 · pending", "*.tv.lab" to null), page.entries.map { it.title to it.detail })
    assertEquals(Ref("Challenge", "media", "tv.lab-2026-12-05T11:00:00Z", "acme.cert-manager.io"), page.entries.first().target)
    assertEquals("request" to Ref("CertificateRequest", "media", "tv-7", "cert-manager.io"), page.links.last())
  }

  private fun failedTimes(count: Int, notAfter: String, renewal: String) =
    certificate(notAfter, renewal, extra = """,{"type":"Issuing","status":"False","reason":"Failed","message":"rate limited"}""").let { c ->
      JsonObject(c + ("status" to JsonObject(c.getValue("status").jsonObject + ("failedIssuanceAttempts" to JsonPrimitive(count)))))
    }

  @Test
  fun aRenewalThatKeepsFailingIsToldWeeksBeforeTheEnd() {
    val renewal = "2026-12-05T06:00:00Z"
    assertNull("a first refusal is tried again", CertManagerPages.certificateTrouble(failedTimes(1, "2027-01-04T12:00:00Z", renewal), now))
    val twice = failedTimes(2, "2027-01-04T12:00:00Z", renewal)
    assertEquals(Trouble("Renewal failed 2 times, expires in 30 d: rate limited", failing = false), CertManagerPages.certificateTrouble(twice, now)?.en())
    assertEquals("Not renewed", CertManagerPages.certificate(twice, now).en().headline)
  }

  @Test
  fun aRenewalNobodyStartsIsToldAfterADay() {
    assertNull(CertManagerPages.certificateTrouble(certificate("2027-01-04T12:00:00Z", "2026-12-04T13:00:00Z"), now))
    assertEquals(Trouble("Expires in 30 d, not renewed", failing = false), CertManagerPages.certificateTrouble(certificate("2027-01-04T12:00:00Z", "2026-12-04T11:00:00Z"), now)?.en())
  }

  @Test
  fun anExpiredCertificateSaysWhyItWasNotRenewed() {
    val over = failedTimes(9, "2026-12-03T12:00:00Z", "2026-11-03T12:00:00Z")
    assertEquals(Trouble("Expired 2 d ago: rate limited", failing = true), CertManagerPages.certificateTrouble(over, now)?.en())
    val page = CertManagerPages.certificate(over, now).en()
    assertEquals("Expired 2 d ago" to "rate limited", page.headline to page.problem)
  }

  @Test
  fun aChallengeSaysWhereItsProofIsLookedFor() {
    val http = CertManagerAcme.challenge(challenge("tv.lab", "pending", "connection refused")).en()
    assertEquals("Pending" to "connection refused", http.headline to http.problem)
    assertEquals("http://tv.lab/.well-known/acme-challenge/tok", http.rows.first { it.first == "Looked for at" }.second)
    assertEquals(listOf(Ref("Order", "media", "tv-1", "acme.cert-manager.io"), Ref("ClusterIssuer", null, "letsencrypt", "cert-manager.io")), http.links.map { it.second })
    val dns = CertManagerAcme.challenge(challenge("tv.lab", "valid", "Successfully authorized domain", type = "DNS-01", wildcard = true)).en()
    assertEquals("Passed" to null, dns.headline to dns.problem)
    assertEquals("_acme-challenge.tv.lab", dns.rows.first { it.first == "TXT record" }.second)
    assertEquals("*.tv.lab", dns.rows.first { it.first == "Hostname" }.second)
  }
}
