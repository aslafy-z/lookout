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
      assertEquals(
        "Argo CD will also delete the 8 resources this app deployed: 3 Deployment, 2 Service, 1 ConfigMap, 2 more kinds.",
        Deletes.argoWarning(scope)?.en(),
      )
      // The warning stands apart, in red: the summary does not say it again.
      assertEquals(listOf("It owns no object Lookout indexes."), Deletes.summary("Application", "argoproj.io", scope).map { it.en() })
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
    assertNull(Deletes.argoWarning(scope))
    assertEquals(
      listOf(
        "It owns no object Lookout indexes.",
        "The 8 resources this app deployed stay in the cluster: 3 Deployment, 2 Service, 1 ConfigMap, 2 more kinds. Argo CD deletes them only with its resources finalizer, which this app does not have.",
      ),
      Deletes.summary("Application", "argoproj.io", scope).map { it.en() },
    )
    val bare = Deletes.argoScope(json("""{"metadata":{"name":"empty"}}"""))
    assertEquals(false to emptyList<KindCount>(), bare)
    assertEquals(
      "This app lists no deployed resource, and has no resources finalizer: nothing it deployed is deleted with it.",
      Deletes.summary("Application", "argoproj.io", DeleteScope(argoResources = bare.second)).last().en(),
    )
  }

  @Test
  fun summarySaysWhatAnObjectOwns() {
    assertEquals(listOf("It owns 4 objects, deleted after it: 2 Pod, 2 ReplicaSet."), Deletes.summary("Deployment", "apps", DeleteScope(owned = Deletes.owned(index, "d1"))).map { it.en() })
    assertEquals(listOf("It owns no object Lookout indexes."), Deletes.summary("Service", null, DeleteScope()).map { it.en() })
  }

  @Test
  fun summarySaysWhatANamespaceHolds() {
    assertEquals(listOf("7 objects go with it: 3 Pod, 2 ReplicaSet, 1 Deployment, 1 Service."), Deletes.summary("Namespace", null, DeleteScope(held = Deletes.held(index, "shop"))).map { it.en() })
    assertEquals(listOf("Lookout indexes no object in it."), Deletes.summary("Namespace", null, DeleteScope(held = emptyList())).map { it.en() })
  }

  @Test
  fun summaryNeverSaysNothingGoesWhenItWasNotCounted() {
    val failed = ReadFailure(FailureKind.NO_ANSWER, raw("The cluster did not answer."), raw("timeout"))
    assertEquals(emptyList<String>(), Deletes.summary("Namespace", null, DeleteScope(uncounted = failed)).map { it.en() })
    assertEquals(emptyList<String>(), Deletes.summary("Deployment", "apps", DeleteScope(uncounted = failed)).map { it.en() })
    // What is read apart is still said.
    assertEquals(listOf("Its volume pv-2 stays, with its data, as Released (reclaim policy Retain)."), Deletes.summary("PersistentVolumeClaim", null, DeleteScope(mountedBy = emptyList(), volume = "pv-2", reclaimPolicy = "Retain", uncounted = failed)).map { it.en() })
    val crd = Deletes.CRD_GROUP
    assertEquals(listOf("No Widget exists: no object goes with it."), Deletes.summary("CustomResourceDefinition", crd, DeleteScope(custom = 0, customKind = "Widget", uncounted = failed)).map { it.en() })
  }

  @Test
  fun summarySaysEveryCustomResourceGoesWithItsCrd() {
    val crd = "apiextensions.k8s.io"
    assertEquals(listOf("All 12 objects of kind Widget go with it."), Deletes.summary("CustomResourceDefinition", crd, DeleteScope(custom = 12, customKind = "Widget")).map { it.en() })
    assertEquals(listOf("More than 500 objects of kind Widget go with it."), Deletes.summary("CustomResourceDefinition", crd, DeleteScope(custom = 500, customKind = "Widget", customExact = false)).map { it.en() })
    assertEquals(listOf("No Widget exists: no object goes with it."), Deletes.summary("CustomResourceDefinition", crd, DeleteScope(custom = 0, customKind = "Widget")).map { it.en() })
  }

  @Test
  fun summarySaysWhoMountsAClaimAndWhatBecomesOfItsVolume() {
    assertEquals(
      listOf("It owns no object Lookout indexes.", "The pod db-0 still mounts it: the claim stays until that pod is gone.", "Its volume pv-1 and the data on it are deleted with it (reclaim policy Delete)."),
      Deletes.summary("PersistentVolumeClaim", null, DeleteScope(mountedBy = listOf("db-0"), volume = "pv-1", reclaimPolicy = "Delete")).map { it.en() },
    )
    assertEquals(
      listOf("It owns no object Lookout indexes.", "Its volume pv-2 stays, with its data, as Released (reclaim policy Retain)."),
      Deletes.summary("PersistentVolumeClaim", null, DeleteScope(mountedBy = emptyList(), volume = "pv-2", reclaimPolicy = "Retain")).map { it.en() },
    )
  }
}
