package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.store.FakePrefs
import casa.nerds.lookout.testing.FakeServer
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A metrics store that does not say which clusters it holds, as on a slow link. */
class StoreUntoldTest {
  private val seen = FakePrefs()
  private val server = FakeServer()
  private val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)
  private val integrations = Integrations(FakePrefs(), seen)

  init {
    seen.edit().putString("a", """{"groups":[],"services":[{"namespace":"m","name":"mimir-query-frontend","ports":[8080],"labels":{"app.kubernetes.io/name":"mimir","app.kubernetes.io/component":"query-frontend"}}]}""").apply()
    integrations.use("a")
  }

  /** Discovers again, [store] being what the metrics store answers; every other read finds nothing. */
  private fun discover(store: () -> MockResponse) {
    server.dispatcher = { r -> if (r.url.encodedPath.endsWith("query_range")) store() else MockResponse(code = 404, body = "{}") }
    runBlocking { integrations.discover("a", client) }
  }

  private fun late(): MockResponse = throw SocketTimeoutException("timeout")

  private fun clusters(vararg names: String) =
    MockResponse(body = """{"status":"success","data":{"resultType":"matrix","result":[${names.joinToString { """{"metric":{"cluster":"$it"},"values":[[1782000000,"3"]]}""" }}]}}""")

  @Test
  fun aStoreThatDidNotAnswerIsUntoldUntilItDoes() {
    assertFalse("not asked yet", integrations.storeUntold.value)
    discover(::late)
    assertNull(integrations.storeClusters.value)
    assertTrue(integrations.storeUntold.value)
    discover { clusters("lab", "prod") }
    assertEquals(listOf("lab", "prod"), integrations.storeClusters.value?.clusters?.map { it.value })
    assertFalse(integrations.storeUntold.value)
  }

  @Test
  fun whatAStoreToldOnceHolds() {
    discover { clusters("lab", "prod") }
    discover(::late)
    assertEquals(2, integrations.storeClusters.value?.clusters?.size)
    assertFalse(integrations.storeUntold.value)
  }

  @Test
  fun aStoreTheCredentialsMayNotAskHasNoFigureToDoubt() {
    discover { MockResponse(code = 403, body = "{}") }
    assertFalse(integrations.storeUntold.value)
  }

  @Test
  fun anotherClusterOrTenantIsNotAskedYet() {
    discover(::late)
    integrations.setMimirTenant("blue")
    assertFalse(integrations.storeUntold.value)
    discover(::late)
    integrations.use("b")
    assertFalse(integrations.storeUntold.value)
  }
}
