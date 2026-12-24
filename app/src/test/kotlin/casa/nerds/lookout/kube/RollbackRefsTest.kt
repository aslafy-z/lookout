package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RollbackRefsTest {

  private fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

  private val server = FakeServer()
  private val asked = mutableListOf<String>()

  private fun volume(config: String, more: String = "") = """"volumes":[{"name":"conf","configMap":{"name":"$config"$more}},{"name":"tls","secret":{"secretName":"site-tls"}}]"""

  private fun spec(rest: String) = """{"containers":[{"name":"site","image":"nginx:1"}],$rest}"""

  /** A roll back of the Deployment site from the pod spec [now] to [then], in a cluster that has what [there] says of a path. */
  private suspend fun check(now: String, then: String, dryRun: Boolean = true, there: (String) -> Int): Sent {
    val template = { spec: String -> """"template":{"metadata":{"labels":{"app":"site"}},"spec":$spec}""" }
    server.dispatcher = { r ->
      when (val path = r.url.encodedPath) {
        "/apis/apps/v1/namespaces/web/replicasets/site-1" ->
          MockResponse(body = """{"metadata":{"name":"site-1","namespace":"web","annotations":{"deployment.kubernetes.io/revision":"1"},"ownerReferences":[{"uid":"d-1"}]},"spec":{${template(then)}}}""")
        "/api/v1/namespaces/web/resourcequotas", "/api/v1/namespaces/web/limitranges" -> MockResponse(body = """{"items":[]}""")
        "/apis/apps/v1/namespaces/web/deployments/site" -> MockResponse(body = """{"metadata":{"name":"site","namespace":"web","uid":"d-1"},"spec":{${template(now)}}}""")
        else -> {
          synchronized(asked) { asked += "${path.substringAfter("/web/")} ${r.headers["Accept"].orEmpty().substringBefore(';')} ${"PartialObjectMetadata" in r.headers["Accept"].orEmpty()}" }
          MockResponse(code = there(path), body = "{}")
        }
      }
    }
    return KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(WriteAction.Rollback("web", "site", "site-1", 2, emptyList(), 1, emptyList()), dryRun)
  }

  @Test
  fun anOlderRevisionWhoseConfigMapWasPrunedIsToldInTheCheck() = runTest {
    val sent = check(spec(volume("site-new")), spec(volume("site-old"))) { if (it.endsWith("site-old")) 404 else 200 }
    assertEquals("ConfigMap site-old is gone: the pods of this revision do not start without it.", sent.caution?.en())
    // What the pods of now read too is there: only the rest is asked for, without what it holds.
    assertEquals(listOf("configmaps/site-old application/json true"), asked)
  }

  @Test
  fun eachOneThatIsGoneIsNamed() = runTest {
    val env = """{"containers":[{"name":"site","envFrom":[{"configMapRef":{"name":"env-old"}}],"env":[{"name":"K","valueFrom":{"secretKeyRef":{"name":"key-old","key":"k"}}}]}]}"""
    val sent = check(spec(volume("site-new")), env) { 404 }
    assertEquals("ConfigMap env-old, Secret key-old are gone: the pods of this revision do not start without them.", sent.caution?.en())
  }

  @Test
  fun oneThatIsThereOrMayNotBeReadOrMayLackIsNotTold() = runTest {
    assertNull(check(spec(volume("site-new")), spec(volume("site-old"))) { 200 }.caution)
    assertNull(check(spec(volume("site-new")), spec(volume("site-old"))) { 403 }.caution)
    asked.clear()
    assertNull(check(spec(volume("site-new")), spec(volume("site-old", ""","optional":true"""))) { 404 }.caution)
    // A pull secret is not needed to start: the image may be there, or be public.
    assertNull(check(spec(volume("site-new")), spec(volume("site-new") + ""","imagePullSecrets":[{"name":"registry"}]""")) { 404 }.caution)
    assertEquals(emptyList<String>(), asked)
  }

  @Test
  fun theChangeItselfReadsNothingMore() = runTest {
    assertNull(check(spec(volume("site-new")), spec(volume("site-old")), dryRun = false) { 404 }.caution)
    assertEquals(emptyList<String>(), asked)
  }
}
