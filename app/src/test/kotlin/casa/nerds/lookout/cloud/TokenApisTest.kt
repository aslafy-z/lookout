package casa.nerds.lookout.cloud

import casa.nerds.lookout.text.en
import java.time.Instant
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** DigitalOcean's and Rancher's APIs, with answers shaped as their API references show them. */
class TokenApisTest {
  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun take() = server.takeRequest(10, TimeUnit.SECONDS) ?: throw AssertionError("no request reached the server")

  private val base
    get() = server.url("").toString().trimEnd('/')

  @Test
  fun digitalOceanGivesTheClustersTokenAsDoctlReadsIt() {
    server.enqueue(
      MockResponse(
        body =
          """{"server":"https://bd5f5959-5e1e-4205-a714-a914373942af.k8s.ondigitalocean.com","certificate_authority_data":"LS0tLS1CRUdJTi","client_certificate_data":null,"client_key_data":null,"token":"dop_v1_cluster","expires_at":"2026-12-14T10:00:00Z"}"""
      )
    )
    val api = DigitalOceanApi(OkHttpClient(), base)
    assertEquals("dop_v1_cluster" to Instant.parse("2026-12-14T10:00:00Z").epochSecond, api.clusterToken("dop_v1_api", "bd5f5959-5e1e-4205-a714-a914373942af"))
    val request = take()
    assertEquals("/v2/kubernetes/clusters/bd5f5959-5e1e-4205-a714-a914373942af/credentials", request.target)
    assertEquals("Bearer dop_v1_api", request.headers["Authorization"])

    server.enqueue(MockResponse(code = 401, body = """{"id":"Unauthorized","message":"Unable to authenticate you"}"""))
    assertThrows(CredentialsRefused::class.java) { api.clusterToken("dop_v1_bad", "bd5f5959") }
    server.enqueue(MockResponse(code = 404, body = """{"id":"not_found","message":"The resource you requested could not be found."}"""))
    assertThrows(CredentialsRefused::class.java) { api.clusterToken("dop_v1_api", "gone") }
  }

  @Test
  fun digitalOceanNamesTheAccount() {
    server.enqueue(MockResponse(body = """{"account":{"droplet_limit":25,"email":"sammy@digitalocean.com","uuid":"b6fr89dbf6d9156cace5f3c78dc9851d957381ef","email_verified":true,"status":"active"}}"""))
    assertEquals("sammy@digitalocean.com", DigitalOceanApi(OkHttpClient(), base).accountEmail("dop_v1_api"))
    server.enqueue(MockResponse(code = 403, body = "{}"))
    assertNull(DigitalOceanApi(OkHttpClient(), base).accountEmail("dop_v1_api"))
  }

  @Test
  fun rancherSaysWhoseKeyItIs() {
    server.enqueue(MockResponse(body = """{"type":"collection","resourceType":"user","data":[{"id":"u-x7k2p","type":"user","username":"ada","name":"Ada"}]}"""))
    assertEquals("ada", RancherApi(OkHttpClient()).owner(base, "token-abcde:secret"))
    val request = take()
    assertEquals("/v3/users?me=true", request.target)
    assertEquals("Bearer token-abcde:secret", request.headers["Authorization"])
    server.enqueue(MockResponse(code = 401, body = """{"type":"error","status":"401","message":"must authenticate"}"""))
    assertThrows(CredentialsRefused::class.java) { RancherApi(OkHttpClient()).owner(base, "token-abcde:wrong") }
  }

  @Test
  fun aKeyScopedToTheClusterIsCheckedOnTheCluster() {
    // Rancher refuses a key scoped to a cluster anywhere but under that cluster's address.
    server.enqueue(MockResponse(code = 401, body = """{"type":"error","status":"401","message":"clusterID does not match"}"""))
    server.enqueue(MockResponse(body = """{"kind":"APIVersions","versions":["v1"]}"""))
    assertNull(RancherApi(OkHttpClient()).owner(base, "token-scope:secret", "c-m-abcd1234"))
    assertEquals("/v3/users?me=true", take().target)
    val cluster = take()
    assertEquals("/k8s/clusters/c-m-abcd1234/api", cluster.target)
    assertEquals("Bearer token-scope:secret", cluster.headers["Authorization"])

    // An answer without a word says as little of the key.
    server.enqueue(MockResponse(code = 404, body = "{}"))
    server.enqueue(MockResponse(body = """{"kind":"APIVersions","versions":["v1"]}"""))
    assertNull(RancherApi(OkHttpClient()).owner(base, "token-scope:secret", "c-m-abcd1234"))

    // A wrong key is refused at both, and Rancher's first answer is what the person reads.
    server.enqueue(MockResponse(code = 401, body = """{"type":"error","status":"401","message":"must authenticate"}"""))
    server.enqueue(MockResponse(code = 401, body = """{"type":"error","status":"401","message":"must authenticate"}"""))
    val refused = assertThrows(CredentialsRefused::class.java) { RancherApi(OkHttpClient()).owner(base, "token-scope:wrong", "c-m-abcd1234") }
    assertEquals("The Rancher API key check was refused: must authenticate", refused.en())
  }
}
