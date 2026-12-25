package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeAddress
import casa.nerds.lookout.kube.NodeCondition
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
import org.junit.Test

class ViewsTest {

  private val argo = Integration(IntegrationKind.ARGO_CD, raw("argoproj.io"))
  private val ceph = Integration(IntegrationKind.ROOK_CEPH, raw("ceph.rook.io"))
  private val alertmanager = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "vmalertmanager", 9093))
  private val certManager = Integration(IntegrationKind.CERT_MANAGER, raw("cert-manager.io"))

  private fun node(name: String, ip: String, cp: Boolean, os: String = "", ready: Boolean? = null) =
    KubeNode(
      NodeMeta(name, if (cp) mapOf("node-role.kubernetes.io/control-plane" to "") else emptyMap()),
      NodeSpec(),
      NodeStatus(
        addresses = listOf(NodeAddress("InternalIP", ip)),
        conditions = listOfNotNull(ready?.let { NodeCondition("Ready", if (it) "True" else "Unknown") }),
        nodeInfo = NodeSystemInfo(osImage = os),
      ),
    )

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
  fun aPageOfEtcdFollowsAControlPlaneToItsNewAddress() {
    val nodes = listOf(node("worker", "10.0.0.9", cp = false), node("cp", "10.0.0.2", cp = true))
    assertEquals("10.0.0.2", Views.etcdNow("10.0.0.1", nodes))
    assertEquals("still there", "10.0.0.2", Views.etcdNow("10.0.0.2", nodes))
    // The nodes are not read, no control plane is among them, or the talosconfig's endpoint was asked.
    assertEquals("10.0.0.1", Views.etcdNow("10.0.0.1", null))
    assertEquals("10.0.0.1", Views.etcdNow("10.0.0.1", nodes.take(1)))
    assertNull(Views.etcdNow(null, nodes))
  }

  @Test
  fun etcdOpensThroughAControlPlaneThatIsReady() {
    val talos = "Talos (v1.14.6)"
    val down = node("cp-1", "10.0.0.1", cp = true, os = talos, ready = false)
    val up = node("cp-2", "10.0.0.2", cp = true, os = talos, ready = true)
    assertEquals(EtcdKey("10.0.0.2"), Views.etcdKey(true, listOf(down, up)))
    assertEquals("none is ready: the first", EtcdKey("10.0.0.1"), Views.etcdKey(true, listOf(down, up.copy(status = up.status.copy(conditions = emptyList())))))
    val other = node("other", "10.0.0.3", cp = true, os = "Debian GNU/Linux 13", ready = true)
    assertEquals("a ready one without Talos answers nothing", EtcdKey("10.0.0.1"), Views.etcdKey(true, listOf(other, down)))
  }

  @Test
  fun helmHasAViewOnlyWhereItsReleasesCanBeRead() {
    val helm = Integration(IntegrationKind.HELM, raw("owner=helm"))
    assertEquals(listOf(HelmReleasesKey), Views.list(listOf(helm), emptySet(), null).map { it.key })
    assertEquals(emptyList<View>(), Views.list(listOf(helm.copy(unread = true)), emptySet(), null))
    assertEquals(emptyList<View>(), Views.list(listOf(helm), setOf(helm.id), null))
  }
}
