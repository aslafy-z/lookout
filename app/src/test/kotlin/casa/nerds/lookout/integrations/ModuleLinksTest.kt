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

  private companion object {
    /** The spec of a database as its webhook leaves one that asks for nothing. */
    const val INITDB = """{"bootstrap":{"initdb":{"database":"app","owner":"app"}}}"""
  }

  /** What is to make the Secret [name] of `storage`, by what cert-manager holds and CloudNativePG, with a database of this [spec]. */
  private fun makers(name: String, kind: String = "Secret", namespace: String = "storage", on: Boolean = true, spec: String = INITDB): List<Pair<String, Any>> {
    fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)
    val certificates = CertManagerLists(listOf(json("""{"metadata":{"namespace":"storage","name":"site"},"spec":{"secretName":"site-tls"}}""")))
    val databases = Databases(listOf(json("""{"metadata":{"namespace":"storage","name":"db"},"spec":$spec}""")))
    val read = { of: IntegrationKind ->
      when (of) {
        IntegrationKind.CERT_MANAGER -> ModuleRead.of(CertManagerModule, certificates, now)
        CloudNativePgModule.kind -> ModuleRead.of(CloudNativePgModule, databases, now)
        else -> null
      }
    }
    return IntegrationModules.makers(kind, namespace, name, { on }, read).map { it.said.en() to it.target }
  }

  @Test
  fun aSecretTheClusterLacksLinksToTheCertificateThatIsToFillIt() {
    assertEquals(listOf("certificate" to ObjectKey("Certificate", "storage", "site", "cert-manager.io")), makers("site-tls"))
  }

  @Test
  fun aSecretTheClusterLacksLinksToTheDatabaseThatIsToWriteIt() {
    val db = "PostgreSQL cluster" to ObjectKey("Cluster", "storage", "db", "postgresql.cnpg.io")
    for (name in listOf("db-app", "db-ca", "db-server", "db-replication")) assertEquals(name, listOf(db), makers(name))
    assertEquals(listOf(db), makers("db-superuser", spec = """{"enableSuperuserAccess":true}"""))
  }

  @Test
  fun aSecretTheDatabaseTakesFromElsewhereIsNotOneItWrites() {
    assertTrue("off unless asked for", makers("db-superuser").isEmpty())
    assertTrue(makers("db-superuser", spec = """{"enableSuperuserAccess":true,"superuserSecret":{"name":"admin"}}""").isEmpty())
    assertTrue(makers("db-app", spec = """{"bootstrap":{"initdb":{"database":"app","owner":"app","secret":{"name":"login"}}}}""").isEmpty())
    assertTrue("a replica", makers("db-app", spec = """{"replica":{"enabled":true},"bootstrap":{"recovery":{"database":"app","owner":"app"}}}""").isEmpty())
    assertTrue(makers("db-server", spec = """{"certificates":{"serverTLSSecret":"site"}}""").isEmpty())
  }

  @Test
  fun anotherObjectTheClusterLacksHasNoMaker() {
    assertTrue(makers("settings").isEmpty())
    assertTrue("the Secret of another database", makers("db-app-old").isEmpty())
    assertTrue(makers("site-tls", kind = "ConfigMap").isEmpty())
    assertTrue(makers("site-tls", namespace = "media").isEmpty())
    assertTrue("integrations turned off", makers("site-tls", on = false).isEmpty())
  }
}
