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
  fun cephClustersOpenTheCephScreen() {
    assertEquals(CephKey, integrationScreen(ObjectKey("CephCluster", "rook-ceph", "rook-ceph", "ceph.rook.io")))
  }

  @Test
  fun builtInKindsStayGeneric() {
    assertNull(integrationScreen(ObjectKey("Deployment", "media", "jellyfin")))
  }
}
