package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The changes Lookout asks of Velero, held to what the velero command line made on a throwaway
 * kind cluster (`src/test/resources/velero/`): the same body, sent to the same place.
 */
class VeleroWritesTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun named(plural: String, name: String) =
    (Json.parseToJsonElement(javaClass.getResource("/velero/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }.first { (it["metadata"] as JsonObject)["name"] == JsonPrimitive(name) }

  private val versions: VersionOf = { _, kind -> if (kind == "DataUpload" || kind == "DataDownload") "v2alpha1" else "v1" }

  @Test
  fun actionsFollowTheState() {
    val daily = named("schedules", "daily")
    assertEquals(
      listOf(WriteAction.VeleroBackupNow("velero", "daily", ""), WriteAction.VeleroPause("/p", "velero", "daily", pause = true)),
      VeleroWrites.actions("Schedule", daily, "/p"),
    )
    // A paused schedule unpauses; one Velero cannot read has no backup to make.
    assertEquals(listOf(WriteAction.VeleroBackupNow("velero", "weekly-offsite", ""), WriteAction.VeleroPause("/p", "velero", "weekly-offsite", pause = false)), VeleroWrites.actions("Schedule", named("schedules", "weekly-offsite"), "/p"))
    assertEquals(listOf(WriteAction.VeleroPause("/p", "velero", "broken", pause = true)), VeleroWrites.actions("Schedule", named("schedules", "broken"), "/p"))
    val done = named("backups", "media-fs2")
    val uid = ((done["metadata"] as JsonObject)["uid"] as JsonPrimitive).content
    assertEquals(listOf(WriteAction.VeleroRestore("velero", "media-fs2", ""), WriteAction.VeleroDeleteBackup("velero", "media-fs2", uid)), VeleroWrites.actions("Backup", done, "/p").filter { it !is WriteAction.VeleroDownload })
    // Velero restores only a backup whose files were written.
    assertEquals(listOf("VeleroDeleteBackup"), VeleroWrites.actions("Backup", named("backups", "offsite-try"), "/p").filter { it !is WriteAction.VeleroDownload }.map { it::class.simpleName })
    assertEquals(listOf("VeleroRestore", "VeleroDeleteBackup"), VeleroWrites.actions("Backup", named("backups", "daily-20261208050023"), "/p").filter { it !is WriteAction.VeleroDownload }.map { it::class.simpleName })
  }

  @Test
  fun namesAreTheTimeOfTheAskAsVeleroWritesThem() {
    assertEquals("daily-20261208050023", VeleroWrites.timestamped("daily", Instant.parse("2026-12-08T05:00:23.700Z")))
  }

  @Test
  fun aBackupFromAScheduleIsWhatVeleroMakesOfIt() {
    val schedule = named("schedules", "daily")
    val made = named("backups", "daily-20261208050023")
    val body = json(VeleroWrites.backupFromSchedule(schedule, "daily-20261208050023", "v1"))
    assertEquals(JsonPrimitive("velero.io/v1"), body["apiVersion"])
    assertEquals(JsonPrimitive("Backup"), body["kind"])
    val meta = body["metadata"] as JsonObject
    assertEquals(JsonPrimitive("daily-20261208050023"), meta["name"])
    assertEquals(JsonPrimitive("velero"), meta["namespace"])
    assertEquals(json("""{"velero.io/schedule-name":"daily"}"""), meta["labels"])
    // The server fills in the rest of the spec; what the request names is the template, as the server took it.
    val sent = body["spec"] as JsonObject
    val kept = made["spec"] as JsonObject
    sent.forEach { (k, v) -> assertEquals(k, v, kept[k]) }
  }

  @Test
  fun aBackupFromAScheduleKeepsItsTemplateLabelsAndOwner() {
    val schedule =
      json(
        """{"apiVersion":"velero.io/v1","metadata":{"name":"s","namespace":"velero","uid":"u-1","labels":{"team":"a"},"annotations":{"kubectl.kubernetes.io/last-applied-configuration":"{}","note":"x"}},
        "spec":{"schedule":"0 2 * * *","useOwnerReferencesInBackup":true,"template":{"metadata":{"labels":{"tier":"gold"}},"ttl":"24h0m0s"}}}"""
      )
    val meta = json(VeleroWrites.backupFromSchedule(schedule, "s-1", "v1"))["metadata"] as JsonObject
    assertEquals(json("""{"tier":"gold","velero.io/schedule-name":"s"}"""), meta["labels"])
    assertEquals(json("""{"note":"x"}"""), meta["annotations"])
    assertEquals(Json.parseToJsonElement("""[{"apiVersion":"velero.io/v1","kind":"Schedule","name":"s","uid":"u-1","controller":true}]"""), meta["ownerReferences"])
  }

  @Test
  fun backUpNowReadsTheScheduleThenPostsTheBackup() = runTest {
    server.enqueue(MockResponse(body = named("schedules", "daily").toString()))
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(WriteAction.VeleroBackupNow("velero", "daily", "daily-20261208050023"), dryRun = true, versionOf = versions)
    assertEquals("/apis/velero.io/v1/namespaces/velero/schedules/daily", server.takeRequest().target)
    val post = server.takeRequest()
    assertEquals("POST", post.method)
    assertEquals("/apis/velero.io/v1/namespaces/velero/backups?fieldManager=lookout&dryRun=All", post.target)
    assertEquals(sent.body, post.body!!.utf8())
  }

  @Test
  fun pauseIsAMergePatchOfTheSpec() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.VeleroPause("/apis/velero.io/v1/namespaces/velero/schedules/daily", "velero", "daily", pause = true), dryRun = false, versionOf = versions)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("application/merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"spec":{"paused":true}}""", r.body!!.utf8())
  }

  @Test
  fun aRestoreTakesTheWholeBackup() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.VeleroRestore("velero", "media-fs2", "media-fs2-20261208060055"), dryRun = true, versionOf = versions)
    val r = server.takeRequest()
    assertEquals("/apis/velero.io/v1/namespaces/velero/restores?fieldManager=lookout&dryRun=All", r.target)
    assertEquals(
      json("""{"apiVersion":"velero.io/v1","kind":"Restore","metadata":{"name":"media-fs2-20261208060055","namespace":"velero"},"spec":{"backupName":"media-fs2","includedNamespaces":["*"]}}"""),
      json(r.body!!.utf8()),
    )
    // As the velero command line asked it of the server, which filled in the rest.
    val made = named("restores", "media-fs2-20261208060055")["spec"] as JsonObject
    assertEquals(made["backupName"], JsonPrimitive("media-fs2"))
    assertEquals(made["includedNamespaces"], Json.parseToJsonElement("""["*"]"""))
  }

  @Test
  fun aBackupIsDeletedThroughADeleteBackupRequest() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.VeleroDeleteBackup("velero", "media-fs2", "u-42"), dryRun = false, versionOf = versions)
    val r = server.takeRequest()
    assertEquals("POST", r.method)
    assertEquals("/apis/velero.io/v1/namespaces/velero/deletebackuprequests?fieldManager=lookout", r.target)
    assertEquals(
      json(
        """{"apiVersion":"velero.io/v1","kind":"DeleteBackupRequest","metadata":{"generateName":"media-fs2-","namespace":"velero",
        "labels":{"velero.io/backup-name":"media-fs2","velero.io/backup-uid":"u-42"}},"spec":{"backupName":"media-fs2"}}"""
      ),
      json(r.body!!.utf8()),
    )
  }

  @Test
  fun aClusterThatServesNoKnownVersionIsRefusedBeforeAnyRequest() = runTest {
    val error = runCatching { writes().apply(WriteAction.VeleroRestore("velero", "b", "b-1"), dryRun = true, versionOf = { _, _ -> null }) }.exceptionOrNull()
    assertEquals(true, error is casa.nerds.lookout.text.TxtException)
    assertEquals(0, server.requestCount)
  }
}
