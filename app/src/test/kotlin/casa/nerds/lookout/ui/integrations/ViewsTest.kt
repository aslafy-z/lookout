package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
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
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewsTest {

  private val argo = Integration(IntegrationKind.ARGO_CD, "argoproj.io")
  private val ceph = Integration(IntegrationKind.ROOK_CEPH, "ceph.rook.io")
  private val alertmanager = Integration(IntegrationKind.ALERTMANAGER, "", ServiceRef("monitoring", "vmalertmanager", 9093))
  private val certManager = Integration(IntegrationKind.CERT_MANAGER, "cert-manager.io")

  private fun node(name: String, ip: String, cp: Boolean) =
    KubeNode(NodeMeta(name, if (cp) mapOf("node-role.kubernetes.io/control-plane" to "") else emptyMap()), NodeSpec(), NodeStatus(addresses = listOf(NodeAddress("InternalIP", ip))))

  private fun app(sync: String, health: String) = ArgoApp(status = ArgoStatus(ArgoSync(sync), ArgoHealth(health)))

  @Test
  fun listsOneViewPerIntegrationInUseInAFixedOrder() {
    val views = Views.list(listOf(alertmanager, certManager, ceph, argo), emptySet(), EtcdKey("10.0.0.1"))
    assertEquals(listOf("Argo CD apps", "Ceph", "Alerts", "etcd"), views.map { it.title })
    assertEquals(listOf(ArgoAppsKey, CephKey, AlertsKey, EtcdKey("10.0.0.1")), views.map { it.key })
    assertTrue(views.all { it.status == null && !it.warn })
  }

  @Test
  fun leavesOutWhatIsTurnedOffOrNotFound() {
    assertEquals(listOf("Ceph"), Views.list(listOf(argo, ceph), setOf(argo.id), null).map { it.title })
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
  fun statusLinesTellWhatEachViewShows() {
    val facts =
      ViewFacts(
        apps = listOf(app("Synced", "Healthy"), app("Synced", "Healthy"), app("OutOfSync", "Healthy")),
        ceph = listOf(CephCluster(status = CephClusterStatus(ceph = CephHealth("HEALTH_OK", capacity = CephCapacity(bytesUsed = 43, bytesTotal = 100))))),
        alerts = listOf(AmAlert(), AmAlert(status = AmStatus(silencedBy = listOf("s1")))),
        etcdMembers = 3,
      )
    val views = Views.list(listOf(argo, ceph, alertmanager), emptySet(), EtcdKey(null), facts)
    assertEquals(listOf("2/3 synced", "OK · 43% full", "1 firing", "3 members"), views.map { it.status })
    assertEquals(listOf(true, false, true, false), views.map { it.warn })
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
}
