package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the marks of an object link it to, through the modules. */
class ModuleLinksTest {

  private val now = Instant.parse("2026-12-23T10:00:00Z")
  private val helmMark = mapOf("meta.helm.sh/release-name" to "shop", "meta.helm.sh/release-namespace" to "apps")
  private val shop = HelmReleaseKey("apps", "shop")

  private fun marked(
    kind: String,
    group: String = "",
    raw: String = "{}",
    annotations: Map<String, String> = emptyMap(),
    on: Boolean = true,
    read: (IntegrationKind) -> ModuleRead? = { null },
  ): List<ModuleLink> =
    IntegrationModules.marked(MarkedObject(KubeClient.json.decodeFromString(JsonObject.serializer(), raw), kind, "storage", "x", emptyMap(), annotations), group, { on }, read)

  private fun helm(vararg names: String): ModuleRead =
    ModuleRead.of(HelmModule, HelmList(names.map { n -> HelmRevision("apps", n, 1, "deployed", null, HelmStorage.SECRET).let { HelmRelease(it, listOf(it)) } }, secretsDenied = false), now)

  @Test
  fun whatHelmInstalledLinksToItsReleaseOnceHelmStoresIt() = runTest {
    val link = marked("Deployment", "apps", annotations = helmMark).single()
    assertEquals("shop" to shop, link.name to link.target)
    assertEquals("the annotations outlive the release", IntegrationKind.HELM, link.check)
    assertTrue(IntegrationModules.holds(IntegrationKind.HELM, link.target) { helm("shop") })
    assertFalse(IntegrationModules.holds(IntegrationKind.HELM, link.target) { helm("other") })
    assertFalse("a list that cannot be read tells of none", IntegrationModules.holds(IntegrationKind.HELM, link.target) { null })
  }

  @Test
  fun theObjectThatStoresARevisionLinksToItsReleaseUnchecked() {
    val secret =
      """{"type":"helm.sh/release.v1","metadata":{"namespace":"apps","name":"sh.helm.release.v1.shop.v3","labels":{"owner":"helm","name":"shop","version":"3","status":"deployed"}}}"""
    val link = marked("Secret", raw = secret).single()
    assertEquals("shop v3" to shop, link.name to link.target)
    assertEquals(null, link.check)
  }

  @Test
  fun aReleaseIsNotLinkedWhileHelmIsTurnedOff() = assertTrue(marked("Deployment", "apps", annotations = helmMark, on = false).isEmpty())

  @Test
  fun aCephPoolLinksToTheClusterOfItsNamespace() {
    val clusters =
      listOf("other", "storage").map { ns -> KubeClient.json.decodeFromString(CephCluster.serializer(), """{"metadata":{"namespace":"$ns","name":"ceph-$ns"}}""") }
    val read = { kind: IntegrationKind -> if (kind == IntegrationKind.ROOK_CEPH) ModuleRead.of(RookCephModule, clusters, now) else null }
    val link = marked("CephBlockPool", Ceph.GROUP, read = read).single()
    assertEquals("Ceph cluster", link.said.en())
    assertEquals(ObjectKey("CephCluster", "storage", "ceph-storage", Ceph.GROUP), link.target)
    assertEquals("not read yet: the Ceph screen", CephKey, marked("CephBlockPool", Ceph.GROUP).single().target)
  }

  @Test
  fun otherObjectsLinkToNothing() {
    assertTrue(marked("CephCluster", Ceph.GROUP).isEmpty())
    assertTrue(marked("CephBlockPool", "example.com").isEmpty())
    assertTrue(marked("ConfigMap").isEmpty())
  }

  @Test
  fun aTlsSecretAndAnIngressLinkToTheirCertificate() = runTest {
    val site = ObjectKey("Certificate", "storage", "site-tls", "cert-manager.io")
    assertEquals(listOf("site-tls" to site), marked("Secret", annotations = mapOf("cert-manager.io/certificate-name" to "site-tls")).map { it.name to it.target })
    val ingress = """{"spec":{"tls":[{"hosts":["a"],"secretName":"site-tls"},{"hosts":["b"],"secretName":"site-tls"},{"hosts":["c"]}]}}"""
    assertEquals(listOf(site), marked("Ingress", "networking.k8s.io", ingress, mapOf("cert-manager.io/cluster-issuer" to "letsencrypt")).map { it.target })
    assertTrue("its Secret is made by hand", marked("Ingress", "networking.k8s.io", ingress).isEmpty())
    fun read(name: String) = ModuleRead.of(CertManagerModule, CertManagerLists(listOf(KubeClient.json.decodeFromString(JsonObject.serializer(), """{"metadata":{"namespace":"storage","name":"$name"}}"""))), now)
    assertTrue(IntegrationModules.holds(IntegrationKind.CERT_MANAGER, site) { read("site-tls") })
    assertFalse(IntegrationModules.holds(IntegrationKind.CERT_MANAGER, site) { read("other") })
  }
}
