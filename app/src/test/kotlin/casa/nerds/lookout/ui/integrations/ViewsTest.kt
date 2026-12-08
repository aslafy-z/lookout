package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoHealth
import casa.nerds.lookout.integrations.ArgoStatus
import casa.nerds.lookout.integrations.ArgoSync
import casa.nerds.lookout.integrations.CephCapacity
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.CephClusterStatus
import casa.nerds.lookout.integrations.CephHealth
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeAddress
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.NodeSystemInfo
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewsTest {

  private val argo = Integration(IntegrationKind.ARGO_CD, raw("argoproj.io"))
  private val ceph = Integration(IntegrationKind.ROOK_CEPH, raw("ceph.rook.io"))
  private val alertmanager = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "vmalertmanager", 9093))
  private val certManager = Integration(IntegrationKind.CERT_MANAGER, raw("cert-manager.io"))

  private fun node(name: String, ip: String, cp: Boolean, os: String = "") =
    KubeNode(
      NodeMeta(name, if (cp) mapOf("node-role.kubernetes.io/control-plane" to "") else emptyMap()),
      NodeSpec(),
      NodeStatus(addresses = listOf(NodeAddress("InternalIP", ip)), nodeInfo = NodeSystemInfo(osImage = os)),
    )

  private fun app(sync: String, health: String) = ArgoApp(status = ArgoStatus(ArgoSync(sync), ArgoHealth(health)))

  @Test
  fun listsOneViewPerIntegrationInUseInAFixedOrder() {
    val views = Views.list(listOf(alertmanager, certManager, ceph, argo), emptySet(), EtcdKey("10.0.0.1"))
    assertEquals(listOf("Argo CD apps", "Ceph", "Alerts", "etcd"), views.map { it.title.en() })
    assertEquals(listOf(ArgoAppsKey, CephKey, AlertsKey, EtcdKey("10.0.0.1")), views.map { it.key })
  }

  @Test
  fun leavesOutWhatIsTurnedOffOrNotFound() {
    assertEquals(listOf("Ceph"), Views.list(listOf(argo, ceph), setOf(argo.id), null).map { it.title.en() })
    assertEquals(emptyList<View>(), Views.list(listOf(certManager), emptySet(), null))
  }

  @Test
  fun etcdNeedsAPairedTalosconfigAndAControlPlane() {
    val nodes = listOf(node("worker", "10.0.0.9", cp = false), node("cp", "10.0.0.1", cp = true))
    assertEquals(EtcdKey("10.0.0.1"), Views.etcdKey(true, nodes))
    assertNull(Views.etcdKey(false, nodes))
    assertNull(Views.etcdKey(true, nodes.take(1)))
    assertNull(Views.etcdKey(true, null))
  }

  @Test
  fun etcdOpensThroughTheEndpointWhileTheNodesCannotBeRead() {
    assertEquals(EtcdKey(null), Views.etcdKey(true, null, unread = true))
    assertNull(Views.etcdKey(false, null, unread = true))
    // Nodes read before the API server went silent still name the control plane.
    assertEquals(EtcdKey("10.0.0.1"), Views.etcdKey(true, listOf(node("cp", "10.0.0.1", cp = true)), unread = true))
  }

  @Test
  fun etcdOpensThroughAControlPlaneThatRunsTalosWhenThereIsOne() {
    val nodes = listOf(node("other", "10.0.0.1", cp = true, os = "Debian GNU/Linux 13"), node("talos", "10.0.0.2", cp = true, os = "Talos (v1.14.6)"))
    assertEquals(EtcdKey("10.0.0.2"), Views.etcdKey(true, nodes))
    assertEquals(EtcdKey("10.0.0.1"), Views.etcdKey(true, nodes.take(1)))
  }

  @Test
  fun appsAndCephReadAsOneLineEach() {
    assertEquals(AppsLine(synced = 2, total = 3, warn = true), Views.apps(listOf(app("Synced", "Healthy"), app("Synced", "Healthy"), app("OutOfSync", "Healthy"))))
    val ceph = listOf(CephCluster(status = CephClusterStatus(ceph = CephHealth("HEALTH_OK", capacity = CephCapacity(bytesUsed = 43, bytesTotal = 100)))))
    assertEquals(CephLine("OK", 43, warn = false), Views.ceph(ceph))
  }

  @Test
  fun cephWarnsWhenNotHealthyAndSkipsAnUnknownFill() {
    val line = Views.ceph(listOf(CephCluster(status = CephClusterStatus(ceph = CephHealth("HEALTH_WARN")))))!!
    assertEquals("WARN", line.health)
    assertNull(line.fill)
    assertTrue(line.warn)
    assertNull(Views.ceph(emptyList()))
    assertFalse(Views.apps(listOf(app("Synced", "Healthy"))).warn)
  }

  @Test
  fun cephReadsTheClusterThatNeedsALookFirst() {
    val fine = CephCluster(status = CephClusterStatus(ceph = CephHealth("HEALTH_OK", capacity = CephCapacity(bytesUsed = 10, bytesTotal = 100))))
    val failing = CephCluster(status = CephClusterStatus(ceph = CephHealth("HEALTH_ERR", capacity = CephCapacity(bytesUsed = 90, bytesTotal = 100))))
    assertEquals(CephLine("ERR", 90, warn = true), Views.ceph(listOf(fine, failing)))
  }

  @Test
  fun helmHasAViewOnlyWhereItsReleasesCanBeRead() {
    val helm = Integration(IntegrationKind.HELM, raw("owner=helm"))
    assertEquals(listOf(HelmReleasesKey), Views.list(listOf(helm), emptySet(), null).map { it.key })
    assertEquals(emptyList<View>(), Views.list(listOf(helm.copy(unread = true)), emptySet(), null))
    assertEquals(emptyList<View>(), Views.list(listOf(helm), setOf(helm.id), null))
  }
}
