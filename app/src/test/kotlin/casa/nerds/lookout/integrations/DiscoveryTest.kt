package casa.nerds.lookout.integrations

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryTest {

  @Test
  fun findsTheLabStack() {
    val services =
      listOf(
        ServiceInfo("monitoring", "vmselect-vm-stack-victoria-metrics-k8s-stack", listOf(8481)),
        ServiceInfo("monitoring", "vminsert-vm-stack-victoria-metrics-k8s-stack", listOf(8480)),
        ServiceInfo("monitoring", "vmalert-vm-stack-victoria-metrics-k8s-stack", listOf(8080)),
        ServiceInfo("monitoring", "vmalertmanager-vm-stack-victoria-metrics-k8s-stack", listOf(9093, 9094)),
        ServiceInfo("monitoring", "vm-stack-prometheus-node-exporter", listOf(9100)),
        ServiceInfo("argo-system", "argocd-server", listOf(80, 443)),
      )
    val found = Discovery.fromServices(services)
    assertEquals(listOf(IntegrationKind.VICTORIA_METRICS, IntegrationKind.ALERTMANAGER, IntegrationKind.VMALERT), found.map { it.kind })
    assertEquals("/select/0/prometheus", found.first().pathPrefix)
    assertEquals(
      "/api/v1/namespaces/monitoring/services/vmselect-vm-stack-victoria-metrics-k8s-stack:8481/proxy/select/0/prometheus/api/v1/query",
      found.first().service!!.proxyPath(found.first().pathPrefix + "/api/v1/query"),
    )
  }

  @Test
  fun keepsOnePrometheusAndOneAlertmanagerPerNamespace() {
    val services =
      listOf(
        ServiceInfo("monitoring", "prometheus-operated", listOf(9090)),
        ServiceInfo("monitoring", "kube-prometheus-stack-prometheus", listOf(9090, 8080)),
        ServiceInfo("monitoring", "alertmanager-operated", listOf(9093)),
        ServiceInfo("monitoring", "kube-prometheus-stack-alertmanager", listOf(9093)),
        ServiceInfo("monitoring", "kube-prometheus-stack-operator", listOf(443)),
      )
    assertEquals(listOf(IntegrationKind.PROMETHEUS, IntegrationKind.ALERTMANAGER), Discovery.fromServices(services).map { it.kind })
  }

  @Test
  fun findsOperatorsByApiGroup() {
    val found = Discovery.fromGroups(setOf("argoproj.io", "ceph.rook.io", "apps", "cert-manager.io"))
    assertEquals(listOf(IntegrationKind.ARGO_CD, IntegrationKind.ROOK_CEPH, IntegrationKind.CERT_MANAGER), found.map { it.kind })
  }

  @Test
  fun findsTalosFromTheNodesOsImage() {
    val talos = Discovery.fromNodes(listOf("Talos (v1.14.7)", "Talos (v1.14.7)", "Ubuntu 24.04 LTS")).single()
    assertEquals(IntegrationKind.TALOS, talos.kind)
    assertEquals("2 of 3 machines run Talos v1.14.7", talos.detail)
    assertEquals(emptyList<Integration>(), Discovery.fromNodes(listOf("Ubuntu 24.04 LTS")))
  }
}
