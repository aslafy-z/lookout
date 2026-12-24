package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * The changes Lookout asks of Kopiur, held to what its kubectl plugin sends, on objects Kopiur
 * 0.11.4 wrote on a throwaway kind cluster (`src/test/resources/kopiur/`).
 */
class KopiurWritesTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun named(plural: String, name: String) =
    (Json.parseToJsonElement(javaClass.getResource("/kopiur/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }.first { (it["metadata"] as JsonObject)["name"] == JsonPrimitive(name) }

  private val versions: VersionOf = { _, _ -> "v1alpha1" }

  @Test
  fun actionsFollowTheState() {
    assertEquals(
      listOf(KopiurWrites.BackupNow("media", "photos", ""), KopiurWrites.Suspend("/p", "media", "photos-hourly", "SnapshotSchedule", suspend = true)),
      KopiurWrites.actions("SnapshotSchedule", named("snapshotschedules", "photos-hourly"), "/p"),
    )
    // A suspended schedule resumes.
    assertEquals(KopiurWrites.Suspend("/p", "media", "archive-weekly", "SnapshotSchedule", suspend = false), KopiurWrites.actions("SnapshotSchedule", named("snapshotschedules", "archive-weekly"), "/p").last())
    assertEquals(listOf(KopiurWrites.BackupNow("media", "photos", ""), KopiurWrites.Suspend("/p", "media", "photos", "SnapshotPolicy", suspend = true)), KopiurWrites.actions("SnapshotPolicy", named("snapshotpolicies", "photos"), "/p"))
    // A snapshot that saved one claim restores into a new one; one that failed or waits does not.
    assertEquals(listOf(KopiurWrites.Restore("media", "photos-hourly-20261209010959", "", "photos-data", "", bytes = 8000035)), KopiurWrites.actions("Snapshot", named("snapshots", "photos-hourly-20261209010959"), "/p"))
    assertEquals(emptyList<WriteAction>(), KopiurWrites.actions("Snapshot", named("snapshots", "notes-often-20261209012201"), "/p"))
    assertEquals(emptyList<WriteAction>(), KopiurWrites.actions("Snapshot", named("snapshots", "database-nightly-20261209010959"), "/p"))
    assertEquals(listOf(KopiurWrites.Run("/p", "media", "primary", "Maintenance", full = false, at = "")), KopiurWrites.actions("Maintenance", named("maintenances", "primary"), "/p"))
    assertEquals(
      listOf(KopiurWrites.Run("/p", "media", "primary-mirror", "RepositoryReplication", full = false, at = ""), KopiurWrites.Suspend("/p", "media", "primary-mirror", "RepositoryReplication", suspend = true)),
      KopiurWrites.actions("RepositoryReplication", named("repositoryreplications", "primary-mirror"), "/p"),
    )
    // A ClusterRepository has no namespace and still suspends.
    assertEquals(listOf(KopiurWrites.Suspend("/p", "", "shared", "ClusterRepository", suspend = true)), IntegrationModules.actions(KopiurPages.GROUP, "ClusterRepository", named("clusterrepositories", "shared"), "/p"))
  }

  @Test
  fun namesAreThePluginsAtTheSecondOfTheAsk() {
    val at = Instant.parse("2026-12-09T01:15:00.700Z")
    assertEquals("photos-manual-20261209011500", KopiurWrites.manualName("photos", at))
    assertEquals("restore-photos-hourly-20261209010959-20261209011500", KopiurWrites.restoreName("photos-hourly-20261209010959", at))
    assertEquals("photos-data-restored-20261209011500", KopiurWrites.restoredClaim("photos-data", at))
    assertEquals(63, KopiurWrites.restoredClaim("a".repeat(80), at).length)
    assertEquals("2026-12-09T01:15:00Z", KopiurWrites.runAt(at))
  }

  @Test
  fun backUpNowPostsASnapshotByHand() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(KopiurWrites.BackupNow("media", "photos", "photos-manual-20261209011500"), dryRun = true, versionOf = versions)
    val post = server.takeRequest()
    assertEquals("POST", post.method)
    assertEquals("/apis/kopiur.home-operations.com/v1alpha1/namespaces/media/snapshots?fieldManager=lookout&dryRun=All", post.target)
    assertEquals(sent.body, post.body!!.utf8())
    val body = json(post.body!!.utf8())
    // What the manual snapshot made on kind holds: its labels and its policy.
    val made = named("snapshots", "photos-manual-20261209011500")
    assertEquals(json("""{"policyRef":{"name":"photos"}}"""), body["spec"])
    assertEquals((made["spec"] as JsonObject)["policyRef"], (body["spec"] as JsonObject)["policyRef"])
    assertEquals(json("""{"kopiur.home-operations.com/origin":"manual","kopiur.home-operations.com/config":"photos"}"""), (body["metadata"] as JsonObject)["labels"])
  }

  @Test
  fun aScheduleBacksUpItsOwnNamespaceWithThePolicyOfTheOneItNames() {
    fun first(ref: String) = KopiurWrites.actions("SnapshotSchedule", json("""{"metadata":{"name":"nightly","namespace":"media"},"spec":{"policyRef":$ref}}"""), "/s").first()
    val elsewhere = KopiurWrites.BackupNow("media", "photos", snapshot = "", policyNamespace = "backups")
    assertEquals(elsewhere, first("""{"name":"photos","namespace":"backups"}"""))
    assertEquals(KopiurWrites.BackupNow("media", "photos", snapshot = ""), first("""{"name":"photos"}"""))
  }

  @Test
  fun aPolicyOfAnotherNamespaceIsNamedWithItInTheSnapshot() {
    val body = json(KopiurWrites.backupNow("media", "photos", "photos-manual-1", "v1alpha1", policyNamespace = "backups"))
    assertEquals("media", (body["metadata"] as JsonObject)["namespace"]?.jsonPrimitive?.content)
    assertEquals(json("""{"policyRef":{"name":"photos","namespace":"backups"}}"""), body["spec"])
  }

  @Test
  fun suspendIsAMergePatchWhereThePluginSetsIt() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(KopiurWrites.Suspend("/s", "media", "photos-hourly", "SnapshotSchedule", suspend = true), dryRun = false, versionOf = versions)
    writes().apply(KopiurWrites.Suspend("/r", "", "shared", "ClusterRepository", suspend = false), dryRun = false, versionOf = versions)
    val schedule = server.takeRequest()
    assertEquals("PATCH", schedule.method)
    assertEquals("application/merge-patch+json; charset=utf-8", schedule.headers["Content-Type"])
    assertEquals("""{"spec":{"schedule":{"suspend":true}}}""", schedule.body!!.utf8())
    assertEquals("""{"spec":{"suspend":false}}""", server.takeRequest().body!!.utf8())
  }

  @Test
  fun aRunIsTheRunRequestedAnnotation() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(KopiurWrites.Run("/m", "media", "primary", "Maintenance", full = true, at = "2026-12-09T01:30:00Z"), dryRun = true, versionOf = versions)
    writes().apply(KopiurWrites.Run("/r", "media", "primary-mirror", "RepositoryReplication", full = false, at = "2026-12-09T01:30:00Z"), dryRun = false, versionOf = versions)
    val maintenance = server.takeRequest()
    assertEquals("/m?fieldManager=lookout&dryRun=All", maintenance.target)
    assertEquals(json("""{"metadata":{"annotations":{"kopiur.home-operations.com/run-requested":"2026-12-09T01:30:00Z","kopiur.home-operations.com/run-mode":"full"}}}"""), json(maintenance.body!!.utf8()))
    assertEquals(json("""{"metadata":{"annotations":{"kopiur.home-operations.com/run-requested":"2026-12-09T01:30:00Z"}}}"""), json(server.takeRequest().body!!.utf8()))
  }

  @Test
  fun aRestoreReadsTheClaimThenMakesANewOneLikeIt() = runTest {
    server.enqueue(MockResponse(body = """{"spec":{"accessModes":["ReadWriteOnce"],"storageClassName":"standard","resources":{"requests":{"storage":"1Gi"}}},"status":{"capacity":{"storage":"1Gi"}}}"""))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(KopiurWrites.Restore("media", "photos-hourly-20261209010959", "restore-photos-hourly-20261209010959-20261209011500", "photos-data", "photos-data-restored-20261209011500"), dryRun = true, versionOf = versions)
    assertEquals("/api/v1/namespaces/media/persistentvolumeclaims/photos-data", server.takeRequest().target)
    val post = server.takeRequest()
    assertEquals("/apis/kopiur.home-operations.com/v1alpha1/namespaces/media/restores?fieldManager=lookout&dryRun=All", post.target)
    assertEquals(
      json(
        """{"apiVersion":"kopiur.home-operations.com/v1alpha1","kind":"Restore","metadata":{"name":"restore-photos-hourly-20261209010959-20261209011500","namespace":"media"},
        "spec":{"source":{"snapshotRef":{"name":"photos-hourly-20261209010959"}},"target":{"pvc":{"name":"photos-data-restored-20261209011500","capacity":"1Gi","accessModes":["ReadWriteOnce"],"storageClassName":"standard"}}}}"""
      ),
      json(post.body!!.utf8()),
    )
    // The restore made on kind took the same source and target shape.
    val made = named("restores", "photos-copy")["spec"] as JsonObject
    assertEquals(json("""{"snapshotRef":{"name":"photos-hourly-20261209010959"}}"""), made["source"])
  }

  @Test
  fun aLostClaimIsMadeAgainUnderItsName() = runTest {
    val gone = MockResponse(code = 404, body = """{"kind":"Status","message":"persistentvolumeclaims \"photos-data\" not found"}""")
    val classes = """{"items":[{"metadata":{"name":"cold"}},{"metadata":{"name":"fast","annotations":{"storageclass.kubernetes.io/is-default-class":"true"}}}]}"""
    val asked = KopiurWrites.Restore("media", "s", "restore-s", "photos-data", "photos-data-restored", bytes = 8_000_000_000)
    server.enqueue(gone)
    server.enqueue(MockResponse(body = classes))
    val refused = runCatching { writes().apply(asked, dryRun = true, versionOf = versions) }.exceptionOrNull()!!
    val again = asked.instead(refused) as KopiurWrites.Restore
    assertEquals(KopiurWrites.Lost(listOf("fast", "cold"), "20Gi", "fast"), again.lost)
    assertEquals(null, asked.instead(IllegalStateException("no")))
    val (size, mode, storageClass) = again.parts.filterIsInstance<WritePart.Pick>()
    assertEquals("ReadWriteOnce", mode.picked)
    assertEquals(listOf("20Gi", "50Gi", "100Gi", "200Gi", "500Gi"), size.choices)
    val picked = (size.pick("50Gi") as KopiurWrites.Restore).parts.filterIsInstance<WritePart.Pick>().last().pick("cold")
    assertEquals(listOf("fast", "cold"), storageClass.choices)
    server.enqueue(gone)
    server.enqueue(MockResponse(body = "{}"))
    val sent = json(writes().apply(picked, dryRun = true, versionOf = versions).body!!)["spec"] as JsonObject
    assertEquals(json("""{"pvc":{"name":"photos-data","capacity":"50Gi","accessModes":["ReadWriteOnce"],"storageClassName":"cold"}}"""), sent["target"])
    val shared = mode.pick("ReadWriteMany")
    server.enqueue(gone)
    server.enqueue(MockResponse(body = "{}"))
    val many = json(writes().apply(shared, dryRun = true, versionOf = versions).body!!)["spec"] as JsonObject
    assertEquals(json("""{"pvc":{"name":"photos-data","capacity":"20Gi","accessModes":["ReadWriteMany"],"storageClassName":"fast"}}"""), many["target"])
    // A claim that came back in between is not written into: the restore goes to a new one again.
    server.enqueue(MockResponse(body = "{}"))
    val back = runCatching { writes().apply(picked, dryRun = false, versionOf = versions) }.exceptionOrNull()!!
    assertEquals(asked, again.instead(back))
  }

  @Test
  fun aSnapshotThatTellsNoSizeAsksForOne() = runTest {
    val asked = KopiurWrites.Restore("media", "s", "restore-s", "photos-data", "photos-data-restored")
    server.enqueue(MockResponse(code = 404, body = """{"kind":"Status","message":"not found"}"""))
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    val again = asked.instead(runCatching { writes().apply(asked, dryRun = true, versionOf = versions) }.exceptionOrNull()!!) as KopiurWrites.Restore
    assertNull(asked.asks)
    assertEquals("Pick a size: the snapshot does not tell how much it holds", again.asks!!.en())
    val size = again.parts.filterIsInstance<WritePart.Pick>().first()
    assertEquals("", size.picked)
    assertEquals("1Gi" to "1Ti", size.choices.first() to size.choices.last())
    assertNull((size.pick("10Gi") as KopiurWrites.Restore).asks)
  }

  @Test
  fun aSizeIsOfferedOverWhatTheSnapshotHolds() {
    assertEquals(listOf("1Gi", "2Gi", "5Gi", "10Gi", "20Gi"), KopiurWrites.sizes(8_000_035))
    assertEquals("1Gi", KopiurWrites.sizes(null).first())
    assertEquals(listOf("50Ti"), KopiurWrites.sizes(Long.MAX_VALUE))
  }

  @Test
  fun aClusterThatServesNoKnownVersionIsRefusedBeforeAnyRequest() = runTest {
    val error = runCatching { writes().apply(KopiurWrites.BackupNow("media", "photos", "p-1"), dryRun = true, versionOf = { _, _ -> null }) }.exceptionOrNull()
    assertEquals(true, error is casa.nerds.lookout.text.TxtException)
    assertEquals(0, server.requestCount)
  }
}
