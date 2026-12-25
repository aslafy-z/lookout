package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryEn
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudNativePgPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val now = Instant.parse("2026-12-05T12:00:00Z")

  private fun database(status: String, annotations: String = "") =
    json("""{"metadata":{"namespace":"media","name":"pg-main","creationTimestamp":"2026-01-01T00:00:00Z"$annotations},"spec":{"instances":3,"storage":{"size":"20Gi","storageClass":"fast"},"backup":{"barmanObjectStore":{}}},"status":$status}""")

  @Test
  fun aHealthyDatabase() {
    val page =
      CloudNativePgPages.database(
        database(
          """{"instances":3,"readyInstances":3,"currentPrimary":"pg-main-1","currentPrimaryTimestamp":"2026-11-23T12:00:00Z","targetPrimary":"pg-main-1","phase":"Cluster in healthy state",
          "instanceNames":["pg-main-1","pg-main-2","pg-main-3"],"instancesStatus":{"healthy":["pg-main-1","pg-main-2","pg-main-3"]},
          "lastSuccessfulBackup":"2026-12-05T02:00:00Z","writeService":"pg-main-rw","readService":"pg-main-ro",
          "conditions":[{"type":"ContinuousArchiving","status":"True"}]}"""
        ),
        now,
      ).en()
    assertEquals("Healthy", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("3/3", "instances ready"), Stat("pg-main-1", "primary"), Stat("10 h ago", "last backup")), page.stats)
    assertEquals(Entry("pg-main-1", "primary · healthy", ok = true, target = Ref("Pod", "media", "pg-main-1")), page.entries[0])
    assertEquals("replica · healthy", page.entries[1].detail)
    assertEquals(listOf("read-write" to Ref("Service", "media", "pg-main-rw"), "read-only" to Ref("Service", "media", "pg-main-ro")), page.links)
    assertEquals("20Gi · fast", page.rows.first { it.first == "Storage" }.second)
    assertFalse(page.rows.any { it.first == "Target primary" })
    // The headline says the phase, a tile names the primary.
    assertFalse(page.rows.any { it.first == "Phase" })
    assertEquals("12 d ago", page.rows.single { it.first == "Primary since" }.second)
  }

  @Test
  fun aDatabaseWithoutAPrimary() {
    val obj = database("""{"instances":3,"readyInstances":0,"phase":"Setting up primary"}""")
    assertEquals(Trouble("No primary: Setting up primary", failing = true), CloudNativePgPages.databaseTrouble(obj, now)?.en())
    val page = CloudNativePgPages.database(obj, now).en()
    assertEquals("No primary", page.headline)
    assertEquals(Stat("none", "primary", true), page.stats[1])
    assertEquals(Stat("never", "last backup", true), page.stats[2])
  }

  @Test
  fun aDatabaseFailingOver() {
    val obj = database("""{"instances":3,"readyInstances":2,"currentPrimary":"pg-main-1","targetPrimary":"pending","phase":"Failing over"}""")
    assertEquals(Trouble("No primary: pg-main-1 is lost, a failover is choosing its replacement", failing = true), CloudNativePgPages.databaseTrouble(obj, now)?.en())
  }

  @Test
  fun aDatabaseWithAnInstanceDown() {
    val obj =
      database(
        """{"instances":3,"readyInstances":2,"currentPrimary":"pg-main-1","targetPrimary":"pg-main-1","phase":"Waiting for the instances to become active",
        "instanceNames":["pg-main-1","pg-main-2","pg-main-3"],"instancesStatus":{"healthy":["pg-main-1","pg-main-2"],"failed":["pg-main-3"]}}"""
      )
    assertEquals(Trouble("2 of 3 instances ready: Waiting for the instances to become active", failing = false), CloudNativePgPages.databaseTrouble(obj, now)?.en())
    val page = CloudNativePgPages.database(obj, now).en()
    assertEquals("Degraded", page.headline)
    assertEquals(Stat("2/3", "instances ready", true), page.stats[0])
    assertEquals(false, page.entries[2].ok)
  }

  /** [ready] of three instances, those of [names] fenced; pg-main-1 is the primary. */
  private fun fenced(names: String, ready: Int = 2) =
    database(
      """{"instances":3,"readyInstances":$ready,"currentPrimary":"pg-main-1","targetPrimary":"pg-main-1","phase":"Waiting for the instances to become active",
        "instanceNames":["pg-main-1","pg-main-2","pg-main-3"],"instancesStatus":{"healthy":["pg-main-1","pg-main-3"],"failed":["pg-main-2"]}}""",
      ""","annotations":{"cnpg.io/fencedInstances":${JsonPrimitive(names)}}""",
    )

  @Test
  fun anInstanceFencedByHandIsNoBrokenOne() {
    val obj = fenced("""["pg-main-2"]""")
    assertEquals(Trouble("Fenced, stopped by hand: pg-main-2", failing = false), CloudNativePgPages.databaseTrouble(obj, now)?.en())
    val page = CloudNativePgPages.database(obj, now).en()
    assertEquals(EntryEn("pg-main-2", "replica · fenced", target = Ref("Pod", "media", "pg-main-2"), look = true), page.entries[1])
    assertEquals("PostgreSQL stays stopped until the annotation cnpg.io/fencedInstances is removed", page.rows.single { it.first == "Fence" }.second)
  }

  /** pg-main-2 diverged, and is out of the cluster; the fence holds [names]. */
  private fun diverged(names: String, ready: Int = 2) =
    database(
      """{"instances":3,"readyInstances":$ready,"currentPrimary":"pg-main-1","targetPrimary":"pg-main-1","phase":"Waiting for the instances to become active",
        "instanceNames":["pg-main-1","pg-main-2","pg-main-3"],"instancesStatus":{"healthy":["pg-main-1","pg-main-3"],"replicating":["pg-main-2"]},
        "divergedInstances":{"pg-main-2":{"timeLineID":3,"primaryTimeLineID":4,"forkLSN":"0/5000060","replayLSN":"0/6000000","detectedAt":"2026-12-05T11:00:00Z","parked":true}}}""",
      ""","annotations":{"cnpg.io/fencedInstances":${JsonPrimitive(names)}}""",
    )

  @Test
  fun aReplicaThatDivergedIsToRebuildAndNotFencedByHand() {
    val obj = diverged("""["pg-main-2"]""")
    assertEquals(Trouble("Diverged from the primary, to rebuild: pg-main-2", failing = false), CloudNativePgPages.databaseTrouble(obj, now)?.en())
    val page = CloudNativePgPages.database(obj, now).en()
    assertEquals(EntryEn("pg-main-2", "replica · diverged", target = Ref("Pod", "media", "pg-main-2"), look = true), page.entries[1])
    assertEquals("Deletes the volume, with the writes the primary never had:\nkubectl cnpg destroy -n media pg-main pg-main-2", page.rows.single { it.first == "Rebuild" }.second)
    assertFalse(page.rows.any { it.first == "Fence" })
    // The operator may not have fenced it yet: it still counts as ready.
    assertEquals("Diverged from the primary, to rebuild: pg-main-2", CloudNativePgPages.databaseTrouble(diverged("[]", ready = 3), now)?.en()?.message)
    val both = CloudNativePgPages.databaseTrouble(diverged("""["pg-main-2","pg-main-3"]""", ready = 1), now)
    assertEquals("Diverged from the primary, to rebuild: pg-main-2 · Fenced, stopped by hand: pg-main-3", both?.en()?.message)
    assertEquals("1 of 3 instances ready: Waiting for the instances to become active", CloudNativePgPages.databaseTrouble(diverged("""["pg-main-2"]""", ready = 1), now)?.en()?.message)
  }

  @Test
  fun aPrimaryLostWithReplicasThatAllDivergedIsNotReplaced() {
    fun lost(condition: String, target: String = "pending") =
      database(
        """{"instances":2,"readyInstances":0,"currentPrimary":"pg-main-1","targetPrimary":"$target","phase":"Failing over","instanceNames":["pg-main-1","pg-main-2"],"instancesStatus":{"failed":["pg-main-1"],"replicating":["pg-main-2"]},
          "divergedInstances":{"pg-main-2":{"parked":true}},"conditions":[{"type":"NoPromotableInstance","status":"$condition"}]}"""
      )
    val none = Trouble("No primary: pg-main-1 is lost, and no replica can replace it, all diverged from it", failing = true)
    assertEquals(none, CloudNativePgPages.databaseTrouble(lost("True"), now)?.en())
    assertEquals("the operator starts no failover", none, CloudNativePgPages.databaseTrouble(lost("True", target = "pg-main-1"), now)?.en())
    for (condition in listOf("True", "False")) assertFalse("their volumes may be all that is left", CloudNativePgPages.database(lost(condition, target = "pg-main-1"), now).en().rows.any { it.first == "Rebuild" })
    assertEquals("No primary: pg-main-1 is lost, a failover is choosing its replacement", CloudNativePgPages.databaseTrouble(lost("False"), now)?.en()?.message)
  }

  @Test
  fun aFencedPrimaryStopsTheDatabase() {
    val message = "No primary: pg-main-1 is fenced, stopped by hand"
    assertEquals(Trouble(message, failing = true), CloudNativePgPages.databaseTrouble(fenced("""["pg-main-1"]"""), now)?.en())
    assertEquals("a star fences them all", Trouble(message, failing = true), CloudNativePgPages.databaseTrouble(fenced("""["*"]""", ready = 0), now)?.en())
  }

  @Test
  fun aFenceHidesNoOtherInstanceDown() {
    val down = Trouble("1 of 3 instances ready: Waiting for the instances to become active", failing = false)
    assertEquals(down, CloudNativePgPages.databaseTrouble(fenced("""["pg-main-2"]""", ready = 1), now)?.en())
    val broken = Trouble("2 of 3 instances ready: Waiting for the instances to become active", failing = false)
    for (names in listOf("[]", "", "pg-main-2", """["pg-main-9"]""")) assertEquals(names, broken, CloudNativePgPages.databaseTrouble(fenced(names), now)?.en())
  }

  private fun running(rest: String) = database("""{"instances":3,"readyInstances":3,"currentPrimary":"pg-main-1","targetPrimary":"pg-main-1",$rest}""")

  @Test
  fun aDatabaseWhoseWalIsNotArchived() {
    fun since(at: String) = running(""""conditions":[{"type":"ContinuousArchiving","status":"False","reason":"ContinuousArchivingFailing","message":"exit status 4","lastTransitionTime":"$at"}]""")
    val old = since("2026-12-01T00:00:00Z")
    assertEquals(Trouble("WAL archiving is failing: ContinuousArchivingFailing: exit status 4", failing = false), CloudNativePgPages.databaseTrouble(old, now)?.en())
    assertEquals("Degraded", CloudNativePgPages.database(old, now).en().headline)
    // One upload that failed a moment ago is no item yet; its page says so already.
    val fresh = since(now.minusSeconds(120).toString())
    assertNull(CloudNativePgPages.databaseTrouble(fresh, now))
    assertEquals("Degraded", CloudNativePgPages.database(fresh, now).en().headline)
  }

  @Test
  fun aDatabaseItsOperatorStoppedWorkingOn() {
    fun stopped(phase: String, since: Instant, reason: String = "Unknown plugin: 'barman-cloud'") =
      running(""""phase":"$phase","phaseReason":"$reason","conditions":[{"type":"Ready","status":"False","lastTransitionTime":"$since"}]""")
    val plugin = "Cluster cannot proceed to reconciliation due to an unknown plugin being required"
    val hour = now.minusSeconds(3600)
    val long = stopped(plugin, hour)
    assertEquals(Trouble("Its operator stopped working on it: Unknown plugin: 'barman-cloud'", failing = false), CloudNativePgPages.databaseTrouble(long, now)?.en())
    val page = CloudNativePgPages.database(long, now).en()
    assertEquals("Degraded", page.headline)
    assertEquals("the reason is told once", plugin, page.rows.single { it.first == "Phase" }.second)
    assertNull("a plugin may restart", CloudNativePgPages.databaseTrouble(stopped(plugin, now.minusSeconds(60)), now))
    val lost = "Cluster is unrecoverable and needs manual intervention"
    assertEquals(Trouble("Its operator stopped working on it: $lost", failing = true), CloudNativePgPages.databaseTrouble(stopped(lost, hour, reason = ""), now)?.en())
    assertNull("at work", CloudNativePgPages.databaseTrouble(stopped("Upgrading cluster", hour), now))
  }

  @Test
  fun aDatabaseWhoseUpdateWaitsForAPerson() {
    val waits = running(""""phase":"Waiting for user action","phaseReason":"User must issue a supervised switchover"""")
    assertEquals(Trouble("Its update waits for a person to switch the primary", failing = false), CloudNativePgPages.databaseTrouble(waits, now)?.en())
  }

  @Test
  fun aDatabaseWhoseLastBackupFailed() {
    val failed = running(""""lastSuccessfulBackup":"2026-12-04T02:00:00Z","lastFailedBackup":"2026-12-05T02:00:00Z"""")
    assertEquals(Trouble("The last backup failed 10 h ago", failing = false), CloudNativePgPages.databaseTrouble(failed, now)?.en())
    assertNull(CloudNativePgPages.databaseTrouble(running(""""lastSuccessfulBackup":"2026-12-05T02:00:00Z","lastFailedBackup":"2026-12-04T02:00:00Z""""), now))
    // Backups that moved to a plugin leave their old dates in the status.
    val moved = json("""{"metadata":{"creationTimestamp":"2026-01-01T00:00:00Z"},"spec":{"instances":1},"status":{"readyInstances":1,"currentPrimary":"a","lastFailedBackup":"2026-12-05T02:00:00Z"}}""")
    assertNull(CloudNativePgPages.databaseTrouble(moved, now))
  }

  @Test
  fun aHibernatedOrNewDatabaseIsLeftAlone() {
    assertNull(CloudNativePgPages.databaseTrouble(database("""{"instances":3,"readyInstances":0}""", ""","annotations":{"cnpg.io/hibernation":"on"}"""), now)?.en())
    val new = json("""{"metadata":{"namespace":"media","name":"pg-new","creationTimestamp":"2026-12-05T11:57:00Z"},"spec":{"instances":3},"status":{}}""")
    assertNull(CloudNativePgPages.databaseTrouble(new, now)?.en())
    assertEquals("Setting up", CloudNativePgPages.database(new, now).en().headline)
  }

  @Test
  fun aPhaseIsToldOnce() {
    // ObjectFacts.general adds a row for status.phase unless the page tells it.
    assertTrue(CloudNativePgPages.database(running(""""phase":"Cluster in healthy state""""), now).phaseTold)
    val backup = CloudNativePgPages.databaseBackup(json("""{"metadata":{"namespace":"media"},"status":{"phase":"completed","method":"barmanObjectStore"}}"""), now)
    assertTrue(backup.phaseTold)
    assertEquals("Completed", backup.en().headline)
    assertEquals(listOf(Stat("barmanObjectStore", "method")), backup.en().stats)
  }

  @Test
  fun aBackupThatFailed() {
    val page =
      CloudNativePgPages.databaseBackup(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"cluster":{"name":"pg-main"},"method":"barmanObjectStore"},
          "status":{"phase":"failed","startedAt":"2026-12-05T02:00:00Z","stoppedAt":"2026-12-05T02:03:00Z","error":"exit status 4","instanceID":{"podName":"pg-main-2"}}}"""
        ),
        now,
      ).en()
    assertEquals("Failed", page.headline)
    assertEquals("exit status 4", page.problem)
    assertEquals(listOf(Stat("3 min", "took"), Stat("barmanObjectStore", "method")), page.stats)
    assertEquals(listOf("cluster" to Ref("Cluster", "media", "pg-main", "postgresql.cnpg.io"), "pod" to Ref("Pod", "media", "pg-main-2")), page.links)
  }

  @Test
  fun aRoleSaysWhyItsPasswordOrCertificateIsNotMade() {
    fun page(spec: String, status: String) =
      CloudNativePgPages.declared(json("""{"metadata":{"name":"app","namespace":"media","generation":2},"spec":{"cluster":{"name":"pg-main"},"name":"app"$spec},"status":{"applied":true,"observedGeneration":2$status}}"""))
    val refused = page(""","password":{"mode":"generate"}""", ""","password":{"message":"Secret \"app-password\" already exists"},"clientCertificate":{"message":"no client CA"}""")
    assertEquals("Applied", refused.headline?.en())
    assertEquals(PageHealth.WARN, refused.health)
    assertEquals("password: Secret \"app-password\" already exists\nclient certificate: no client CA", refused.problem?.en())
    val made = page(""","password":{"mode":"generate"}""", ""","password":{"secretName":"app-password"},"clientCertificate":{"expiration":"2027-03-01T00:00:00Z"}""")
    assertNull(made.health)
    assertNull(made.problem)
    assertEquals(
      listOf("cluster" to Ref("Cluster", "media", "pg-main", "postgresql.cnpg.io"), "secret" to Ref("Secret", "media", "app-password"), "certificate" to Ref("Secret", "media", "app-client-cert")),
      made.links.map { (label, to) -> label.en() to to },
    )
    for (spec in listOf(""","password":{"mode":"secret","secret":"mine"}""", ""","passwordSecret":{"name":"mine"}""")) assertEquals(spec, Ref("Secret", "media", "mine"), page(spec, "").links.last().second)
  }

  @Test
  fun aDatabaseSaysWhetherItWasApplied() {
    fun page(status: String, generation: Int = 2) =
      CloudNativePgPages.declared(json("""{"metadata":{"name":"shop","namespace":"media","generation":$generation},"spec":{"cluster":{"name":"pg-main"},"name":"shop","owner":"app"}$status}"""))
    val applied = page(""","status":{"applied":true,"observedGeneration":2}""")
    assertEquals("Applied", applied.headline?.en())
    assertNull(applied.health)
    assertNull(applied.problem)
    assertEquals(listOf(Ref("Cluster", "media", "pg-main", "postgresql.cnpg.io")), applied.links.map { it.second })
    assertTrue(applied.values.any { it.key == "owner" && it.value == "app" })
    val refused = page(""","status":{"applied":false,"observedGeneration":2,"message":"role \"app\" does not exist","extensions":[{"name":"postgis","applied":false,"message":"extension is not available"},{"name":"pg_trgm","applied":true}]}""")
    assertEquals("Not applied", refused.headline?.en())
    assertEquals(PageHealth.FAIL, refused.health)
    assertEquals("role \"app\" does not exist\nextension postgis: extension is not available", refused.problem?.en())
    // The operator writes no generation beside a refusal.
    val failed = page(""","status":{"applied":false,"message":"while reconciling the database: permission denied"}""")
    assertEquals("Not applied", failed.headline?.en())
    assertEquals(PageHealth.FAIL, failed.health)
    // Nobody answered yet, or what was applied is the object as it was before the last change.
    for (waiting in listOf(page(""), page(""","status":{"applied":true,"observedGeneration":1}"""))) {
      assertEquals("Not applied yet", waiting.headline?.en())
      assertEquals(PageHealth.PENDING, waiting.health)
    }
  }

  @Test
  fun whatTheOperatorCouldNotApplyIsListedAfterTheClusters() {
    fun declared(name: String, status: String, created: String = "2026-12-01T00:00:00Z") = json("""{"metadata":{"name":"$name","namespace":"media","creationTimestamp":"$created"},"spec":{"cluster":{"name":"pg-main"}}$status}""")
    val refused = ""","status":{"applied":false,"message":"role app does not exist"}"""
    val read =
      Databases(
        listOf(database("""{"readyInstances":0}""")),
        declared =
          mapOf(
            "Database" to listOf(declared("shop", refused), declared("fine", ""","status":{"applied":true}"""), declared("waits", ""), declared("new", refused, created = "2026-12-05T11:58:00Z")),
            "Subscription" to listOf(declared("orders", ""","status":{"applied":false}""")),
          ),
      )
    val items = CloudNativePgModule.problems(read, now)
    assertEquals(listOf("Cluster pg-main", "Database shop", "Subscription orders"), items.map { "${it.kind} ${it.name}" })
    assertEquals(listOf("Not applied: role app does not exist", "Not applied"), items.drop(1).map { it.message.en() })
    assertTrue(items.all { it.failing })
    assertEquals("PostgreSQL Database", CloudNativePgModule.named("Database").en())
    assertEquals("2 PostgreSQL objects not applied", txt(CloudNativePgModule.groupTitle(items.last().trouble), 2).en())
  }
}
