package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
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
        .jsonObject,
      emptyList(),
      now,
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

  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun asked(name: String, user: String, at: String, status: String = "{}", signer: String = SigningRequests.KUBELET_SERVING) =
    """{"metadata":{"name":"$name","creationTimestamp":"$at"},"spec":{"username":"$user","signerName":"$signer"},"status":$status}"""

  private fun waiting(vararg requests: String) = SigningRequests.waiting(requests.map { Json.parseToJsonElement(it).jsonObject }, now)

  @Test
  fun theRequestsOfOneMachineThatWaitAreOneItem() {
    val items =
      waiting(
        asked("csr-3", "system:node:worker-1", "2026-12-24T11:58:00Z"),
        asked("csr-9", "system:node:worker-2", "2026-12-24T11:00:00Z"),
        asked("csr-1", "system:node:worker-1", "2026-12-24T09:00:00Z"),
        asked("csr-2", "system:node:worker-1", "2026-12-24T09:15:00Z"),
      )
    assertEquals(
      listOf(
        AttentionItem.WaitingRequest("system:node:worker-1", SigningRequests.KUBELET_SERVING, "csr-3", 3, "2026-12-24T09:00:00Z"),
        AttentionItem.WaitingRequest("system:node:worker-2", SigningRequests.KUBELET_SERVING, "csr-9", 1, "2026-12-24T11:00:00Z"),
      ),
      items,
    )
    assertEquals(Severity.WARN, items.first().severity)
  }

  @Test
  fun thePageOfOneThatWaitsLongSaysWhatIsMissedAndNamesTheOthers() {
    val old = asked("csr-1", "system:node:worker-1", "2026-12-24T09:00:00Z")
    val all =
      listOf(
        old,
        asked("csr-2", "system:node:worker-1", "2026-12-24T11:58:00Z"),
        asked("csr-3", "system:node:worker-1", "2026-12-24T09:15:00Z"),
        asked("csr-4", "system:node:worker-1", "2026-12-24T09:15:00Z", signer = "kubernetes.io/kube-apiserver-client-kubelet"),
        asked("csr-5", "system:node:worker-1", "2026-12-24T09:15:00Z", status = conditions("Approved") + "}"),
        asked("csr-6", "system:node:worker-2", "2026-12-24T09:15:00Z"),
      )
    fun page(request: String, all: List<String>) = SigningRequests.page(Json.parseToJsonElement(request).jsonObject, all.map { Json.parseToJsonElement(it).jsonObject }, now)
    val page = page(old, all)
    assertEquals("Waiting for approval", page.headline?.en())
    assertEquals("3 certificate requests not approved, the first for 3 h\nThe machine needs it to give its logs and metrics", page.problem?.en())
    assertEquals(PageHealth.WARN, page.health)
    fun other(name: String, age: String) = EntryEn(name, age, target = Ref("CertificateSigningRequest", null, name, "certificates.k8s.io"))
    assertEquals(listOf("Its other requests that wait" to listOf(other("csr-2", "2 min ago"), other("csr-3", "2 h ago"))), page.en().lists)
    val person = page(asked("maya", "maya", "2026-12-24T09:00:00Z", signer = "kubernetes.io/kube-apiserver-client"), emptyList())
    assertEquals("Certificate request not approved for 3 h", person.problem?.en())
    val young = page(asked("maya", "maya", "2026-12-24T11:55:00Z"), emptyList())
    assertEquals(PageHealth.PENDING, young.health)
    assertNull(young.problem)
  }

  @Test
  fun aRequestDecidedOnOrJustMadeDoesNotWait() {
    val old = "2026-12-24T09:00:00Z"
    val items =
      waiting(
        asked("a", "maya", old, conditions("Approved") + "}"),
        asked("b", "maya", old, conditions("Denied") + "}"),
        asked("c", "maya", old, conditions("Failed") + "}"),
        asked("d", "system:node:worker-3", "2026-12-24T11:55:00Z"),
      )
    assertEquals(emptyList<AttentionItem.WaitingRequest>(), items)
  }

  @Test
  fun aClusterThatRefusesTheListTellsNothingAndAFailureIsOne() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    var answer = MockResponse(body = """{"items":[${asked("csr-1", "maya", "2026-12-24T09:00:00Z")}]}""")
    server.dispatcher = { r -> if (r.url.encodedPath == "/apis/certificates.k8s.io/v1/certificatesigningrequests") answer else throw AssertionError("unexpected ${r.target}") }
    assertEquals(listOf("csr-1"), SigningRequests.read(kube, now).map { it.request })
    answer = MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
    assertEquals(emptyList<AttentionItem.WaitingRequest>(), SigningRequests.read(kube, now))
    answer = MockResponse(code = 500, body = """{"kind":"Status","code":500}""")
    assertEquals(500, runCatching { SigningRequests.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }

  @Test
  fun thePageReadsTheOthersWhileItWaitsOnly() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    var reads = 0
    server.dispatcher = {
      reads++
      MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
    }
    suspend fun page(request: String) = SigningRequests.page(kube, Json.parseToJsonElement(request).jsonObject, now)
    assertEquals(listOf(listOf("CertificateSigningRequest")), page(asked("csr-1", "maya", "2026-12-24T09:00:00Z")).lists.map { it.unread })
    assertEquals(emptyList<EntryList>(), page(asked("csr-1", "maya", "2026-12-24T09:00:00Z", conditions("Approved") + "}")).lists)
    assertEquals(1, reads)
  }
}
