package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.Fate
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoDeletesTest {

  private val group = "argoproj.io"
  private val deployed = listOf("Deployment 3", "Service 2", "ConfigMap 1", "Ingress 1", "Secret 1")

  private fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun app(finalizers: String) =
    json(
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"namespace":"argocd","name":"shop","finalizers":[$finalizers]},
      "status":{"resources":[{"kind":"Deployment","name":"a"},{"kind":"Deployment","name":"b"},{"kind":"Deployment","name":"c"},{"kind":"Service","name":"a"},{"kind":"Service","name":"b"},
      {"kind":"ConfigMap","name":"a"},{"kind":"Secret","name":"a"},{"kind":"Ingress","name":"a"}]}}"""
    )

  /** Each group of the sheet, a row as its name and what is said of it. */
  private fun said(kind: String, module: ModuleDelete?): Map<Fate, List<String>> =
    Deletes.fates(kind, group, DeleteScope(module = module)).mapValues { (_, rows) -> rows.map { listOfNotNull(it.name.en(), it.value?.en()).joinToString(" ") } }

  @Test
  fun anAppWithItsResourcesFinalizerWarnsThatWhatItDeployedGoes() {
    for (finalizer in listOf(ArgoDeletes.FINALIZER, "${ArgoDeletes.FINALIZER}/background", "${ArgoDeletes.FINALIZER}/foreground")) {
      val module = ArgoDeletes.app(app("\"$finalizer\""))
      assertTrue(finalizer, module.typed)
      assertEquals(txt(R.string.delete_argo_cascade), module.warning)
      assertNull(module.note)
      assertEquals(deployed, said("Application", module)[Fate.DELETED])
    }
  }

  @Test
  fun anAppWithAnObjectThatAsksSaysThatItsDeletionWaits() {
    fun asks(finalizer: String) = json("""{"metadata":{"finalizers":["$finalizer"]},"status":{"resources":[{"kind":"Service"},{"kind":"PersistentVolumeClaim","requiresDeletionConfirmation":true}]}}""")
    val module = ArgoDeletes.app(asks(ArgoDeletes.FINALIZER))
    assertEquals(txt(R.string.delete_argo_asks), module.note)
    assertEquals(txt(R.string.delete_argo_cascade), module.warning)
    assertEquals("what stays needs none", txt(R.string.delete_argo_keeps), ArgoDeletes.app(asks("example.com/other")).note)
  }

  @Test
  fun anAppWithoutTheFinalizerSaysWhatItDeployedStays() {
    val module = ArgoDeletes.app(app("\"example.com/other\""))
    assertFalse(module.typed)
    assertNull(module.warning)
    assertEquals(txt(R.string.delete_argo_keeps), module.note)
    val said = said("Application", module)
    assertEquals(emptyList<String>(), said[Fate.DELETED])
    assertEquals(deployed, said[Fate.STAYS])
    val bare = ArgoDeletes.app(json("""{"metadata":{"name":"empty"}}"""))
    assertEquals(ModuleDelete(), bare)
    assertNull(said("Application", bare)[Fate.STAYS])
  }

  @Test
  fun aSetTakesItsAppsAndWhatThoseWithTheFinalizerDeployed() {
    fun app(owner: String, finalizer: String, kinds: String) =
      """{"metadata":{"name":"a","ownerReferences":[{"kind":"ApplicationSet","uid":"$owner"}],"finalizers":[$finalizer]},"status":{"resources":[$kinds]}}"""
    val cascade = "\"${ArgoDeletes.FINALIZER}\""
    val list = json("""{"items":[${app("s1", cascade, """{"kind":"Service"},{"kind":"Deployment"}""")},${app("s1", cascade, """{"kind":"Service"}""")},${app("s1", "", """{"kind":"Secret"}""")},${app("s2", cascade, """{"kind":"Job"}""")}]}""")
    val module = ArgoDeletes.set(list, "s1")
    val said = said("ApplicationSet", module)
    assertEquals(listOf("Application 3", "Service 2", "Deployment 1"), said[Fate.DELETED])
    assertEquals(listOf("Secret 1"), said[Fate.STAYS])
    assertTrue(module.typed)
    assertEquals(txt(R.string.delete_argo_set_cascade), module.warning)
    assertEquals(txt(R.string.delete_argo_set_keeps), module.note)
    val keeps = ArgoDeletes.set(json("""{"items":[${app("s1", "", """{"kind":"Secret"}""")}]}"""), "s1")
    assertEquals(ModuleDelete(goes = listOf(KindCount("Application", 1)), stays = listOf(KindCount("Secret", 1)), note = txt(R.string.delete_argo_set_keeps)), keeps)
  }

  @Test
  fun theNameIsTypedUntilTheReadSaysThatNothingDeployedGoes() {
    assertTrue(IntegrationModules.deletes("Application", group)?.typed == true)
    assertTrue("an event names no group", IntegrationModules.deletes("Application", null)?.typed == true)
    val unread = IntegrationModules.deletes("ApplicationSet", group)
    assertTrue(unread?.typed == true)
    assertEquals("Application not read", said("ApplicationSet", unread)[Fate.NOT_COUNTED]?.first())
    assertNull(IntegrationModules.deletes("Application", "app.k8s.io"))
    assertNull(IntegrationModules.deletes("Deployment", "apps"))
  }

  @Test
  fun theAppsOfASetAreInItsNamespace() {
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argocd/applications", ArgoDeletes.appsOf("/apis/argoproj.io/v1alpha1/namespaces/argocd/applicationsets/tenants"))
    assertNull(ArgoDeletes.appsOf("/apis/example.com/v1/namespaces/argocd/applicationsets/tenants"))
  }

  @Test
  fun aKopiurSnapshotSaysWhatItsFinalizerDoes() {
    assertEquals(R.string.delete_effect_kopiur_snapshot, IntegrationModules.deletes("Snapshot", "kopiur.home-operations.com")?.effect)
    assertNull(IntegrationModules.deletes("Snapshot", "example.com"))
  }
}
