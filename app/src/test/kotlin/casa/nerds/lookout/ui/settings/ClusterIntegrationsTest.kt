package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.MetricsGap
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class ClusterIntegrationsTest {

  private val argo = Integration(IntegrationKind.ARGO_CD, raw("argoproj.io"))
  private val ceph = Integration(IntegrationKind.ROOK_CEPH, raw("ceph.rook.io"))
  private val certManager = Integration(IntegrationKind.CERT_MANAGER, raw("cert-manager.io"))
  private val talos = Integration(IntegrationKind.TALOS, raw("Talos"))

  private fun known(cluster: String?, found: List<Integration>?, disabled: Set<String> = emptySet(), problem: ReadFailure? = null, nodesRead: Boolean = true) =
    Integrations.Known(cluster, found, disabled, problem, nodesRead)

  @Test
  fun anotherClustersPageListsNothingOfTheClusterInUse() {
    assertEquals(ClusterIntegrations.NotInUse, ClusterIntegrations.of("b", inUse = "a", known("a", listOf(argo, ceph))))
    assertEquals(ClusterIntegrations.NotInUse, ClusterIntegrations.of("b", inUse = null, known(null, null)))
  }

  @Test
  fun justPutInUseTheClusterWaitsForItsOwnIntegrations() {
    // Selected, while discovery still holds what the cluster used before had.
    assertEquals(ClusterIntegrations.Looking(null), ClusterIntegrations.of("b", inUse = "b", known("a", listOf(argo, ceph), problem = ReadFailure.of(java.net.SocketTimeoutException("timeout")))))
    assertEquals(ClusterIntegrations.Looking(null), ClusterIntegrations.of("b", inUse = "b", known("b", null)))
    val forbidden = ReadFailure.of(KubeApiException(403, "forbidden"))
    assertEquals(ClusterIntegrations.Looking(forbidden), ClusterIntegrations.of("b", inUse = "b", known("b", null, problem = forbidden)))
  }

  @Test
  fun theClusterInUseListsItsIntegrationsWithItsSwitchesAndViews() {
    val shown = ClusterIntegrations.of("a", inUse = "a", known("a", listOf(talos, argo, ceph, certManager), disabled = setOf(ceph.id))) as ClusterIntegrations.Found
    assertEquals(listOf(talos, argo, ceph, certManager), shown.all)
    assertEquals(listOf(argo, ceph, certManager), shown.rows.map { it.integration })
    assertEquals(listOf(true, false, true), shown.rows.map { it.enabled })
    // A view is opened only while its integration is on, and cert-manager adds none.
    assertEquals(listOf(ArgoAppsKey, null, null), shown.rows.map { it.view?.key })
    assertEquals(ClusterIntegrations.Found(emptyList(), emptyList(), null, nodesRead = true), ClusterIntegrations.of("a", inUse = "a", known("a", emptyList())))
  }

  @Test
  fun aViewFollowsTheSwitchesOfTheClusterShown() {
    val on = ClusterIntegrations.of("a", inUse = "a", known("a", listOf(ceph))) as ClusterIntegrations.Found
    assertEquals(CephKey, on.rows.single().view?.key)
  }

  @Test
  fun talosIsToldOnlyOnceANodeReportsIt() {
    assertEquals(true, ClusterIntegrations.of("a", inUse = "a", known("a", listOf(talos, argo))).talos)
    assertEquals(false, ClusterIntegrations.of("a", inUse = "a", known("a", listOf(argo))).talos)
    // Nothing is said of Talos while discovery has not answered, nor of a cluster not in use.
    assertEquals(false, ClusterIntegrations.of("a", inUse = "a", known("a", null)).talos)
    assertEquals(false, ClusterIntegrations.of("b", inUse = "a", known("a", listOf(talos))).talos)
  }

  @Test
  fun aTalosconfigIsOfferedWhileTheNodesCannotBeRead() {
    val down = ReadFailure.of(java.net.ConnectException("refused"))
    // Added while its API is down: discovery read nothing, so nothing says it is not Talos.
    assertEquals(true, ClusterIntegrations.of("a", inUse = "a", known("a", null, problem = down, nodesRead = false)).mayRunTalos)
    // The API groups answer but the nodes may not be listed.
    assertEquals(true, ClusterIntegrations.of("a", inUse = "a", known("a", listOf(argo), nodesRead = false)).mayRunTalos)
    assertEquals(true, ClusterIntegrations.of("a", inUse = "a", known("a", listOf(talos, argo))).mayRunTalos)
    // Nodes read once and none runs Talos: the app knows, even with the API down since.
    assertEquals(false, ClusterIntegrations.of("a", inUse = "a", known("a", listOf(argo), problem = down)).mayRunTalos)
    // Nothing while discovery has not answered, nor for a cluster not in use.
    assertEquals(false, ClusterIntegrations.of("a", inUse = "a", known("a", null, nodesRead = false)).mayRunTalos)
    assertEquals(false, ClusterIntegrations.of("b", inUse = "a", known("a", null, problem = down, nodesRead = false)).mayRunTalos)
  }

  @Test
  fun aClusterWithNoMetricsStoreSaysWhy() {
    val gap = MetricsGap(12, emptyList())
    val shown = ClusterIntegrations.of("a", inUse = "a", known("a", listOf(argo)).copy(gap = gap)) as ClusterIntegrations.Found
    assertEquals(gap, shown.gap)
  }
}
