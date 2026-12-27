package casa.nerds.lookout.navigation

import casa.nerds.lookout.integrations.helmObjectKey
import casa.nerds.lookout.kube.NamespaceRules
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.integrations.HelmObject
import casa.nerds.lookout.kube.Right
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutesTest {

  @Test
  fun argoApplicationsOpenTheirObjectPage() {
    assertNull(integrationScreen(ObjectKey("Application", "argo-system", "media", "argoproj.io")))
    assertNull(integrationScreen(ObjectKey("Application", "argo-system", "media")))
    assertNull(integrationScreen(ObjectKey("Application", "default", "x", "app.k8s.io")))
  }

  @Test
  fun aCephClusterOpensItsObjectPage() {
    assertNull(integrationScreen(ObjectKey("CephCluster", "rook-ceph", "rook-ceph", "ceph.rook.io")))
    assertNull(integrationScreen(ObjectKey("CephCluster", "ceph-lab", "lab")))
  }

  @Test
  fun builtInKindsStayGeneric() {
    assertNull(integrationScreen(ObjectKey("Deployment", "media", "jellyfin")))
  }

  @Test
  fun cephPoolsFilesystemsAndObjectStoresOpenTheirObjectPage() {
    for (kind in listOf("CephBlockPool", "CephFilesystem", "CephObjectStore")) {
      assertNull(kind, integrationScreen(ObjectKey(kind, "rook-ceph", "safe-fast", "ceph.rook.io")))
      assertNull(kind, integrationScreen(ObjectKey(kind, "rook-ceph", "safe-fast")))
    }
  }

  @Test
  fun argoApplicationSetsOpenTheirObjectPage() {
    assertNull(integrationScreen(ObjectKey("ApplicationSet", "argo-system", "tenants", "argoproj.io")))
  }

  @Test
  fun argoProjectsOpenTheirObjectPage() {
    assertNull(integrationScreen(ObjectKey("AppProject", "argo-system", "default", "argoproj.io")))
    assertNull(integrationScreen(ObjectKey("AppProject", "argo-system", "default")))
  }

  @Test
  fun alertmanagersOpenTheirOwnPage() {
    assertNull(integrationScreen(ObjectKey("VMAlertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    assertNull(integrationScreen(ObjectKey("Alertmanager", "monitoring", "main", "monitoring.coreos.com")))
    assertNull(integrationScreen(ObjectKey("VMAlertmanager", "monitoring", "main")))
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

  @Test
  fun anObjectOutsideEveryNamespaceOpensWithARightOfItsOwn() {
    val catalog =
      ApiCatalog(
        listOf(
          ApiKind(ResourceType("PriorityClass", "scheduling.k8s.io", "v1", "priorityclasses", namespaced = false), "priorityclass", emptyList()),
          ApiKind(ResourceType("ClusterIssuer", "cert-manager.io", "v1", "clusterissuers", namespaced = false), "clusterissuer", emptyList()),
          ApiKind(ResourceType("Issuer", "cert-manager.io", "v1", "issuers", namespaced = true), "issuer", emptyList()),
        )
      )
    assertEquals(Right("get", "scheduling.k8s.io", "priorityclasses", "high"), rightToOpen(ObjectKey("PriorityClass", null, "high", "scheduling.k8s.io"), catalog))
    assertEquals(Right("get", "cert-manager.io", "clusterissuers", "acme"), rightToOpen(ObjectKey("ClusterIssuer", null, "acme", "cert-manager.io"), catalog))
    // The built-in kinds need no catalog.
    assertEquals(Right("get", "", "nodes", "node-1"), rightToOpen(ObjectKey("Node", null, "node-1"), null))
    assertEquals(Right("get", "", "persistentvolumes", "pv-1"), rightToOpen(ObjectKey("PersistentVolume", null, "pv-1"), catalog))
    assertNull("in a namespace", rightToOpen(ObjectKey("Service", "shop", "web"), catalog))
    assertNull("in a namespace its key does not give", rightToOpen(ObjectKey("Issuer", null, "acme", "cert-manager.io"), catalog))
    assertNull("its page tells what is in it", rightToOpen(ObjectKey("Namespace", null, "shop"), catalog))
    assertNull("another group's Node", rightToOpen(ObjectKey("Node", null, "node-1", "example.com"), catalog))
    assertNull("not known yet", rightToOpen(ObjectKey("PriorityClass", null, "high", "scheduling.k8s.io"), null))
  }

  @Test
  fun aViewerOfOneNamespaceDoesNotOpenItsMachines() {
    val held = NamespaceRules.parse("""{"status":{"incomplete":false,"resourceRules":[{"verbs":["get","list"],"apiGroups":[""],"resources":["pods"]}]}}""")
    val wide = NamespaceRules.parse("""{"status":{"incomplete":false,"resourceRules":[{"verbs":["get"],"apiGroups":[""],"resources":["nodes"]}]}}""")
    val right = rightToOpen(ObjectKey("Node", null, "node-1"), null)!!
    assertFalse(held.allows(right))
    assertTrue(wide.allows(right))
    assertTrue(NamespaceRules.UNKNOWN.allows(right))
  }
}
