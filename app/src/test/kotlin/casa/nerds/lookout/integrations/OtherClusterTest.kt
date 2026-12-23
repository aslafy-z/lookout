package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.store.FakePrefs
import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The integrations of a cluster that is not the one in use, as a widget reads it. */
class OtherClusterTest {
  private val prefs = FakePrefs()
  private val seen = FakePrefs()
  private val server = FakeServer()
  private val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)
  private val integrations = Integrations(prefs, seen)

  private fun keep(cluster: String, autoscalerIn: String?) = seen.edit().putString(cluster, """{"groups":[],"autoscalerStatus":[${autoscalerIn?.let { "\"$it\"" }.orEmpty()}]}""").apply()

  private fun autoscaler(cluster: String) = runBlocking { integrations.of(cluster, client) }.active(IntegrationKind.CLUSTER_AUTOSCALER)?.namespace

  @Test
  fun aClusterIsReadThroughItsOwnIntegrations() {
    keep("a", null)
    keep("b", "scaling")
    integrations.use("a")
    assertNull(autoscaler("a"))
    assertEquals("scaling", autoscaler("b"))
    integrations.use("b")
    assertNull(autoscaler("a"))
    assertEquals("scaling", autoscaler("b"))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun whatIsReadOfAnotherClusterIsNeverKeptUnderTheOneInUse() {
    integrations.use("a")
    assertTrue(runCatching { autoscaler("b") }.isFailure)
    assertTrue(runCatching { runBlocking { integrations.discover("b", client) } }.isFailure)
    assertEquals(0, server.requestCount)
    assertEquals(emptyMap<String, Any?>(), seen.values.toMap())
    assertNull(integrations.found.value)
  }

  @Test
  fun aSwitchOfOneClusterTurnsNothingOffInAnother() {
    keep("a", "scaling")
    keep("b", "scaling")
    integrations.use("a")
    integrations.setEnabled(integrations.active(IntegrationKind.CLUSTER_AUTOSCALER)!!, false)
    assertNull(autoscaler("a"))
    assertEquals("scaling", autoscaler("b"))
  }

  @Test
  fun aStoreIsAskedAsTheTenantOfItsOwnCluster() {
    for (c in listOf("a", "b")) seen.edit().putString(c, """{"groups":[],"services":[{"namespace":"m","name":"mimir-query-frontend","ports":[8080],"labels":{"app.kubernetes.io/name":"mimir","app.kubernetes.io/component":"query-frontend"}}]}""").apply()
    prefs.edit().putString("mimir-tenant|b", "blue").apply()
    integrations.use("a")
    fun tenant(cluster: String) = runBlocking { integrations.of(cluster, client) }.metricsStore()!!.headers.values.single()
    assertEquals(Mimir.DEFAULT_TENANT, tenant("a"))
    assertEquals("blue", tenant("b"))
  }
}
