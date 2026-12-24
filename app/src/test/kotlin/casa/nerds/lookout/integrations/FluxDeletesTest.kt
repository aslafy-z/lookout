package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.Fate
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FluxDeletesTest {

  private val inventory = listOf("shop_web_apps_Deployment", "shop_api_apps_Deployment", "shop_web__Service", "_shop__Namespace")
  private val applied = listOf("Deployment 2", "Namespace 1", "Service 1")

  private fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun entries(ids: List<String>) = """"inventory":{"entries":[${ids.joinToString { """{"id":"$it","v":"v1"}""" }}]}"""

  private fun kustomization(spec: String, ids: List<String> = inventory) =
    json("""{"apiVersion":"kustomize.toolkit.fluxcd.io/v1","kind":"Kustomization","metadata":{"namespace":"flux-system","name":"shop"},"spec":{$spec},"status":{${entries(ids)}}}""")

  private fun release(spec: String, status: String) =
    json("""{"apiVersion":"helm.toolkit.fluxcd.io/v2","kind":"HelmRelease","metadata":{"namespace":"shop","name":"db"},"spec":{$spec},"status":{$status}}""")

  /** Each group of the sheet, a row as its name and what is said of it. */
  private fun said(module: ModuleDelete): Map<Fate, List<String>> =
    Deletes.fates("Kustomization", "kustomize.toolkit.fluxcd.io", DeleteScope(module = module)).mapValues { (_, rows) -> rows.map { listOfNotNull(it.name.en(), it.value?.en()).joinToString(" ") } }

  @Test
  fun aKustomizationThatPrunesTakesWhatItApplied() {
    for (spec in listOf(""""prune":true""", """"prune":true,"deletionPolicy":"MirrorPrune"""", """"prune":false,"deletionPolicy":"Delete"""", """"prune":false,"deletionPolicy":"WaitForTermination"""")) {
      val module = FluxDeletes.of(kustomization(spec))
      assertEquals(spec, applied, said(module)[Fate.DELETED])
      assertNull(spec, said(module)[Fate.STAYS])
      assertTrue(spec, module.typed)
      assertEquals("Flux also deletes what it applied.", module.warning?.en())
      assertEquals("Those annotated kustomize.toolkit.fluxcd.io/prune: disabled stay.", module.note?.en())
    }
  }

  @Test
  fun aKustomizationThatDoesNotPruneLeavesWhatItApplied() {
    for ((spec, why) in
      listOf(
        """"prune":false""" to "Flux leaves what it applied: prune is off.",
        """"prune":true,"deletionPolicy":"Orphan"""" to "Flux leaves what it applied: its deletionPolicy is Orphan.",
        """"prune":true,"suspend":true""" to "Flux leaves what it applied: it is suspended.",
      )) {
      val module = FluxDeletes.of(kustomization(spec))
      assertEquals(spec, emptyList<String>(), said(module)[Fate.DELETED])
      assertEquals(spec, applied, said(module)[Fate.STAYS])
      assertFalse(spec, module.typed)
      assertNull(spec, module.warning)
      assertEquals(why, module.note?.en())
    }
  }

  @Test
  fun aKustomizationOfOthersSaysThatWhatTheyDeployedGoesToo() {
    val module = FluxDeletes.of(kustomization(""""prune":true""", listOf("flux-system_shop_kustomize.toolkit.fluxcd.io_Kustomization", "shop_db_helm.toolkit.fluxcd.io_HelmRelease")))
    assertEquals(listOf("HelmRelease 1", "Kustomization 1"), said(module)[Fate.DELETED])
    assertEquals("Flux also deletes what it applied, then what the Kustomizations and HelmReleases among it deployed.", module.warning?.en())
  }

  @Test
  fun aHelmReleaseIsUninstalled() {
    val module = FluxDeletes.of(release("", """"storageNamespace":"shop""""))
    assertEquals(listOf("Helm release 1"), said(module)[Fate.DELETED])
    assertEquals("Flux also uninstalls the Helm release, with what it installed.", module.warning?.en())
    assertEquals("Those annotated helm.sh/resource-policy: keep stay.", module.note?.en())
    assertTrue(module.typed)
    val counted = FluxDeletes.of(release("", """"storageNamespace":"shop",${entries(inventory)}"""))
    assertEquals(listOf("Helm release 1") + applied, said(counted)[Fate.DELETED])
  }

  @Test
  fun aSuspendedHelmReleaseLeavesItsRelease() {
    val module = FluxDeletes.of(release(""""suspend":true""", """"storageNamespace":"shop""""))
    assertEquals(listOf("Helm release 1"), said(module)[Fate.STAYS])
    assertEquals(emptyList<String>(), said(module)[Fate.DELETED])
    assertEquals("Flux leaves the Helm release: it is suspended.", module.note?.en())
    assertFalse(module.typed)
  }

  @Test
  fun oneThatDeployedNothingIsDeletedLikeAnyObject() {
    assertEquals(ModuleDelete(), FluxDeletes.of(kustomization(""""prune":true""", emptyList())))
    assertEquals(ModuleDelete(), FluxDeletes.of(release("", "")))
  }

  @Test
  fun theNameIsTypedUntilTheObjectIsRead() {
    for ((kind, group) in listOf("Kustomization" to "kustomize.toolkit.fluxcd.io", "HelmRelease" to "helm.toolkit.fluxcd.io", "HelmRelease" to null)) assertEquals("$kind of $group", ModuleDelete(typed = true), IntegrationModules.deletes(kind, group))
    assertNull(IntegrationModules.deletes("GitRepository", "source.toolkit.fluxcd.io"))
    assertNull(IntegrationModules.deletes("Kustomization", "example.com"))
  }
}
