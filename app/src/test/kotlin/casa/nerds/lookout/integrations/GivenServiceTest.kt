package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.raw
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GivenServiceTest {
  private fun prometheus(typed: String) = GivenService.of(IntegrationKind.PROMETHEUS, typed)

  private fun given(kind: IntegrationKind, typed: String) = checkNotNull(GivenService.of(kind, typed))

  @Test
  fun anAddressIsTheOneThePodsUse() {
    val plain = GivenService(IntegrationKind.PROMETHEUS, ServiceRef("monitoring", "prom", 9090))
    assertEquals(plain, prometheus("prom.monitoring:9090"))
    assertEquals(plain, prometheus(" http://prom.monitoring.svc:9090/ "))
    assertEquals(plain, prometheus("http://prom.monitoring.svc.cluster.local:9090"))
    assertEquals(GivenService(IntegrationKind.PROMETHEUS, ServiceRef("monitoring", "prom", 443, https = true), "/a/b"), prometheus("https://prom.monitoring/a/b/"))
    assertEquals(80, prometheus("prom.monitoring")!!.service.port)
    assertEquals("a typed path wins over the usual one of Mimir", "/mimir", given(IntegrationKind.MIMIR, "gw.mimir/mimir").prefix)
    assertEquals(Mimir.PATH_PREFIX, given(IntegrationKind.MIMIR, "gw.mimir").prefix)
  }

  @Test
  fun whatWouldLeaveTheServiceIsNoAddress() {
    val refused = listOf("", "prom", "ftp://prom.monitoring", "prom.example.com", "prom.monitoring:0", "prom.monitoring:70000", "prom.monitoring/a?b=c", "prom.monitoring/../x", "prom.monitoring/%2e%2e", "a@prom.monitoring", "Prom.monitoring", "prom.monitoring /x")
    refused.forEach { assertNull(it, prometheus(it)) }
  }

  @Test
  fun theAddressShownIsTypedBackAsItself() {
    listOf("https://prom.monitoring:9090/x", "http://prom.monitoring:80").forEach {
      assertEquals(it, prometheus(it)!!.address)
      assertEquals(prometheus(it), prometheus(prometheus(it)!!.address))
    }
  }

  @Test
  fun itIsKeptAsItWasGiven() {
    val g = given(IntegrationKind.LOKI, "https://loki.logs:3100/loki-a")
    assertEquals(g, Json.decodeFromString(GivenService.serializer(), Json.encodeToString(GivenService.serializer(), g)))
  }

  @Test
  fun aGivenServiceStandsInThePlaceOfWhatWasFoundThere() {
    val found = Integration(IntegrationKind.PROMETHEUS, raw("found"), ServiceRef("monitoring", "prom", 9090), operated = true)
    val other = Integration(IntegrationKind.ALERTMANAGER, raw("found"), ServiceRef("monitoring", "am", 9093))
    val g = given(IntegrationKind.PROMETHEUS, "https://prom.monitoring:9090/x")
    val all = GivenService.into(listOf(other, found), listOf(g))
    assertEquals(listOf(g, null), all.map { it.given })
    assertEquals("an operator still runs it", listOf(true, false), all.map { it.operated })
    assertEquals("/api/v1/namespaces/monitoring/services/https:prom:9090/proxy/x/api/v1/query", all.first().let { it.service!!.proxyPath(it.pathPrefix + "/api/v1/query") })
    assertEquals(listOf(other, found), GivenService.into(listOf(other, found), emptyList()))
  }

  @Test
  fun chartsReadTheGivenStoreUntilItIsOff() {
    val vm = Integration(IntegrationKind.VICTORIA_METRICS, raw("found"), ServiceRef("m", "vmsingle", 8428))
    val all = GivenService.into(listOf(vm), listOf(given(IntegrationKind.PROMETHEUS, "prom.mesh:9090")))
    val mine = all.first()
    assertEquals(mine, MetricsStores.store(all, emptySet()))
    assertEquals(vm, MetricsStores.store(all, setOf(mine.id)))
    assertNull(MetricsStores.store(all, setOf(mine.id, vm.id)))
    // It neither starts off beside a VictoriaMetrics nor turns a Prometheus off.
    assertEquals(emptyList<Integration>(), MetricsStores.offAtFirst(all))
    val found = Integration(IntegrationKind.PROMETHEUS, raw("found"), ServiceRef("m", "prom", 9090))
    assertEquals(emptyList<Integration>(), MetricsStores.offAtFirst(GivenService.into(listOf(found), listOf(given(IntegrationKind.MIMIR, "gw.mimir")))))
  }
}
