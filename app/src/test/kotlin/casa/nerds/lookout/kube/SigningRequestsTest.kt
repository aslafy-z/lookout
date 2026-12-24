package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SigningRequestsTest {
  /** A PEM request for O=system:nodes, CN=system:node:worker-1, with worker-1 and 192.0.2.11 as its names. */
  private val request =
    "LS0tLS1CRUdJTiBDRVJUSUZJQ0FURSBSRVFVRVNULS0tLS0KTUlJQkhqQ0J4QUlCQURBMk1SVXdFd1lEVlFRS0RBeHplWE4wWlcwNmJtOWtaWE14SFRBYkJnTlZCQU1NRkhONQpjM1JsYlRwdWIyUmxPbmR2Y210bGNpMHhNRmt3RXdZSEtvWkl6ajBDQVFZSUtvWkl6ajBEQVFjRFFnQUUzU3dCCmtpRFMyN25vcmxtMXBqWFhhNVdzdUNWdVBWc1YzeXBFY0JyMGU2ZmRBenhNRlpuRjRYemRVellBdWtzc1ZlTHMKT1V3YXp2RWZtSFJPZEZTckw2QXNNQ29HQ1NxR1NJYjNEUUVKRGpFZE1Cc3dHUVlEVlIwUkJCSXdFSUlJZDI5eQphMlZ5TFRHSEJNQUFBZ3N3Q2dZSUtvWkl6ajBFQXdJRFNRQXdSZ0loQVA2ekExd2lqUk8yVjQzNDgxaUIyS1BRCjFlMjI5eEFrUUFCSXFtSUhuU04rQWlFQXk4UUIzaW1CNkJUMEdpRGJMR3FVZHBJQUZUUHpZMXYyaUVkejRlZ3EKRmJZPQotLS0tLUVORCBDRVJUSUZJQ0FURSBSRVFVRVNULS0tLS0K"

  private fun page(status: String = "{}", request: String = this.request, user: String = "system:node:worker-1"): KindPage =
    SigningRequests.page(
      Json.parseToJsonElement(
          """{"metadata":{"name":"csr-1"},"spec":{"request":"$request","signerName":"kubernetes.io/kubelet-serving","username":"$user","expirationSeconds":86400,"usages":["digital signature","server auth"]},"status":$status}"""
        )
        .jsonObject
    )

  private fun conditions(vararg types: String) = types.joinToString(prefix = """{"conditions":[""", postfix = "]") { """{"type":"$it","status":"True","reason":"Told","message":"$it by hand"}""" }

  @Test
  fun aRequestSaysWhoAsksAndForWhichNames() {
    val page = page()
    assertEquals(
      listOf(
        "Requested by" to "system:node:worker-1",
        "Common name" to "system:node:worker-1",
        "Groups" to "system:nodes",
        "Names" to "worker-1, 192.0.2.11",
        "Signer" to "kubernetes.io/kubelet-serving",
        "Usages" to "digital signature, server auth",
        "Duration" to "1 d",
      ),
      page.en().rows,
    )
    assertEquals(listOf("node" to Ref("Node", null, "worker-1")), page.en().links)
  }

  @Test
  fun aRequestNobodyDecidedOnWaits() {
    assertEquals("Waiting for approval", page().headline?.en())
    assertEquals(PageHealth.PENDING, page().health)
  }

  @Test
  fun aRequestSaysWhereItStands() {
    val approved = page(conditions("Approved") + "}")
    assertEquals("Approved, not issued yet", approved.headline?.en())
    assertEquals(PageHealth.PENDING, approved.health)
    val issued = page(conditions("Approved") + ""","certificate":"LS0t"}""")
    assertEquals("Issued", issued.headline?.en())
    assertNull(issued.health)
    val denied = page(conditions("Denied") + "}")
    assertEquals("Denied", denied.headline?.en())
    assertEquals("Told: Denied by hand", denied.problem?.en())
    val failed = page(conditions("Approved", "Failed") + "}")
    assertEquals("Failed", failed.headline?.en())
    assertEquals("Told: Failed by hand", failed.problem?.en())
    assertEquals(PageHealth.FAIL, failed.health)
  }

  @Test
  fun aRequestThatDoesNotReadStillSaysWhoAsks() {
    val page = page(request = "bm90IGEgcmVxdWVzdA==", user = "maya")
    assertEquals(listOf("Requested by", "Signer", "Usages", "Duration"), page.en().rows.map { it.first })
    assertEquals(emptyList<Pair<String, Ref>>(), page.en().links)
  }

  @Test
  fun theKindHasItsPage() {
    val obj = Json.parseToJsonElement("""{"metadata":{"name":"csr-1"},"spec":{}}""").jsonObject
    assertNotNull(ClusterPages.of(SigningRequests.GROUP, "CertificateSigningRequest", obj))
  }
}
