package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
      listOf(VeleroWrites.BackupNow("velero", "daily", ""), VeleroWrites.Pause("/p", "velero", "daily", pause = true)),
      VeleroWrites.actions("Schedule", daily, "/p"),
    )
    // A paused schedule unpauses; one Velero cannot read has no backup to make.
    assertEquals(listOf(VeleroWrites.BackupNow("velero", "weekly-offsite", ""), VeleroWrites.Pause("/p", "velero", "weekly-offsite", pause = false)), VeleroWrites.actions("Schedule", named("schedules", "weekly-offsite"), "/p"))
    assertEquals(listOf(VeleroWrites.Pause("/p", "velero", "broken", pause = true)), VeleroWrites.actions("Schedule", named("schedules", "broken"), "/p"))
    val done = named("backups", "media-fs2")
    val uid = ((done["metadata"] as JsonObject)["uid"] as JsonPrimitive).content
    assertEquals(listOf(VeleroWrites.Restore("velero", "media-fs2", ""), VeleroWrites.DeleteBackup("velero", "media-fs2", uid)), VeleroWrites.actions("Backup", done, "/p").filter { it !is VeleroWrites.Download })
    // Velero restores only a backup whose files were written.
    assertEquals(listOf("DeleteBackup"), VeleroWrites.actions("Backup", named("backups", "offsite-try"), "/p").filter { it !is VeleroWrites.Download }.map { it::class.simpleName })
    assertEquals(listOf("Restore", "DeleteBackup"), VeleroWrites.actions("Backup", named("backups", "daily-20261208050023"), "/p").filter { it !is VeleroWrites.Download }.map { it::class.simpleName })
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
    val sent = writes().apply(VeleroWrites.BackupNow("velero", "daily", "daily-20261208050023"), dryRun = true, versionOf = versions)
    assertEquals("/apis/velero.io/v1/namespaces/velero/schedules/daily", server.takeRequest().target)
    val post = server.takeRequest()
    assertEquals("POST", post.method)
    assertEquals("/apis/velero.io/v1/namespaces/velero/backups?fieldManager=lookout&dryRun=All", post.target)
    assertEquals(sent.body, post.body!!.utf8())
  }

  @Test
  fun pauseIsAMergePatchOfTheSpec() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(VeleroWrites.Pause("/apis/velero.io/v1/namespaces/velero/schedules/daily", "velero", "daily", pause = true), dryRun = false, versionOf = versions)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("application/merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"spec":{"paused":true}}""", r.body!!.utf8())
  }

  @Test
  fun aRestoreTakesTheWholeBackup() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(VeleroWrites.Restore("velero", "media-fs2", "media-fs2-20261208060055"), dryRun = true, versionOf = versions)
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

  private fun backupOf(vararg namespaces: String): JsonObject =
    json("""{"metadata":{"namespace":"velero","name":"b","uid":"u"},"spec":{"includedNamespaces":[${namespaces.joinToString(",") { "\"$it\"" }}]},"status":{"phase":"Completed"}}""")

  private fun restoreOf(vararg namespaces: String): VeleroWrites.Restore = VeleroWrites.actions("Backup", backupOf(*namespaces), "/p").filterIsInstance<VeleroWrites.Restore>().single()

  @Test
  fun aBackupOfSeveralNamespacesAsksWhichToPutBack() {
    val restore = restoreOf("media", "shop")
    assertEquals("Pick what to put back", restore.asks?.en())
    val pick = restore.parts.filterIsInstance<WritePart.Pick>().single()
    assertEquals(listOf("media", "shop", "*"), pick.choices)
    assertEquals("none is picked for the person", "", pick.picked)
    val one = pick.pick("shop") as VeleroWrites.Restore
    assertEquals("shop", one.only)
    assertNull(one.asks)
    assertEquals("shop", one.parts.filterIsInstance<WritePart.Pick>().single().picked)
    assertEquals(R.string.write_velero_restore_effect, (pick.pick("*") as VeleroWrites.Restore).effect)
    assertNotEquals(R.string.write_velero_restore_effect, one.effect)
  }

  @Test
  fun aBackupOfOneOrOfAllHasNoneToPick() {
    listOf(restoreOf(), restoreOf("*"), restoreOf("media"), restoreOf("med*", "shop")).forEach {
      assertNull(it.asks)
      assertEquals(emptyList<WritePart>(), it.parts.filterIsInstance<WritePart.Pick>())
      assertEquals(R.string.write_velero_restore_effect, it.effect)
    }
  }

  @Test
  fun aRestoreTakesOneNamespaceOrOneKindOfIt() = runTest {
    fun spec(): JsonElement? = json(server.takeRequest().body!!.utf8())["spec"]
    repeat(3) { server.enqueue(MockResponse(body = "{}")) }
    val whole = VeleroWrites.Restore("velero", "b", "b-1", listOf("media", "shop"), only = "shop")
    writes().apply(whole, dryRun = true, versionOf = versions)
    assertEquals(json("""{"backupName":"b","includedNamespaces":["shop"]}"""), spec())
    writes().apply(whole.copy(only = VeleroWrites.ALL), dryRun = true, versionOf = versions)
    assertEquals(json("""{"backupName":"b","includedNamespaces":["*"]}"""), spec())
    val kind = VeleroWrites.Restore("velero", "b", "b-1", only = "shop", resource = "deployments.apps")
    writes().apply(kind, dryRun = true, versionOf = versions)
    assertEquals(json("""{"backupName":"b","includedNamespaces":["shop"],"includedResources":["deployments.apps"]}"""), spec())
    assertEquals(listOf("shop · deployments.apps", "Restore b-1"), kind.parts.filterIsInstance<WritePart.Names>().map { it.line.en() })
    assertEquals(3, setOf(whole.copy(only = VeleroWrites.ALL).effect, whole.effect, kind.effect).size)
  }

  @Test
  fun aRestoreWithNothingPickedIsNeverSent() = runTest {
    val asked = runCatching { writes().apply(restoreOf("media", "shop").copy(restore = "b-1"), dryRun = true, versionOf = versions) }.exceptionOrNull()
    assertEquals(true, asked is casa.nerds.lookout.text.TxtException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun whatCarriesFilesComesBackWithItsNamespaceOnly() {
    listOf("PersistentVolumeClaim", "PersistentVolume", "Pod", "VolumeSnapshot", "VolumeSnapshotContent").forEach { assertFalse(it, VeleroWrites.standsAlone(it)) }
    listOf("ConfigMap", "Secret", "Deployment", "Certificate").forEach { assertTrue(it, VeleroWrites.standsAlone(it)) }
  }

  @Test
  fun aBackupIsDeletedThroughADeleteBackupRequest() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(VeleroWrites.DeleteBackup("velero", "media-fs2", "u-42"), dryRun = false, versionOf = versions)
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
    val error = runCatching { writes().apply(VeleroWrites.Restore("velero", "b", "b-1"), dryRun = true, versionOf = { _, _ -> null }) }.exceptionOrNull()
    assertEquals(true, error is casa.nerds.lookout.text.TxtException)
    assertEquals(0, server.requestCount)
  }
}
