package casa.nerds.lookout.integrations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetricsGapTest {

  private fun service(name: String, vararg ports: Int) = ServiceInfo("monitoring", name, ports.toList())

  private fun near(vararg services: ServiceInfo) = MetricsGap.of(services.toList(), Discovery.fromServices(services.toList()))?.near?.map { it.kind to it.address }

  @Test
  fun aStoreDiscoveryDoesNotKnowHowToAskIsNear() {
    assertEquals(listOf(IntegrationKind.PROMETHEUS to "http://thanos-query.monitoring:10902"), near(service("thanos-query", 10901, 10902)))
    assertEquals(listOf(IntegrationKind.PROMETHEUS to "http://prometheus-web.monitoring:9091"), near(service("prometheus-web", 9091)))
    assertEquals(listOf(IntegrationKind.PROMETHEUS to "https://prometheus.monitoring:443"), near(service("prometheus", 443)))
    assertEquals(listOf(IntegrationKind.MIMIR to "http://cortex.monitoring:8080/prometheus"), near(service("cortex", 8080)))
    assertEquals(listOf(IntegrationKind.VICTORIA_METRICS to "http://my-vmselect.monitoring:80/select/0/prometheus"), near(service("my-vmselect", 80)))
  }

  @Test
  fun thePartsThatAnswerNoQueryAreNotNear() {
    val parts = listOf("prometheus-node-exporter", "prometheus-operator", "prometheus-alertmanager", "thanos-store", "kube-prometheus-stack-coredns", "prometheus-adapter", "web")
    val gap = MetricsGap.of(parts.map { service(it, 8443) }, emptyList())
    assertEquals(MetricsGap(parts.size, emptyList()), gap)
  }

  @Test
  fun aStoreFoundOrServicesNeverReadLeaveNoGap() {
    assertNull(near(service("prometheus-operated", 9090), service("thanos-query", 10902)))
    assertNull(MetricsGap.of(null, emptyList()))
    assertNull(MetricsGap.of(emptyList(), null))
    assertEquals(MetricsGap(0, emptyList()), MetricsGap.of(emptyList(), emptyList()))
  }

  @Test
  fun aFewAreEnough() {
    assertEquals(MetricsGap.MOST, near(*Array(5) { service("thanos-query-$it", 10902) })?.size)
  }
}
