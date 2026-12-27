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
  fun theSheetOfAPodSaysWhatFollows() {
    fun after(owner: String?, phase: String = "Running", labels: Map<String, String> = emptyMap()) =
      PodAfter.of(KubePod(metadata = PodMeta(name = "web", labels = labels, ownerReferences = listOfNotNull(owner?.let { OwnerReference(kind = it, name = "o") })), status = PodStatus(phase = phase)))
    assertEquals(PodAfter.REPLACED, after("ReplicaSet"))
    assertEquals(PodAfter.BARE, after(null))
    assertEquals("the kubelet puts its entry back", PodAfter.STATIC, after("Node"))
    assertEquals("an evicted pod has its replacement already", PodAfter.ENDED, after("ReplicaSet", "Failed"))
    assertEquals(PodAfter.ENDED, after("Job", "Succeeded", mapOf("job-name" to "o")))
    assertEquals("its Job counts it as a failed try", PodAfter.TRY, after("Job", labels = mapOf("job-name" to "o")))
    assertEquals("a Job of another API", PodAfter.REPLACED, after("Job"))
  }

  @Test
  fun ownedFollowsOwnersDownAndCountsByKind() {
    assertEquals(listOf(KindCount("Pod", 2), KindCount("ReplicaSet", 2)), Deletes.owned(index, setOf("d1")))
    assertEquals(emptyList<KindCount>(), Deletes.owned(index, setOf("s1")))
    assertEquals(emptyList<KindCount>(), Deletes.owned(index, setOf("")))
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
  fun onlyTheDeleteOfAPodDoesNotWaitForWhatGoesWithIt() {
    assertFalse(Deletes.awaited("Pod", null))
    assertTrue(Deletes.awaited("PersistentVolumeClaim", ""))
    assertTrue(Deletes.awaited("Secret", null))
    assertTrue(Deletes.awaited("Pod", "example.com"))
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

  /** Each group of the sheet, a row as its name and what is said of it. */
  private fun said(kind: String, group: String?, scope: DeleteScope): Map<Fate, List<String>> = Deletes.fates(kind, group, scope).mapValues { (_, rows) -> rows.map { listOfNotNull(it.name.en(), it.value?.en()).joinToString(" ") } }

  @Test
  fun whatAnObjectOwnsAndANamespaceHoldsGoesWithIt() {
    assertEquals(listOf("Pod 2", "ReplicaSet 2"), said("Deployment", "apps", DeleteScope(owned = Deletes.owned(index, setOf("d1"))))[Fate.DELETED])
    assertEquals("nothing counted is told as such", emptyList<String>(), said("Service", null, DeleteScope())[Fate.DELETED])
    assertEquals(listOf("Pod 3", "ReplicaSet 2", "Deployment 1", "Service 1"), said("Namespace", null, DeleteScope(held = Deletes.held(index, "shop")))[Fate.DELETED])
  }

  @Test
  fun whatTheIndexLacksIsToldAsNotCounted() {
    val said = said("Deployment", "apps", DeleteScope(unlisted = listOf("Secret"), unread = listOf("Service")))
    assertEquals(listOf("Secret may not be listed", "Service not read", "Custom kinds not indexed"), said[Fate.NOT_COUNTED])
    // The objects of a CRD are counted by a list of their own, what they own from the index.
    fun ofCrd(custom: Int) = said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(custom = custom, customKind = "Widget", unlisted = listOf("Secret")))[Fate.NOT_COUNTED]
    assertEquals(listOf("Secret may not be listed"), ofCrd(1))
    assertNull("nothing owns anything", ofCrd(0))
    assertNull(said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(custom = 1, customKind = "Widget"))[Fate.NOT_COUNTED])
  }

  @Test
  fun aCrdTakesWhatItsObjectsOwn() {
    val owned = Deletes.owned(index, setOf("d1", "r1"))
    assertEquals("one of them owned by another is not counted twice", Deletes.owned(index, setOf("d1")).sumOf { it.count } - 1, owned.sumOf { it.count })
    val said = said("CustomResourceDefinition", Deletes.CRD_GROUP, DeleteScope(custom = 2, customKind = "Database", owned = listOf(KindCount("Pod", 4), KindCount("PersistentVolumeClaim", 2)), volumes = VolumesGone(lost = 2)))
    assertEquals(listOf("Database 2", "Pod 4", "PersistentVolumeClaim 2", "PersistentVolume 2"), said[Fate.DELETED])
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
  fun aClaimThatCouldNotBeReadIsNotSaidToTakeNothing() {
    val timeout = ReadFailure(FailureKind.NO_ANSWER, raw("The cluster did not answer."), raw("timeout"))
    assertNull(said("PersistentVolumeClaim", null, DeleteScope(claimUnread = timeout))[Fate.DELETED])
    assertEquals("one without a volume takes nothing", emptyList<String>(), said("PersistentVolumeClaim", null, DeleteScope(mountedBy = emptyList()))[Fate.DELETED])
  }

  @Test
  fun aClaimSaysWhoMountsItAndWhatBecomesOfItsVolume() {
    fun claim(policy: String?, vararg pods: String) = said("PersistentVolumeClaim", null, DeleteScope(mountedBy = pods.toList(), volume = "pv-1", reclaimPolicy = policy)) - Fate.NOT_COUNTED
    assertEquals(mapOf(Fate.DELETED to listOf("pv/pv-1 reclaimPolicy: Delete"), Fate.HOLDS to listOf("pod/db-0", "pod/db-1")), claim("Delete", "db-0", "db-1"))
    assertEquals(mapOf(Fate.DELETED to emptyList(), Fate.STAYS to listOf("pv/pv-1 reclaimPolicy: Retain")), claim("Retain"))
    assertEquals(mapOf(Fate.DELETED to emptyList(), Fate.POLICY to listOf("pv/pv-1 reclaimPolicy: Recycle")), claim("Recycle"))
    val named = DeleteScope(mountedBy = emptyList(), namedBy = listOf(Ref("Deployment", "shop", "web")), volume = "pv-1", reclaimPolicy = "Delete")
    assertEquals(mapOf(Fate.DELETED to listOf("pv/pv-1 reclaimPolicy: Delete"), Fate.NAMED to listOf("deployment/web")), said("PersistentVolumeClaim", null, named) - Fate.NOT_COUNTED)
    val owned = named.copy(namedBy = listOf(Ref("StatefulSet", "shop", "db")), owners = listOf("cluster/pg", "statefulset/db"))
    assertEquals(listOf("cluster/pg its owner", "statefulset/db its owner"), said("PersistentVolumeClaim", null, owned)[Fate.NAMED])
    assertEquals(mapOf(Fate.DELETED to emptyList(), Fate.POLICY to listOf("pv/pv-1 reclaimPolicy not read")), claim(null))
  }

  @Test
  fun aSecretSaysWhatStillNamesItAndWhichKindsWereNotRead() {
    val scope = DeleteScope(namespace = "shop", namedBy = listOf(Ref("Ingress", "shop", "front"), Ref("Gateway", "edge", "main")), namedUnread = listOf("CronJob", "TLSStore"))
    val said = said("Secret", null, scope)
    assertEquals(listOf("ingress/front", "gateway/main namespace: edge"), said[Fate.NAMED])
    assertEquals(listOf("CronJob, TLSStore may name it, not read", "Custom kinds not indexed"), said[Fate.NOT_COUNTED])
    val uncounted = said("Secret", null, scope.copy(uncounted = ReadFailure(FailureKind.NO_ANSWER, raw("timeout"), raw("timeout"))))
    assertEquals("told without the index too", listOf("CronJob, TLSStore may name it, not read"), uncounted[Fate.NOT_COUNTED])
  }

  private val claimed = index + listOf(o("StatefulSet", "db", "s2"), o("PersistentVolumeClaim", "data-db-0", "v0", "s2"), o("PersistentVolumeClaim", "data-db-1", "v1", "s2"), o("PersistentVolumeClaim", "films", "v2"), o("PersistentVolumeClaim", "films", "v3", namespace = "media"))

  @Test
  fun theClaimsThatGoAreThoseItOwnsOrItsNamespaceHolds() {
    assertEquals(setOf("shop" to "data-db-0", "shop" to "data-db-1"), Deletes.claims(claimed, setOf("s2")))
    assertEquals(setOf("shop" to "data-db-0", "shop" to "data-db-1", "shop" to "films"), Deletes.claims(claimed, setOf("n1"), held = "shop"))
    assertEquals(emptySet<Pair<String, String>>(), Deletes.claims(claimed, setOf("d1")))
  }

  @Test
  fun aVolumeIsLostOrKeptByItsPolicy() {
    fun volume(name: String, claim: String, policy: String, namespace: String = "shop", phase: String = "Bound") =
      """{"metadata":{"name":"$name"},"spec":{"persistentVolumeReclaimPolicy":"$policy","claimRef":{"namespace":"$namespace","name":"$claim"}},"status":{"phase":"$phase"}}"""
    val volumes = json("""{"items":[${volume("a", "data-db-0", "Delete")},${volume("b", "data-db-1", "Delete")},${volume("c", "films", "Retain")},${volume("d", "films", "Delete", "media")},{"metadata":{"name":"free"},"spec":{}}]}""")
    assertEquals(VolumesGone(lost = 2, kept = 1), Deletes.volumes(volumes, Deletes.claims(claimed, setOf("n1"), held = "shop")))
    assertEquals(VolumesGone(lost = 2), Deletes.volumes(volumes, Deletes.claims(claimed, setOf("s2"))))
    assertNull("a claim that waits for its volume", Deletes.volumes(volumes, setOf("shop" to "new")))
    val earlier = json("""{"items":[${volume("a", "data-db-0", "Delete")},${volume("e", "data-db-0", "Retain", phase = "Released")}]}""")
    assertEquals("the volume of an earlier claim of that name", VolumesGone(lost = 1), Deletes.volumes(earlier, setOf("shop" to "data-db-0")))
  }

  @Test
  fun theSheetSaysWhichVolumesGoAndWhichStay() {
    fun gone(volumes: VolumesGone) = said("Namespace", null, DeleteScope(held = listOf(KindCount("PersistentVolumeClaim", 3)), volumes = volumes)) - Fate.NOT_COUNTED
    assertEquals(mapOf(Fate.DELETED to listOf("PersistentVolumeClaim 3", "PersistentVolume 2"), Fate.STAYS to listOf("PersistentVolume 1")), gone(VolumesGone(lost = 2, kept = 1)))
    assertEquals(mapOf(Fate.DELETED to listOf("PersistentVolumeClaim 3"), Fate.POLICY to listOf("PersistentVolume reclaimPolicy not read")), gone(VolumesGone(unread = true)))
  }

  @Test
  fun aStatefulSetLeavesTheClaimsItMade() {
    val set = json("""{"metadata":{"namespace":"shop","name":"db"},"spec":{"volumeClaimTemplates":[{"metadata":{"name":"data"}},{"metadata":{"name":"wal"}}]}}""")
    assertEquals(listOf("data-db-0", "data-db-11", "wal-db-0"), SetClaims.namesOf(set, listOf("data-db-0", "data-db-11", "wal-db-0", "data-db-old", "data-db-", "data-db2-0", "films")))
    assertEquals(listOf("PersistentVolumeClaim 3"), said("StatefulSet", "apps", DeleteScope(left = 3))[Fate.STAYS])
  }
}
