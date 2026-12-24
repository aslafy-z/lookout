package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.KopiurLists
import casa.nerds.lookout.integrations.KopiurModule
import casa.nerds.lookout.integrations.KopiurPages
import casa.nerds.lookout.integrations.KopiurTrouble
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What of Kopiur Now lists, from what Kopiur 0.11.4 wrote on a throwaway kind cluster, and objects written by hand for what it did not. */
class AttentionKopiurTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun list(plural: String): List<JsonObject> =
    (Json.parseToJsonElement(javaClass.getResource("/kopiur/$plural.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private data class Line(val kind: String, val namespace: String, val name: String, val failing: Boolean, val trouble: String)

  private fun kopiur(now: Instant, schedules: List<JsonObject> = list("snapshotschedules"), snapshots: List<JsonObject> = list("snapshots"), restores: List<JsonObject> = list("restores"), maintenances: List<JsonObject> = list("maintenances")) =
    KopiurModule.problems(KopiurLists(schedules, snapshots, list("repositories") + list("clusterrepositories"), restores, maintenances), now)

  @Test
  fun theKindClusterAsKopiurLeftIt() {
    val items = kopiur(Instant.parse("2026-12-09T01:23:00Z"))
    assertEquals(
      listOf(
        // What fails, by name: the schedule whose hook fails, the repository Kopiur cannot reach, the restore of a snapshot that is gone.
        Line("SnapshotSchedule", "media", "notes-often", true, KopiurTrouble.SNAPSHOT_FAILED),
        Line("Repository", "media", "offsite", true, KopiurTrouble.REPOSITORY),
        Line("Restore", "media", "photos-old", true, KopiurTrouble.RESTORE_FAILED),
      ),
      items.map { Line(it.kind, it.namespace, it.name, it.failing, it.trouble) },
    )
    assertTrue(items[0].message.en(), items[0].message.en().startsWith("1 snapshot failed in the last day, 50 s ago: beforeSnapshot hook #0 (HttpRequest) failed"))
  }

  @Test
  fun snapshotsThatWaitAreToldOnceTheyWaitLong() {
    // An hour on, the claim of database is still missing and home has no credentials for the shared repository.
    val items = kopiur(Instant.parse("2026-12-09T02:20:00Z"), restores = emptyList())
    val waiting = items.filter { it.trouble == KopiurTrouble.SNAPSHOT_WAITING }
    assertEquals(listOf("home" to "config-hourly-20261209010959", "media" to "database-nightly-20261209010959"), waiting.map { it.namespace to it.name })
    assertTrue(waiting.all { !it.failing })
    // The schedules' next runs went by unwritten: they are late.
    assertTrue(items.any { it.trouble == KopiurTrouble.SCHEDULE_LATE && it.name == "photos-hourly" })
    // A schedule that failed and is late since is told for both, each under its own key.
    assertEquals(setOf(KopiurTrouble.SNAPSHOT_FAILED, KopiurTrouble.SCHEDULE_LATE), items.filter { it.name == "notes-often" }.map { it.trouble }.toSet())
    assertEquals(items.size, items.map { it.id.key }.toSet().size)
  }

  @Test
  fun aScheduleWhosePolicyDoesNotExist() {
    val schedule = json("""{"metadata":{"name":"dump","namespace":"media","creationTimestamp":"2026-12-09T00:00:00Z"},"spec":{"policyRef":{"name":"dump"}},"status":{"nextSchedule":{"at":"2026-12-10T01:00:00Z"},"conditions":[{"type":"Ready","status":"True"}]}}""")
    fun told(at: String, gone: Set<Ref>) =
      KopiurModule.problems(KopiurLists(listOf(schedule), emptyList(), emptyList(), emptyList(), emptyList(), gone), Instant.parse(at)).map { Triple(it.trouble, it.failing, it.message.en()) }
    val gone = setOf(Ref("SnapshotPolicy", "media", "dump", KopiurPages.GROUP))
    assertEquals(listOf(Triple(KopiurTrouble.SCHEDULE_BLOCKED, true, "SnapshotPolicy dump does not exist: this schedule takes no snapshot")), told("2026-12-09T01:00:00Z", gone))
    // Applied together, the policy may come a moment later.
    assertEquals(emptyList<Any>(), told("2026-12-09T00:05:00Z", gone))
    assertEquals(emptyList<Any>(), told("2026-12-09T01:00:00Z", emptySet()))
  }

  @Test
  fun aLaterSnapshotHealsTheFailuresOfItsSchedule() {
    val failed = list("snapshots").first { it.toString().contains("notes-often-20261209012201") }
    val healed = json(failed.toString().replace("notes-often-20261209012201", "notes-often-20261209013000").replace("\"phase\":\"Failed\"", "\"phase\":\"Succeeded\"").replace(Regex("\"creationTimestamp\":\"[^\"]+\""), "\"creationTimestamp\":\"2026-12-09T01:30:00Z\""))
    val items = kopiur(Instant.parse("2026-12-09T01:31:00Z"), snapshots = listOf(failed, healed))
    assertEquals(emptyList<String>(), items.filter { it.trouble == KopiurTrouble.SNAPSHOT_FAILED }.map { it.name })
  }

  @Test
  fun aMaintenanceThatKeepsFailing() {
    val maintenance = json("""{"metadata":{"name":"primary","namespace":"media"},"spec":{"repository":{"name":"primary"}},"status":{"full":{"consecutiveFailures":3},"quick":{"consecutiveFailures":0}}}""")
    val item = kopiur(Instant.parse("2026-12-09T01:23:00Z"), schedules = emptyList(), snapshots = emptyList(), restores = emptyList(), maintenances = listOf(maintenance)).single { it.kind == "Maintenance" }
    assertEquals("The full maintenance failed on its last 3 runs", item.message.en())
  }

  @Test
  fun aRestoreThatDoesNotEnd() {
    val restore = json("""{"metadata":{"name":"r","namespace":"media","creationTimestamp":"2026-12-09T00:00:00Z"},"status":{"phase":"Restoring","timing":{"startTime":"2026-12-09T00:00:10Z"}}}""")
    val item = kopiur(Instant.parse("2026-12-09T07:00:00Z"), schedules = emptyList(), snapshots = emptyList(), restores = listOf(restore), maintenances = emptyList()).single { it.kind == "Restore" }
    assertEquals(KopiurTrouble.RESTORE_STUCK, item.trouble)
    assertEquals("Restoring for 6 h", item.message.en())
  }
}
