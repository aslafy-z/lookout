package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.integrationScreen
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownVersionsTest {

  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  /** HelmRelease served at v3 (preferred, unknown to Lookout), v2 and v2beta2; Argo CD Applications and ApplicationSets at v1 only; a kind served only at the group's older version. */
  private val catalog =
    ApiCatalog(
      ApiCatalog.fromAggregated(
        json(
          """
          {"kind":"APIGroupDiscoveryList","items":[
            {"metadata":{"name":"helm.toolkit.fluxcd.io"},"versions":[
              {"version":"v3","resources":[{"resource":"helmreleases","responseKind":{"kind":"HelmRelease"},"scope":"Namespaced","verbs":["list"]}]},
              {"version":"v2","resources":[{"resource":"helmreleases","responseKind":{"kind":"HelmRelease"},"scope":"Namespaced","verbs":["list"]}]},
              {"version":"v2beta2","resources":[{"resource":"helmreleases","responseKind":{"kind":"HelmRelease"},"scope":"Namespaced","verbs":["list"]},
                {"resource":"oldthings","responseKind":{"kind":"OldThing"},"scope":"Namespaced","verbs":["list"]}]}
            ]},
            {"metadata":{"name":"argoproj.io"},"versions":[
              {"version":"v1","resources":[{"resource":"applications","responseKind":{"kind":"Application"},"scope":"Namespaced","verbs":["list"]},
                {"resource":"applicationsets","responseKind":{"kind":"ApplicationSet"},"scope":"Namespaced","verbs":["list"]}]}
            ]},
            {"metadata":{"name":"ceph.rook.io"},"versions":[
              {"version":"v1","resources":[{"resource":"cephclusters","responseKind":{"kind":"CephCluster"},"scope":"Namespaced","verbs":["list"]}]}
            ]}
          ]}
          """
        )
      )!!
    )

  @Test
  fun theCatalogKeepsEveryServedVersionAndThePreferredForTheGenericPage() {
    val release = catalog.find("HelmRelease", "helm.toolkit.fluxcd.io")!!
    assertEquals("v3", release.type.version)
    assertEquals(listOf("v3", "v2", "v2beta2"), release.versions)
    // A kind the preferred version does not serve is still listed, at the version that does.
    assertEquals("v2beta2", catalog.find("OldThing", "helm.toolkit.fluxcd.io")!!.type.version)
  }

  @Test
  fun theResolverPicksTheNewestKnownVersionTheClusterServes() {
    assertEquals("v2", catalog.version("helm.toolkit.fluxcd.io", "HelmRelease"))
    assertEquals("v2beta2", KnownVersions.pick("helm.toolkit.fluxcd.io", "HelmRelease", listOf("v2beta1", "v2beta2")))
    assertEquals("v2beta1", KnownVersions.pick("helm.toolkit.fluxcd.io", "HelmRelease", listOf("v2beta1")))
    assertNull("served only at versions Lookout does not know", catalog.version("argoproj.io", "Application"))
    assertNull("no designed code for the kind", catalog.version("helm.toolkit.fluxcd.io", "OldThing"))
    assertNull("not served", catalog.version("cert-manager.io", "Certificate"))
    assertEquals("v1", catalog.version("ceph.rook.io", "CephCluster"))
  }

  @Test
  fun perGroupDiscoveryMergesTheVersionsOfAGroup() {
    val v1 = ApiCatalog.fromResourceList("x.io", "v1", json("""{"resources":[{"name":"things","kind":"Thing","namespaced":true,"verbs":["list"]}]}"""))
    val v1beta1 = ApiCatalog.fromResourceList("x.io", "v1beta1", json("""{"resources":[{"name":"things","kind":"Thing","namespaced":true,"verbs":["list"]},{"name":"olds","kind":"Old","namespaced":true,"verbs":["list"]}]}"""))
    val kinds = ApiCatalog.merged(listOf(v1, v1beta1))
    assertEquals(listOf("v1", "v1beta1"), kinds.single { it.kind == "Thing" }.versions)
    assertEquals("v1", kinds.single { it.kind == "Thing" }.type.version)
    assertEquals(listOf("v1beta1"), kinds.single { it.kind == "Old" }.versions)
  }

  @Test
  fun aKindServedOnlyAtAnUnknownVersionOpensOnTheGenericPage() {
    val sets = ObjectKey("ApplicationSet", "argocd", "tenants", "argoproj.io")
    assertNull(integrationScreen(sets, catalog))
    assertNull("an event names no group", integrationScreen(sets.copy(group = null), catalog))
    // Before the catalog is read, and where the version is known, the screen opens.
    assertEquals(ArgoAppsKey, integrationScreen(sets, null))
  }

  @Test
  fun anObjectPageReadsAtTheKnownVersionOrSaysWhyItIsGeneric() = kotlinx.coroutines.test.runTest {
    val versionOf: VersionOf = { g, k -> catalog.version(g, k) }
    val release = KnownVersions.pageRead(catalog.find("HelmRelease", "helm.toolkit.fluxcd.io")!!.type, versionOf)
    assertTrue(release.designed)
    assertEquals("v2", release.type.version)
    assertNull(release.note)
    val app = KnownVersions.pageRead(catalog.find("Application", "argoproj.io")!!.type, versionOf)
    assertFalse(app.designed)
    assertEquals("v1", app.type.version)
    assertEquals("Lookout's page for Application does not know version v1 yet; showing the object as it is.", app.note!!.en())
    val plain = KnownVersions.pageRead(catalog.find("OldThing", "helm.toolkit.fluxcd.io")!!.type) { _, _ -> error("no designed code: not asked") }
    assertTrue(plain.designed)
    assertNull(plain.note)
  }

  @Test
  fun discoveryTellsAnIntegrationServedAtUnknownVersionsOnly() {
    assertTrue(KnownVersions.servesAny(listOf("argoproj.io"), mapOf("argoproj.io" to listOf("v1alpha1"))))
    assertFalse(KnownVersions.servesAny(listOf("argoproj.io"), mapOf("argoproj.io" to listOf("v1"))))
    assertTrue("versions not read yet", KnownVersions.servesAny(listOf("argoproj.io"), emptyMap()))
    assertTrue(KnownVersions.servesAny(listOf("kustomize.toolkit.fluxcd.io", "helm.toolkit.fluxcd.io"), mapOf("kustomize.toolkit.fluxcd.io" to listOf("v2"), "helm.toolkit.fluxcd.io" to listOf("v2"))))
  }
}
