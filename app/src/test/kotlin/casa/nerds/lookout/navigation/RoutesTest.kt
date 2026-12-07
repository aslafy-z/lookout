package casa.nerds.lookout.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoutesTest {

  @Test
  fun argoApplicationsOpenTheAppScreen() {
    assertEquals(ArgoAppKey("argo-system", "media"), integrationScreen(ObjectKey("Application", "argo-system", "media", "argoproj.io")))
    assertEquals(ArgoAppKey("argo-system", "media"), integrationScreen(ObjectKey("Application", "argo-system", "media")))
  }

  @Test
  fun otherApplicationKindsStayGeneric() {
    assertNull(integrationScreen(ObjectKey("Application", "default", "x", "app.k8s.io")))
  }

  @Test
  fun aCephClusterOpensTheCephScreenOnIt() {
    assertEquals(CephClusterKey("rook-ceph"), integrationScreen(ObjectKey("CephCluster", "rook-ceph", "rook-ceph", "ceph.rook.io")))
    assertEquals(CephClusterKey("ceph-lab"), integrationScreen(ObjectKey("CephCluster", "ceph-lab", "lab")))
    assertEquals(CephKey, integrationScreen(ObjectKey("CephCluster", null, "rook-ceph")))
  }

  @Test
  fun builtInKindsStayGeneric() {
    assertNull(integrationScreen(ObjectKey("Deployment", "media", "jellyfin")))
  }

  @Test
  fun cephPoolsFilesystemsAndObjectStoresOpenTheirPage() {
    for (kind in listOf("CephBlockPool", "CephFilesystem", "CephObjectStore")) {
      assertEquals(kind, CephPoolKey(kind, "rook-ceph", "safe-fast"), integrationScreen(ObjectKey(kind, "rook-ceph", "safe-fast", "ceph.rook.io")))
      assertEquals(kind, CephPoolKey(kind, "rook-ceph", "safe-fast"), integrationScreen(ObjectKey(kind, "rook-ceph", "safe-fast")))
      assertEquals(kind, CephKey, integrationScreen(ObjectKey(kind, null, "safe-fast")))
    }
  }

  @Test
  fun argoApplicationSetsAndProjectsOpenTheAppList() {
    assertEquals(ArgoAppsKey, integrationScreen(ObjectKey("ApplicationSet", "argo-system", "tenants", "argoproj.io")))
    assertEquals(ArgoAppsKey, integrationScreen(ObjectKey("AppProject", "argo-system", "default", "argoproj.io")))
    assertEquals(ArgoAppsKey, integrationScreen(ObjectKey("AppProject", "argo-system", "default")))
  }

  @Test
  fun alertmanagersOpenTheAlerts() {
    assertEquals(AlertsKey, integrationScreen(ObjectKey("Alertmanager", "monitoring", "main", "monitoring.coreos.com")))
    assertEquals(AlertsKey, integrationScreen(ObjectKey("VMAlertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    assertEquals(AlertsKey, integrationScreen(ObjectKey("VMAlertmanager", "monitoring", "main")))
  }

  @Test
  fun kindsOfTheSameNameInAnotherGroupStayGeneric() {
    assertNull(integrationScreen(ObjectKey("Alertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    assertNull(integrationScreen(ObjectKey("AppProject", "default", "x", "example.com")))
    assertNull(integrationScreen(ObjectKey("CephBlockPool", "default", "x", "example.com")))
  }
}
