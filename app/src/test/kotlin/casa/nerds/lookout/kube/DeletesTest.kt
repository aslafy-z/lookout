package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletesTest {

  private fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun o(kind: String, name: String, uid: String, vararg owners: String, namespace: String? = "shop") = IndexedObject(kind, namespace, name, uid = uid, owners = owners.toList())

  private val index =
    listOf(
      o("Deployment", "web", "d1"),
      o("ReplicaSet", "web-1", "r1", "d1"),
      o("ReplicaSet", "web-0", "r0", "d1"),
      o("Pod", "web-1-a", "p1", "r1"),
      o("Pod", "web-1-b", "p2", "r1"),
      o("Pod", "other", "p3", "r9"),
      o("Service", "web", "s1"),
      o("ConfigMap", "settings", "c1", namespace = "media"),
    )

  @Test
  fun optionsPropagateInTheBackgroundHeldToTheUid() {
    assertEquals("""{"apiVersion":"v1","kind":"DeleteOptions","propagationPolicy":"Background","preconditions":{"uid":"u-1"}}""", Deletes.options("u-1", force = false))
  }

  @Test
  fun aForceDeleteHasNoGracePeriodAndADryRunSaysSoInTheBody() {
    assertEquals(
      """{"apiVersion":"v1","kind":"DeleteOptions","propagationPolicy":"Background","gracePeriodSeconds":0,"preconditions":{"uid":"u-1"},"dryRun":["All"]}""",
      Deletes.options("u-1", force = true, dryRun = true),
    )
    assertFalse(Deletes.options(null, force = false).contains("preconditions"))
  }

  @Test
  fun ownedFollowsOwnersDownAndCountsByKind() {
    assertEquals(listOf(KindCount("Pod", 2), KindCount("ReplicaSet", 2)), Deletes.owned(index, "d1"))
    assertEquals(emptyList<KindCount>(), Deletes.owned(index, "s1"))
    assertEquals(emptyList<KindCount>(), Deletes.owned(index, ""))
  }

  @Test
  fun aNamespaceHoldsWhatIsInIt() {
    assertEquals(listOf(KindCount("Pod", 3), KindCount("ReplicaSet", 2), KindCount("Deployment", 1), KindCount("Service", 1)), Deletes.held(index, "shop"))
    assertEquals(emptyList<KindCount>(), Deletes.held(index, "empty"))
  }

  @Test
  fun countsTheObjectsOfACustomKind() {
    assertEquals(2 to true, Deletes.customCount(json("""{"items":[{},{}],"metadata":{}}""")))
    assertEquals(502 to true, Deletes.customCount(json("""{"items":[{},{}],"metadata":{"continue":"x","remainingItemCount":500}}""")))
    assertEquals(2 to false, Deletes.customCount(json("""{"items":[{},{}],"metadata":{"continue":"x"}}""")))
  }

  @Test
  fun listsACustomKindInItsStoredVersion() {
    val crd = json("""{"spec":{"group":"demo.lookout.dev","names":{"kind":"Widget","plural":"widgets"},"versions":[{"name":"v1beta1","storage":false},{"name":"v1","storage":true}]}}""")
    assertEquals("/apis/demo.lookout.dev/v1/widgets?limit=500", Deletes.customPath(crd))
    assertEquals("Widget", Deletes.customKind(crd))
  }

  @Test
  fun aNamespaceAndACrdAskForTheirName() {
    assertTrue(Deletes.typed("Namespace", null))
    assertTrue(Deletes.typed("CustomResourceDefinition", "apiextensions.k8s.io"))
    assertFalse(Deletes.typed("Deployment", "apps"))
    assertFalse(Deletes.typed("Namespace", "example.com"))
  }

  @Test
  fun aPodCanBeForcedOncePastItsGracePeriod() {
    val now = Instant.parse("2026-12-07T10:00:00Z")
    assertTrue(Deletes.forceable("2026-12-07T09:59:00Z", now))
    assertFalse(Deletes.forceable("2026-12-07T10:00:30Z", now))
    assertFalse(Deletes.forceable(null, now))
  }

  @Test
  fun tellsWhetherTheObjectStaysAndWhatHoldsIt() {
    assertNull(Deletes.stays(json("""{"kind":"Status","status":"Success"}""")))
    assertEquals(emptyList<String>(), Deletes.stays(json("""{"kind":"Pod","metadata":{"name":"p","deletionTimestamp":"2026-12-07T10:00:00Z"}}""")))
    assertEquals(listOf("kubernetes.io/pvc-protection"), Deletes.stays(json("""{"kind":"PersistentVolumeClaim","metadata":{"deletionTimestamp":"2026-12-07T10:00:00Z","finalizers":["kubernetes.io/pvc-protection"]}}""")))
  }

  private fun argoApp(finalizers: String) =
    json(
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"namespace":"argocd","name":"shop","finalizers":[$finalizers]},
      "status":{"resources":[{"kind":"Deployment","name":"a"},{"kind":"Deployment","name":"b"},{"kind":"Deployment","name":"c"},{"kind":"Service","name":"a"},{"kind":"Service","name":"b"},
      {"kind":"ConfigMap","name":"a"},{"kind":"Secret","name":"a"},{"kind":"Ingress","name":"a"}]}}"""
    )

  @Test
  fun anArgoAppWithItsResourcesFinalizerWarnsThatWhatItDeployedGoes() {
    for (finalizer in listOf("resources-finalizer.argocd.argoproj.io", "resources-finalizer.argocd.argoproj.io/background", "resources-finalizer.argocd.argoproj.io/foreground")) {
      val (cascade, resources) = Deletes.argoScope(argoApp("\"$finalizer\""))
      assertTrue(finalizer, cascade)
      val scope = DeleteScope(argoResources = resources, argoCascade = cascade)
      assertTrue(Deletes.argoWarns(scope))
      assertEquals(listOf("Deployment 3", "Service 2", "ConfigMap 1", "Ingress 1", "Secret 1"), said("Application", "argoproj.io", scope)[Fate.DELETED])
    }
    assertTrue(Deletes.argoApplication("Application", "argoproj.io"))
    assertTrue("an event names no group", Deletes.argoApplication("Application", null))
    assertFalse(Deletes.argoApplication("Application", "app.k8s.io"))
  }

  @Test
  fun anArgoAppWithoutTheFinalizerSaysWhatItDeployedStays() {
    val (cascade, resources) = Deletes.argoScope(argoApp("\"example.com/other\""))
    assertFalse(cascade)
    val scope = DeleteScope(argoResources = resources, argoCascade = cascade)
    assertFalse(Deletes.argoWarns(scope))
    val said = said("Application", "argoproj.io", scope)
    assertEquals(emptyList<String>(), said[Fate.DELETED])
    assertEquals(listOf("Deployment 3", "Service 2", "ConfigMap 1", "Ingress 1", "Secret 1"), said[Fate.STAYS])
    val bare = Deletes.argoScope(json("""{"metadata":{"name":"empty"}}"""))
    assertEquals(false to emptyList<KindCount>(), bare)
    assertNull(said("Application", "argoproj.io", DeleteScope(argoResources = bare.second))[Fate.STAYS])
  }

  @Test
  fun anApplicationSetTakesItsAppsAndWhatThoseWithTheFinalizerDeployed() {
    fun app(owner: String, finalizer: String, kinds: String) =
      """{"metadata":{"name":"a","ownerReferences":[{"kind":"ApplicationSet","uid":"$owner"}],"finalizers":[$finalizer]},"status":{"resources":[$kinds]}}"""
    val cascade = "\"${Deletes.ARGO_FINALIZER}\""
    val list = json("""{"items":[${app("s1", cascade, """{"kind":"Service"},{"kind":"Deployment"}""")},${app("s1", cascade, """{"kind":"Service"}""")},${app("s1", "", """{"kind":"Secret"}""")},${app("s2", cascade, """{"kind":"Job"}""")}]}""")
    val scope = Deletes.argoSetScope(list, "s1")
    val said = said("ApplicationSet", "argoproj.io", scope)
    assertEquals(listOf("Application 3", "Service 2", "Deployment 1"), said[Fate.DELETED])
    assertEquals(listOf("Secret 1"), said[Fate.STAYS])
    assertTrue(Deletes.argoWarns(scope) && Deletes.argoTyped("ApplicationSet", "argoproj.io", scope))
    val keeps = Deletes.argoSetScope(json("""{"items":[${app("s1", "", """{"kind":"Secret"}""")}]}"""), "s1")
    assertFalse(Deletes.argoWarns(keeps) || Deletes.argoTyped("ApplicationSet", "argoproj.io", keeps))
  }

  @Test
  fun theNameOfAnApplicationSetIsTypedWhileItsAppsAreNotKnown() {
    assertTrue(Deletes.argoTyped("ApplicationSet", "argoproj.io", null))
    assertTrue(Deletes.argoTyped("ApplicationSet", "argoproj.io", DeleteScope()))
    assertEquals("Application not read", said("ApplicationSet", "argoproj.io", DeleteScope())[Fate.NOT_COUNTED]?.first())
    assertFalse(Deletes.argoTyped("Deployment", "apps", null))
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argocd/applications", Deletes.argoSetApps("/apis/argoproj.io/v1alpha1/namespaces/argocd/applicationsets/tenants"))
    assertNull(Deletes.argoSetApps("/apis/example.com/v1/namespaces/argocd/applicationsets/tenants"))
  }

  /** Each group of the sheet, a row as its name and what is said of it. */
  private fun said(kind: String, group: String?, scope: DeleteScope): Map<Fate, List<String>> = Deletes.fates(kind, group, scope).mapValues { (_, rows) -> rows.map { listOfNotNull(it.name.en(), it.value?.en()).joinToString(" ") } }

  @Test
  fun whatAnObjectOwnsAndANamespaceHoldsGoesWithIt() {
    assertEquals(listOf("Pod 2", "ReplicaSet 2"), said("Deployment", "apps", DeleteScope(owned = Deletes.owned(index, "d1")))[Fate.DELETED])
    assertEquals("nothing counted is told as such", emptyList<String>(), said("Service", null, DeleteScope())[Fate.DELETED])
    assertEquals(listOf("Pod 3", "ReplicaSet 2", "Deployment 1", "Service 1"), said("Namespace", null, DeleteScope(held = Deletes.held(index, "shop")))[Fate.DELETED])
  }

  @Test
  fun whatTheIndexLacksIsToldAsNotCounted() {
    val said = said("Deployment", "apps", DeleteScope(unlisted = listOf("Secret"), unread = listOf("Service")))
    assertEquals(listOf("Secret may not be listed", "Service not read", "Custom kinds not indexed"), said[Fate.NOT_COUNTED])
    // The objects of a CRD are counted by a list of their own.
    assertNull(said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(custom = 1, customKind = "Widget"))[Fate.NOT_COUNTED])
  }

  @Test
  fun nothingIsSaidToGoWhenItWasNotCounted() {
    val failed = ReadFailure(FailureKind.NO_ANSWER, raw("The cluster did not answer."), raw("timeout"))
    assertEquals(emptyMap<Fate, List<String>>(), said("Namespace", null, DeleteScope(uncounted = failed)))
    assertEquals(emptyMap<Fate, List<String>>(), said("Deployment", "apps", DeleteScope(uncounted = failed)))
    // What is read apart is still said.
    assertEquals(mapOf(Fate.STAYS to listOf("pv/pv-2 reclaimPolicy: Retain")), said("PersistentVolumeClaim", null, DeleteScope(mountedBy = emptyList(), volume = "pv-2", reclaimPolicy = "Retain", uncounted = failed)))
    assertEquals(mapOf(Fate.DELETED to emptyList<String>()), said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(custom = 0, customKind = "Widget", uncounted = failed)))
    assertEquals("the list of its objects failed", emptyMap<Fate, List<String>>(), said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(customKind = "Widget")))
  }

  @Test
  fun everyCustomResourceGoesWithItsCrd() {
    fun widgets(n: Int, exact: Boolean = true) = said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(custom = n, customKind = "Widget", customExact = exact))[Fate.DELETED]
    assertEquals(listOf("Widget 12"), widgets(12))
    assertEquals(listOf("Widget > 500"), widgets(500, exact = false))
    assertEquals(emptyList<String>(), widgets(0))
  }

  @Test
  fun aClaimSaysWhoMountsItAndWhatBecomesOfItsVolume() {
    fun claim(policy: String?, vararg pods: String) = said("PersistentVolumeClaim", null, DeleteScope(mountedBy = pods.toList(), volume = "pv-1", reclaimPolicy = policy)) - Fate.NOT_COUNTED
    assertEquals(mapOf(Fate.DELETED to listOf("pv/pv-1 reclaimPolicy: Delete"), Fate.HOLDS to listOf("pod/db-0", "pod/db-1")), claim("Delete", "db-0", "db-1"))
    assertEquals(mapOf(Fate.DELETED to emptyList(), Fate.STAYS to listOf("pv/pv-1 reclaimPolicy: Retain")), claim("Retain"))
    assertEquals(mapOf(Fate.DELETED to emptyList(), Fate.POLICY to listOf("pv/pv-1 reclaimPolicy: Recycle")), claim("Recycle"))
    assertEquals(mapOf(Fate.DELETED to emptyList(), Fate.POLICY to listOf("pv/pv-1 reclaimPolicy not read")), claim(null))
  }
}
