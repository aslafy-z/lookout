package casa.nerds.lookout.navigation

import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.integrations.HelmObject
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
    assertEquals(AlertsKey, integrationScreen(ObjectKey("VMAlertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    // The Prometheus operator's Alertmanager has its own page.
    assertNull(integrationScreen(ObjectKey("Alertmanager", "monitoring", "main", "monitoring.coreos.com")))
    assertEquals(AlertsKey, integrationScreen(ObjectKey("VMAlertmanager", "monitoring", "main")))
  }

  @Test
  fun kindsOfTheSameNameInAnotherGroupStayGeneric() {
    assertNull(integrationScreen(ObjectKey("Alertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    assertNull(integrationScreen(ObjectKey("AppProject", "default", "x", "example.com")))
    assertNull(integrationScreen(ObjectKey("CephBlockPool", "default", "x", "example.com")))
  }

  @Test
  fun helmReleasesOpenTheirPage() {
    assertEquals(HelmReleaseKey("helm-demo", "shop"), integrationScreen(ObjectKey("Release", "helm-demo", "shop", "helm.sh")))
    assertEquals(HelmReleasesKey, integrationScreen(ObjectKey("Release", null, "shop", "helm.sh")))
  }

  @Test
  fun aKindCalledReleaseOfAnotherGroupOrOfNoneStaysGeneric() {
    assertNull(integrationScreen(ObjectKey("Release", "apps", "shop")))
    assertNull(integrationScreen(ObjectKey("Release", "apps", "shop", "example.com")))
    assertNull(integrationScreen(ObjectKey("HelmRelease", "apps", "shop", "helm.toolkit.fluxcd.io")))
  }

  @Test
  fun objectsOfAHelmManifestOpenWhereTheirKindIsKnown() {
    val catalog =
      ApiCatalog(
        listOf(
          ApiKind(ResourceType("Deployment", "apps", "v1", "deployments", namespaced = true), "deployment", emptyList()),
          ApiKind(ResourceType("ClusterRole", "rbac.authorization.k8s.io", "v1", "clusterroles", namespaced = false), "clusterrole", emptyList()),
          ApiKind(ResourceType("Certificate", "cert-manager.io", "v1", "certificates", namespaced = true), "certificate", emptyList()),
        )
      )
    // A namespaced object the manifest gives no namespace is in the release's.
    assertEquals(ObjectKey("Deployment", "helm-demo", "shop"), helmObjectKey(HelmObject("apps/v1", "Deployment", null, "shop"), "helm-demo", catalog))
    assertEquals(ObjectKey("Deployment", "other", "shop"), helmObjectKey(HelmObject("apps/v1", "Deployment", "other", "shop"), "helm-demo", catalog))
    assertEquals(ObjectKey("ClusterRole", null, "shop", "rbac.authorization.k8s.io"), helmObjectKey(HelmObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "shop"), "helm-demo", catalog))
    assertEquals(ObjectKey("Certificate", "helm-demo", "tls", "cert-manager.io"), helmObjectKey(HelmObject("cert-manager.io/v1", "Certificate", null, "tls"), "helm-demo", catalog))
    // A kind the cluster does not serve opens nothing; without a catalog the built-in kinds still do.
    assertNull(helmObjectKey(HelmObject("example.com/v1", "Widget", null, "w"), "helm-demo", catalog))
    assertEquals(ObjectKey("ConfigMap", "helm-demo", "shop"), helmObjectKey(HelmObject("v1", "ConfigMap", null, "shop"), "helm-demo", null))
    assertNull(helmObjectKey(HelmObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "shop"), "helm-demo", null))
  }
}
