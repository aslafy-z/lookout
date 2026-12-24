package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which backups cover an object, by the scope each has, and how a page tells them. */
class CoversTest {

  private val now = Instant.parse("2026-12-24T18:00:00Z")
  private val claims = ApiKind(ResourceType("PersistentVolumeClaim", "", "v1", "persistentvolumeclaims", true), "persistentvolumeclaim", listOf("pvc"))
  private val deployments = ApiKind(ResourceType("Deployment", "apps", "v1", "deployments", true), "deployment", listOf("deploy"))
  private val roles = ApiKind(ResourceType("ClusterRole", "rbac.authorization.k8s.io", "v1", "clusterroles", false), "clusterrole", emptyList())
  private val namespaces = ApiKind(ResourceType("Namespace", "", "v1", "namespaces", false), "namespace", listOf("ns"))
  private val data = Covered(claims, "media", "data", emptyMap())
  private val web = Covered(deployments, "media", "web", mapOf("app" to "web"))
  private val media = Covered(namespaces, null, "media", emptyMap())

  private fun json(text: String): JsonObject = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun backup(name: String = "nightly", spec: String = "", phase: String = "Completed", at: String = "2026-12-24T02:00:00Z", status: String = """"csiVolumeSnapshotsCompleted":2"""): JsonObject =
    json("""{"metadata":{"namespace":"velero","name":"$name","creationTimestamp":"$at"},"spec":{$spec},"status":{"phase":"$phase","startTimestamp":"$at"${if (status.isEmpty()) "" else ",$status"}}}""")

  private fun velero(vararg backups: JsonObject): ModuleRead = ModuleRead.of(VeleroModule, VeleroLists(emptyList(), backups.toList(), emptyList(), emptyList()), now)

  private fun covers(of: Covered, vararg backups: JsonObject): List<Cover> {
    val read = velero(*backups)
    return IntegrationModules.covers(of, now, { true }) { if (it == IntegrationKind.VELERO) read else null }
  }

  private fun covered(of: Covered, spec: String): Boolean = covers(of, backup(spec = spec)).isNotEmpty()

  @Test
  fun aBackupOfEverythingCoversAnObjectAndTheNewestComesFirst() {
    val all = covers(data, backup("monday", at = "2026-12-21T02:00:00Z"), backup("today"), backup("tuesday", at = "2026-12-22T02:00:00Z"))
    assertEquals(listOf("today", "tuesday", "monday"), all.map { it.target.name })
    assertEquals(Ref("Backup", "velero", "today", "velero.io"), all.first().target)
    assertEquals(Instant.parse("2026-12-24T02:00:00Z"), all.first().at)
    assertEquals(emptyList<Any>(), all.first().notes)
  }

  @Test
  fun aBackupThatHoldsNothingAnyMoreCoversNothing() {
    val none = listOf("InProgress", "Failed", "FailedValidation", "Deleting").map { backup(phase = it) } + backup(status = """"expiration":"2026-12-24T17:00:00Z"""")
    assertEquals(emptyList<Cover>(), covers(data, *none.toTypedArray()))
    assertEquals("one that expires later still does", 1, covers(data, backup(status = """"expiration":"2027-01-23T02:00:00Z"""")).size)
  }

  @Test
  fun theNamespacesOfABackupBoundIt() {
    assertTrue(covered(data, """"includedNamespaces":["*"]"""))
    assertTrue(covered(data, """"includedNamespaces":["shop","media"]"""))
    assertTrue("a pattern", covered(data, """"includedNamespaces":["med*"]"""))
    assertFalse(covered(data, """"includedNamespaces":["shop"]"""))
    assertFalse(covered(data, """"excludedNamespaces":["media"]"""))
    assertFalse("an exclusion wins", covered(data, """"includedNamespaces":["media"],"excludedNamespaces":["m?dia"]"""))
  }

  @Test
  fun itsKindsBoundItAsTheApiServerResolvesThem() {
    listOf("persistentvolumeclaims", "persistentvolumeclaim", "pvc", "PVC", "*").forEach { assertTrue(it, covered(data, """"includedResources":["$it"]""")) }
    assertTrue(covered(web, """"includedResources":["deployments.apps"]"""))
    assertFalse("the group of another kind", covered(web, """"includedResources":["deployments.example.com"]"""))
    assertFalse(covered(data, """"includedResources":["deployments","secrets"]"""))
    assertFalse(covered(data, """"excludedResources":["pvc"]"""))
    assertFalse(covered(data, """"excludedNamespaceScopedResources":["persistentvolumeclaims"]"""))
    assertTrue(covered(web, """"includedNamespaceScopedResources":["deploy"]"""))
    assertFalse(covered(data, """"includedNamespaceScopedResources":["deploy"]"""))
  }

  @Test
  fun itsLabelsBoundItAndUnknownOnesAreNotGuessed() {
    val app = """"labelSelector":{"matchLabels":{"app":"web"}}"""
    assertTrue(covered(web, app))
    assertFalse(covered(data, app))
    assertFalse("a gone object whose labels nobody read", covered(Covered(deployments, "media", "web", null), app))
    assertTrue(covered(web, """"orLabelSelectors":[{"matchLabels":{"app":"api"}},{"matchLabels":{"app":"web"}}]"""))
    assertFalse(covered(Covered(deployments, "media", "web", mapOf("velero.io/exclude-from-backup" to "true")), ""))
  }

  @Test
  fun anObjectOfNoNamespaceIsTakenWithTheWholeClusterOrWhenAsked() {
    val role = Covered(roles, null, "reader", emptyMap())
    assertTrue(covered(role, ""))
    assertFalse("a backup of one namespace takes only what its objects need", covered(role, """"includedNamespaces":["media"]"""))
    assertTrue(covered(role, """"includedNamespaces":["media"],"includeClusterResources":true"""))
    assertFalse(covered(role, """"includeClusterResources":false"""))
    assertTrue(covered(role, """"includedClusterScopedResources":["clusterroles"]"""))
    assertFalse(covered(role, """"includedNamespaceScopedResources":["*"]"""))
  }

  @Test
  fun aNamespaceIsCoveredByTheBackupsThatTakeItAndToldInPart() {
    assertEquals(emptyList<String>(), covers(media, backup(spec = """"includedNamespaces":["media"]""")).single().notes.map { it.en() })
    assertEquals(emptyList<Cover>(), covers(media, backup(spec = """"includedNamespaces":["shop"]""")))
    listOf(""""includedResources":["secrets"]""", """"excludedResources":["pvc"]""", """"labelSelector":{"matchLabels":{"app":"web"}}""")
      .forEach { assertEquals(it, listOf("part of it"), covers(media, backup(spec = it)).single().notes.map { n -> n.en() }) }
  }

  @Test
  fun whatABackupMayLackIsSaid() {
    val partial = covers(web, backup(phase = "PartiallyFailed")).single()
    assertEquals(listOf("partly failed"), partial.notes.map { it.en() })
    assertTrue(partial.look)
    val bare = covers(data, backup(status = "")).single()
    assertEquals("a claim without the files of its volume", listOf("no volume snapshot"), bare.notes.map { it.en() })
    assertEquals("the files of the volumes are copied", emptyList<String>(), covers(data, backup(spec = """"defaultVolumesToFsBackup":true""", status = "")).single().notes.map { it.en() })
    assertEquals("a Deployment has no volume of its own", emptyList<String>(), covers(web, backup(status = "")).single().notes.map { it.en() })
  }

  @Test
  fun aKopiurSnapshotCoversTheClaimsItTook() {
    fun snapshot(name: String, claim: String, phase: String = "Succeeded") =
      json("""{"metadata":{"namespace":"media","name":"$name"},"status":{"phase":"$phase","timing":{"startTime":"2026-12-24T03:00:00Z","endTime":"2026-12-24T03:05:00Z"},"resolved":{"sources":[{"pvc":"$claim"}]}}}""")
    val lists = KopiurLists(emptyList(), listOf(snapshot("data-1", "media/data"), snapshot("other", "shop/data"), snapshot("data-2", "media/data", "Failed")), emptyList(), emptyList(), emptyList())
    val read = ModuleRead.of(KopiurModule, lists, now)
    fun of(what: Covered) = IntegrationModules.covers(what, now, { true }) { if (it == IntegrationKind.KOPIUR) read else null }
    val cover = of(data).single()
    assertEquals(Ref("Snapshot", "media", "data-1", "kopiur.home-operations.com"), cover.target)
    assertEquals(Instant.parse("2026-12-24T03:05:00Z"), cover.at)
    assertEquals("it holds files, not objects", emptyList<Cover>(), of(web) + of(media))
  }

  @Test
  fun anIntegrationTurnedOffOrNotReadYetSaysNothing() {
    val read = velero(backup())
    assertEquals(emptyList<Cover>(), IntegrationModules.covers(data, now, { false }) { read })
    assertEquals(emptyList<Cover>(), IntegrationModules.covers(data, now, { true }) { null })
  }

  @Test
  fun aPageListsThemWithTheirAge() {
    val made = Instant.parse("2026-12-23T12:00:00Z")
    val list = Covers.list(covers(data, backup("old", at = "2026-12-21T18:00:00Z"), backup("today", phase = "PartiallyFailed", at = "2026-12-24T15:00:00Z")), made, now)!!
    assertEquals("Backups that cover it", list.title.en())
    assertEquals(listOf("today" to "Velero · 3 h ago · partly failed", "old" to "Velero · 3 d ago · before this one was created"), list.entries.map { it.title to it.detail?.en() })
    assertEquals(listOf(true, false), list.entries.map { it.look })
    assertEquals("Velero · 3 d ago", Covers.list(covers(data, backup("old", at = "2026-12-21T18:00:00Z")), null, now)!!.entries.single().detail?.en())
    assertNull(Covers.list(emptyList(), made, now))
  }

  @Test
  fun whatIsMadeAgainOrNeverRestoredTellsNone() {
    assertTrue(Covers.tells(claims.type))
    assertTrue(Covers.tells(deployments.type))
    assertTrue(Covers.tells(namespaces.type))
    listOf(
      ResourceType("Pod", "", "v1", "pods", true),
      ResourceType("ReplicaSet", "apps", "v1", "replicasets", true),
      ResourceType("Event", "", "v1", "events", true),
      ResourceType("Node", "", "v1", "nodes", false),
      ResourceType("Backup", "velero.io", "v1", "backups", true),
    )
      .forEach { assertFalse(it.kind, Covers.tells(it)) }
  }

  @Test
  fun aNoteIsSaidAfterTheAge() {
    val cover = Cover(Ref("Snapshot", "media", "data-1"), IntegrationKind.KOPIUR, Instant.parse("2026-12-24T17:20:00Z"), listOf(raw("a"), raw("b")))
    assertEquals("Kopiur · 40 min ago · a · b", Covers.list(listOf(cover), null, now)!!.entries.single().detail?.en())
  }
}
