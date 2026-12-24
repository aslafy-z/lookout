package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.KopiurPages
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The snapshots a repository's page counts and lists, on objects Kopiur 0.11.4 wrote on a
 * throwaway kind cluster (`src/test/resources/kopiur/shared-repository/`, `dev/kopiur/capture.py
 * --out shared-repository`): a ClusterRepository `shared` that policies of `team-a`, `team-b` and
 * `team-c` back up into (two scheduled snapshots in `team-a`, one by hand in the others, one in
 * `team-b` waiting on a claim that does not exist), and a Repository `local` of `team-c` with one
 * snapshot. Kopiur scanned both repositories at bootstrap, before any snapshot, and wrote 0 in
 * `status.storageStats.snapshotCount`. Read 45 s after the capture.
 */
class KopiurRepositorySnapshotsTest {

  private val now = Instant.parse("2026-12-09T03:01:00Z")

  private fun list(plural: String): List<JsonObject> =
    (Json.parseToJsonElement(javaClass.getResource("/kopiur/shared-repository/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private fun name(o: JsonObject) = ((o["metadata"] as JsonObject)["name"] as JsonPrimitive).content

  private val snapshots = list("snapshots")
  private val policies = list("snapshotpolicies")
  private val shared = list("clusterrepositories").single()
  private val local = list("repositories").single()

  @Test
  fun aSnapshotGoesToTheRepositoryItsRunFrozeOrItsPolicyNames() {
    val byName = snapshots.associateBy { "${((it["metadata"] as JsonObject)["namespace"] as JsonPrimitive).content}/${name(it)}" }
    assertEquals(Ref("ClusterRepository", null, "shared", KopiurPages.GROUP), KopiurPages.repositoryOf(byName.getValue("team-a/app-often-20261209030000"), policies))
    assertEquals(Ref("Repository", "team-c", "local", KopiurPages.GROUP), KopiurPages.repositoryOf(byName.getValue("team-c/app-local-manual-1"), policies))
    // A snapshot that has not run names its repository through its policy only.
    val waiting = byName.getValue("team-b/missing-claim-manual-1")
    assertEquals(Ref("ClusterRepository", null, "shared", KopiurPages.GROUP), KopiurPages.repositoryOf(waiting, policies))
    assertNull(KopiurPages.repositoryOf(waiting, emptyList()))
    fun of(text: String) = Json.parseToJsonElement(text).jsonObject
    val elsewhere = of("""{"metadata":{"name":"now","namespace":"media"},"spec":{"policyRef":{"name":"photos","namespace":"backups"}}}""")
    fun recipe(namespace: String) = of("""{"metadata":{"name":"photos","namespace":"$namespace"},"spec":{"repository":{"kind":"Repository","name":"local"}}}""")
    assertEquals(Ref("Repository", "backups", "local", KopiurPages.GROUP), KopiurPages.repositoryOf(elsewhere, listOf(recipe("media"), recipe("backups"))))
  }

  @Test
  fun aClusterRepositoryCountsTheSnapshotsOfEveryNamespace() {
    val held = KopiurPages.heldBy("ClusterRepository", shared, snapshots, policies)
    assertEquals(5, held.size)
    val page = KopiurPages.repository("ClusterRepository", shared, now, held).en()
    assertEquals("Ready", page.headline)
    // Four ended well (the waiting one holds nothing yet); the size is the newest of each of the three sources.
    assertEquals(Stat("4", "snapshots"), page.stats[0])
    assertEquals(Stat("9 MiB", "size"), page.stats[1])
    // Kopiur's own count is the one of its scan at bootstrap, told with its time.
    assertEquals("0 snapshots · 0 B · 8 min ago", page.rows.first { it.first == "In the repository at the last scan" }.second)
    assertTrue(page.rows.none { it.first == "Snapshots found" })
    assertEquals(listOf("Snapshots in team-a", "Snapshots in team-b", "Snapshots in team-c"), page.lists.map { it.first })
    assertEquals(listOf("app-often-20261209030000", "app-often-20261209025202"), page.lists[0].second.map { it.title })
    // The snapshot that waits comes before the one that ended well.
    assertEquals(listOf("missing-claim-manual-1", "app-manual-1"), page.lists[1].second.map { it.title })
    assertEquals(listOf("app-manual-1"), page.lists[2].second.map { it.title })
    assertNull(page.listTitle)
  }

  @Test
  fun aRepositoryListsItsOwnNamespaceUnderOneTitle() {
    val held = KopiurPages.heldBy("Repository", local, snapshots, policies)
    val page = KopiurPages.repository("Repository", local, now, held).en()
    assertEquals(Stat("1", "snapshot"), page.stats[0])
    assertEquals(Stat("3 MiB", "size"), page.stats[1])
    assertEquals("Snapshots", page.listTitle)
    assertEquals(listOf("app-local-manual-1"), page.entries.map { it.title })
    assertTrue(page.lists.isEmpty())
  }

  @Test
  fun snapshotsThatCouldNotBeReadAreNotCounted() {
    val page = KopiurPages.repository("ClusterRepository", shared, now, held = null).en()
    assertTrue(page.stats.none { it.label == "snapshots" || it.label == "size" })
    assertEquals("0 snapshots · 0 B · 8 min ago", page.rows.first { it.first == "In the repository at the last scan" }.second)
  }

  @Test
  fun theNamespacesAllowedAreSaidOnce() {
    val listed = KopiurPages.repository("ClusterRepository", shared, now).en()
    assertEquals(listOf("team-a, team-b, team-c"), listed.rows.filter { it.first == "Namespaces allowed" }.map { it.second })
    assertTrue(listed.rows.none { it.first == "Namespaces using it" })
    // A selector does not name them: Kopiur's count of the namespaces it resolves to goes beside it.
    val spec = shared["spec"] as JsonObject
    val bySelector = JsonObject(shared + ("spec" to JsonObject(spec + ("allowedNamespaces" to Json.parseToJsonElement("""{"selector":{"matchLabels":{"backups":"on"}}}""")))))
    assertEquals("backups=on · 3 namespaces", KopiurPages.repository("ClusterRepository", bySelector, now).en().rows.first { it.first == "Namespaces allowed" }.second)
  }

  @Test
  fun aClusterRepositoryIsReadInTheNamespacesItAllowsByName() {
    assertEquals(listOf("team-a", "team-b", "team-c"), KopiurPages.namespacesOf("ClusterRepository", shared))
    assertEquals(listOf("team-c"), KopiurPages.namespacesOf("Repository", local))
  }
}
