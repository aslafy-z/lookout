package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.CronSchedule
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AppProject page, from AppProjects created on kind against Argo CD v3.6.4's own CRD (`argo/appprojects.json`). */
class ArgoProjectsTest {

  private val list = Json.parseToJsonElement(javaClass.getResource("/argo/appprojects.json")!!.readText()).jsonObject
  private val items = (list["items"] as JsonArray).map { it.jsonObject }
  private val tenants = items.first { it["metadata"]!!.jsonObject["name"] == JsonPrimitive("tenants") }
  private val open = items.first { it["metadata"]!!.jsonObject["name"] == JsonPrimitive("open") }

  /** A Tuesday, 21:30 UTC: 22:30 in Paris, within the allow window that opens at 22:00 there. */
  private val now = Instant.parse("2026-12-08T21:30:00Z")

  private fun rows(page: KindPage): Map<String, String> = page.rows.associate { (k, v) -> k.en() to v.en() }

  private fun page(obj: JsonObject, at: Instant): KindPage = ArgoProjects.page(obj, at)!!

  private fun app(name: String, project: String, namespace: String = "lk-appproj", destNamespace: String = "media", server: String = "https://kubernetes.default.svc", destName: String? = null) =
    ArgoApp(ArgoMeta(name, namespace), ArgoSpec(project = project, destination = ArgoDestination(server, destName, destNamespace)))

  @Test
  fun tenantsTellsItsSourcesDestinationsAndKindsInWords() {
    val page = page(tenants, now)
    val rows = rows(page)
    assertEquals("Team applications, deployed from the tenants repositories", rows["Description"])
    assertEquals("https://github.com/example/shop.git\nhttps://charts.example.com/*", rows["Source repositories"])
    assertEquals("lookout-argo\nteam-*", rows["Apps from namespaces"])
    assertEquals("https://kubernetes.default.svc · media\nstaging · team-*", rows["Destinations"])
    assertEquals("May create only Namespace", rows["Cluster-scoped kinds"])
    assertEquals("May create any namespaced kind except NetworkPolicy, ResourceQuota", rows["Namespaced kinds"])
    assertEquals("Monitored, a warning on the app · 1 ignored", rows["Orphaned resources"])
    assertEquals("Commits signed with one of 2 keys", rows["Signature keys"])
    assertEquals("Deny window open", page.headline?.en())
  }

  @Test
  fun syncWindowsSayWhetherTheyAreOpenNow() {
    val page = page(tenants, now)
    assertEquals("Sync windows 2", page.listTitle?.en())
    val (deny, allow) = page.entries
    assertEquals("deny * * * * *", deny.title)
    assertEquals("Open now, closes in 59 min", deny.detail?.en())
    assertEquals(listOf("Lasts" to "1h", "Apps" to "*", "Manual" to "syncs allowed"), deny.facts.map { (k, v) -> k.en() to v.en() })
    assertEquals("allow 0 22 * * 1-5", allow.title)
    assertEquals("Open now, closes in 7 h", allow.detail?.en())
    assertEquals(listOf("Lasts" to "8h", "Zone" to "Europe/Paris", "ns" to "media", "Clusters" to "in-cluster", "Match" to "every list"), allow.facts.map { (k, v) -> k.en() to v.en() })
    // An hour earlier the allow window has not opened yet.
    assertEquals("Opens in 30 min", page(tenants, Instant.parse("2026-12-08T20:30:00Z")).entries[1].detail?.en())
  }

  @Test
  fun anOpenProjectMayCreateAnything() {
    val page = page(open, now)
    val rows = rows(page)
    assertEquals("Any repository", rows["Source repositories"])
    assertEquals("* · *", rows["Destinations"])
    assertEquals("May create any cluster-scoped kind", rows["Cluster-scoped kinds"])
    assertEquals("May create any namespaced kind", rows["Namespaced kinds"])
    assertNull(rows["Orphaned resources"])
    assertNull(page.headline)
    assertNull(page.listTitle)
  }

  @Test
  fun rolesNameTheirPoliciesAndGroupsButNoToken() {
    val view = ArgoProjects.view(tenants, withApps = true)!!
    assertEquals(listOf("ci", "readers"), view.roles.map { it.title })
    assertEquals("Syncs from the pipeline", view.roles[0].detail?.en())
    assertEquals(listOf("Policies" to "2 policies"), view.roles[0].facts.map { (k, v) -> k.en() to v.en() })
    assertEquals(listOf("Policies" to "1 policy", "Groups" to "shop-team, billing-team"), view.roles[1].facts.map { (k, v) -> k.en() to v.en() })
    val said = view.toString() + view.roles.joinToString { e -> e.facts.joinToString { it.second.en() } }
    assertFalse(said.contains("0b6e7f2a"))
    assertFalse(said.contains("1765000000"))
    assertEquals(ArgoProjectScope("tenants", "lk-appproj", listOf("lookout-argo", "team-*")), view.scope)
    assertNull(ArgoProjects.view(tenants, withApps = false)!!.scope)
  }

  @Test
  fun fieldsArgoCdAddsChangeNothing() {
    val text = javaClass.getResource("/argo/appprojects.json")!!.readText()
    val grown =
      text
        .replace("\"description\": \"Team applications", "\"futureSpecField\": {\"a\": [1, 2]}, \"description\": \"Team applications")
        .replace("\"name\": \"ci\",", "\"name\": \"ci\", \"futureRoleField\": true,")
        .replace("\"kind\": \"deny\",", "\"kind\": \"deny\", \"syncOverrun\": true, \"futureWindowField\": \"x\",")
        .replace("\"namespace\": \"media\",", "\"namespace\": \"media\", \"futureDestinationField\": 3,")
    val grownTenants = (Json.parseToJsonElement(grown).jsonObject["items"] as JsonArray).map { it.jsonObject }.first { it["metadata"]!!.jsonObject["name"] == JsonPrimitive("tenants") }
    assertTrue(grownTenants.toString().contains("futureWindowField"))
    assertEquals(page(tenants, now), page(grownTenants, now))
    assertEquals(ArgoProjects.view(tenants, true), ArgoProjects.view(grownTenants, true))
  }

  @Test
  fun aProjectWithNothingSetStillHasItsPage() {
    val bare = Json.parseToJsonElement("""{"apiVersion":"argoproj.io/v1alpha1","kind":"AppProject","metadata":{"name":"bare","namespace":"argocd"}}""").jsonObject
    val rows = rows(page(bare, now))
    assertEquals("none", rows["Source repositories"])
    assertEquals("none", rows["Destinations"])
    assertEquals("May create no cluster-scoped kind", rows["Cluster-scoped kinds"])
    assertEquals("May create any namespaced kind", rows["Namespaced kinds"])
    assertEquals(emptyList<Any>(), ArgoProjects.view(bare, true)!!.roles)
  }

  @Test
  fun aVersionThePageDoesNotKnowFallsBackToTheGenericPage() = kotlinx.coroutines.test.runTest {
    val newer = JsonObject(tenants + ("apiVersion" to JsonPrimitive("argoproj.io/v1beta1")))
    assertNull(ArgoProjects.page(newer, now))
    assertNull(ArgoProjects.view(newer, true))
    assertNull(ArgoProjects.forApp(app("shop", "tenants"), newer, now)?.block)
    // Served only at that version, the object page reads it as served, on the generic page with a line that says so.
    val served = ResourceType(ArgoProjects.KIND, ArgoProjects.GROUP, "v1beta1", "appprojects", namespaced = true)
    val read = KnownVersions.pageRead(served) { g, k -> KnownVersions.pick(g, k, listOf("v1beta1")) }
    assertFalse(read.designed)
    assertEquals("Lookout's page for AppProject does not know version v1beta1 yet; showing the object as it is.", read.note!!.en())
  }

  @Test
  fun theKnownVersionIsReadWhenServedEvenWithANewerOne() {
    val group = Json.parseToJsonElement(javaClass.getResource("/argo/group.json")!!.readText()).jsonObject
    val served = (group["versions"] as JsonArray).map { (it.jsonObject["version"] as JsonPrimitive).content }
    assertEquals("v1alpha1", KnownVersions.pick(ArgoProjects.GROUP, ArgoProjects.KIND, served))
    assertEquals("v1alpha1", KnownVersions.pick(ArgoProjects.GROUP, ArgoProjects.KIND, listOf("v1beta1", "v1alpha1")))
    assertNull(KnownVersions.pick(ArgoProjects.GROUP, ArgoProjects.KIND, listOf("v1beta1")))
    // An object read from a list may come without its apiVersion: it was read at the known one.
    assertTrue(ArgoProjects.knows(JsonObject(tenants - "apiVersion")))
  }

  @Test
  fun permissionListsInWords() {
    fun spec(text: String) = Json.parseToJsonElement(text).jsonObject
    assertEquals("May create no namespaced kind", ArgoProjects.namespacedKinds(spec("""{"namespaceResourceWhitelist":[]}""")).en())
    assertEquals("May create only Deployment, any kind of batch", ArgoProjects.namespacedKinds(spec("""{"namespaceResourceWhitelist":[{"group":"apps","kind":"Deployment"},{"group":"batch","kind":"*"}]}""")).en())
    assertEquals(
      "May create any cluster-scoped kind except ClusterRole named admin",
      ArgoProjects.clusterKinds(spec("""{"clusterResourceWhitelist":[{"group":"*","kind":"*"}],"clusterResourceBlacklist":[{"group":"rbac.authorization.k8s.io","kind":"ClusterRole","name":"admin"}]}""")).en(),
    )
    assertEquals("May create only any core kind, except Namespace", ArgoProjects.clusterKinds(spec("""{"clusterResourceWhitelist":[{"group":"","kind":"*"}],"clusterResourceBlacklist":[{"group":"","kind":"Namespace"}]}""")).en())
  }

  @Test
  fun theAppsOfAProjectAreThoseBesideItOrInItsSourceNamespaces() {
    val scope = ArgoProjects.view(tenants, true)!!.scope!!
    val apps = listOf(app("b", "tenants"), app("a", "tenants", namespace = "team-shop"), app("c", "tenants", namespace = "elsewhere"), app("d", "open"))
    assertEquals(listOf("a", "b"), ArgoProjects.apps(apps, scope).map { it.metadata.name })
  }

  @Test
  fun anAppLinksItsProjectAndSaysWhatBlocksItsSyncs() {
    val shop = app("shop", "tenants", namespace = "lookout-argo")
    val p = ArgoProjects.forApp(shop, ArgoProjects.pick(list, "tenants", "lookout-argo"), now)!!
    assertEquals("lk-appproj", p.namespace)
    assertEquals(SyncBlock(byDeny = true, manual = true), p.block)
    // Unread, the project is looked for beside the app, with nothing said of its windows.
    assertEquals(ArgoAppProject("tenants", "lookout-argo", null), ArgoProjects.forApp(shop, null, now))
    assertNull(ArgoProjects.forApp(app("x", ""), null, now))
  }

  @Test
  fun syncWindowsBlockAsArgoCdDecides() {
    fun window(kind: String, schedule: String, manual: Boolean = false, apps: List<String> = listOf("*"), namespaces: List<String> = emptyList(), clusters: List<String> = emptyList(), all: Boolean = false) =
      SyncWindow(kind == "deny", kind, schedule, "1h", null, apps, namespaces, clusters, all, manual, null)
    val shop = app("shop", "tenants", destName = "in-cluster")
    val always = "* * * * *"
    val never = "0 0 31 2 *"
    assertEquals(SyncBlock(byDeny = true, manual = false), SyncWindows.block(listOf(window("deny", always)), shop, now))
    assertEquals(SyncBlock(byDeny = true, manual = false), SyncWindows.block(listOf(window("deny", always, manual = true), window("deny", always)), shop, now))
    // A deny window wins over an open allow window.
    assertEquals(SyncBlock(byDeny = true, manual = true), SyncWindows.block(listOf(window("deny", always, manual = true), window("allow", always)), shop, now))
    assertNull(SyncWindows.block(listOf(window("allow", always), window("allow", never)), shop, now))
    assertEquals(SyncBlock(byDeny = false, manual = true), SyncWindows.block(listOf(window("allow", never, manual = true)), shop, now))
    // A window that applies to other apps says nothing of this one.
    assertNull(SyncWindows.block(listOf(window("deny", always, apps = listOf("billing-*"))), shop, now))
    // With andOperator, every list it has must match.
    val both = window("deny", always, apps = emptyList(), namespaces = listOf("media"), clusters = listOf("in-cluster"), all = true)
    assertEquals(SyncBlock(byDeny = true, manual = false), SyncWindows.block(listOf(both), shop, now))
    assertNull(SyncWindows.block(listOf(both), app("shop", "tenants", destNamespace = "other", destName = "in-cluster"), now))
    assertEquals(SyncBlock(byDeny = true, manual = false), SyncWindows.block(listOf(both.copy(all = false)), app("shop", "tenants", destNamespace = "other", destName = "in-cluster"), now))
  }

  @Test
  fun windowsOpenAtTheirTimeInTheirZone() {
    val paris = SyncWindow(false, "allow", "0 22 * * 1-5", "8h", "Europe/Paris", listOf("*"), emptyList(), emptyList(), false, false, null)
    assertTrue(paris.active(Instant.parse("2026-12-08T21:30:00Z")))
    assertFalse(paris.active(Instant.parse("2026-12-08T20:30:00Z")))
    assertEquals(Instant.parse("2026-12-08T21:00:00Z"), paris.nextStart(Instant.parse("2026-12-08T20:30:00Z")))
    // Friday's window runs into Saturday morning; Saturday's own evening has none.
    assertTrue(paris.active(Instant.parse("2026-12-12T03:00:00Z")))
    assertFalse(paris.active(Instant.parse("2026-12-12T21:30:00Z")))
    assertFalse(SyncWindow(false, "allow", "@daily", "1h", null, listOf("*"), emptyList(), emptyList(), false, false, null).readable)
  }

  private fun every(schedule: String, duration: String, zone: String?, kind: String = "deny", manual: Boolean = false) =
    SyncWindow(kind == "deny", kind, schedule, duration, zone, listOf("*"), emptyList(), emptyList(), false, manual, null)

  @Test
  fun aZoneArgoCdDoesNotKnowIsUtc() {
    val window = every("0 18 * * *", "12h", "Europe/Pari")
    assertTrue(window.readable)
    assertTrue(window.active(Instant.parse("2026-12-08T20:00:00Z")))
    assertFalse(window.active(Instant.parse("2026-12-08T17:30:00Z")))
    assertFalse("an offset is no zone to it", every("0 18 * * *", "1h", "+02:00").active(Instant.parse("2026-12-08T16:30:00Z")))
    // The zone in front of the schedule wins, and has to exist.
    assertTrue(every("TZ=Europe/Paris 0 18 * * *", "1h", "Asia/Tokyo").active(Instant.parse("2026-12-08T17:30:00Z")))
    assertFalse(every("CRON_TZ=Europe/Pari 0 18 * * *", "1h", null).readable)
  }

  @Test
  fun aWindowArgoCdCannotReadHoldsEverySync() {
    val shop = app("shop", "tenants")
    val held = SyncBlock(byDeny = false, manual = false, unreadable = true)
    for (w in listOf(every("0 18 * * *", "8hours", null), every("@daily", "1h", null), every("0 18 * * *", "", null, kind = "allow", manual = true))) {
      assertEquals(held, SyncWindows.block(listOf(every("* * * * *", "1h", null, kind = "allow"), w), shop, now))
      assertNull("it applies to other apps", SyncWindows.block(listOf(w.copy(applications = listOf("billing-*"))), shop, now))
    }
  }

  @Test
  fun aWindowOpensOnTheDaysTheClocksChange() {
    // The day before starts at 01:00 in Beirut: the clocks went forward at midnight.
    assertTrue(every("0 0 * * 1", "24h", "Asia/Beirut").active(Instant.parse("2026-03-30T10:00:00Z")))
    // The first of the month after such a day.
    assertEquals(Instant.parse("2026-04-30T21:00:00Z"), every("0 0 1 5 *", "1h", "Asia/Beirut").nextStart(Instant.parse("2026-03-29T10:00:00Z")))
  }

  /** The clocks go back by half an hour there: an hour cut to its start came back to where it was. */
  @Test(timeout = 10_000)
  fun theScheduleAlwaysGoesForward() {
    assertEquals(Instant.parse("2026-04-05T11:30:00Z"), every("0 22 * * *", "1h", "Australia/Lord_Howe").nextStart(Instant.parse("2026-04-04T12:00:00Z")))
  }

  @Test
  fun cronReadsWhatArgoCdReads() {
    val zone = java.time.ZoneOffset.UTC
    fun next(schedule: String, after: String) = CronSchedule.ofFields(schedule, zone)!!.next(Instant.parse(after), java.time.Duration.ofDays(400))!!
    assertEquals(Instant.parse("2026-12-08T09:15:00Z"), next("*/15 9-17 * * mon-fri", "2026-12-08T09:00:00Z"))
    assertEquals(Instant.parse("2026-12-14T09:00:00Z"), next("*/15 9-17 * * mon-fri", "2026-12-12T10:00:00Z"))
    assertEquals(Instant.parse("2027-01-01T00:00:00Z"), next("0 0 1 * *", "2026-12-08T00:00:00Z"))
    // Both day fields set: either one fires.
    assertEquals(Instant.parse("2026-12-14T00:00:00Z"), next("0 0 1 * 1", "2026-12-08T00:00:00Z"))
    assertEquals(Instant.parse("2026-12-08T10:05:00Z"), next("5/30 * * * *", "2026-12-08T09:40:00Z"))
    assertNull(CronSchedule.ofFields("61 * * * *", zone))
    assertNull(CronSchedule.ofFields("@daily", zone))
    assertNull(CronSchedule.ofFields("0 0 * * * *", zone))
    assertNull(CronSchedule.ofFields("0 0 * * 7", zone))
  }

  @Test
  fun durationsAsGoWritesThem() {
    assertEquals(java.time.Duration.ofMinutes(90), goDuration("1h30m"))
    assertEquals(java.time.Duration.ofMinutes(90), goDuration("1.5h"))
    assertEquals(java.time.Duration.ofMillis(300), goDuration("300ms"))
    assertEquals(java.time.Duration.ofHours(720), goDuration("720h"))
    assertNull(goDuration("1 day"))
    assertNull(goDuration(""))
  }

  @Test
  fun globsTakeClassesAndAlternativesAsArgoCdDoes() {
    assertTrue(globMatches("{grafana,loki}-*", "loki-0"))
    assertFalse(globMatches("{grafana,loki}-*", "tempo-0"))
    assertTrue(globMatches("{a,b*}", "bcd"))
    assertTrue(globMatches("web-[abc]", "web-b"))
    assertFalse(globMatches("web-[!abc]", "web-a"))
    assertTrue(globMatches("web-[0-9]", "web-7"))
    assertTrue(globMatches("sh.helm.release.*", "sh.helm.release.v1.kuma.v3"))
    assertFalse(globMatches("sh.helm.release.*", "shXhelm.release.v1"))
  }

  @Test
  fun aGlobThatDoesNotCompileMatchesNothing() {
    assertFalse(globMatches("[!]", "a"))
    assertFalse(globMatches("[!]", "[!]"))
    assertFalse(globMatches("[z-a]", "m"))
    assertFalse(globMatches("[z-a]", "[z-a]"))
  }

  @Test
  fun theIgnoreListWaitsForTheProjectReadAndIsUnreadOnlyWhenItFailsOrFindsNoProject() {
    assertNull(ArgoProjects.orphanIgnores(Loaded(), "tenants", "lk-appproj"))
    val read = ArgoProjects.orphanIgnores(Loaded(list, fetchedAt = 1), "tenants", "lk-appproj")!!
    assertTrue(read.read)
    assertEquals(listOf(OrphanIgnore("", "ConfigMap", "kube-root-ca.crt")), read.entries)
    assertEquals(ArgoOrphanIgnores(emptyList(), read = false), ArgoProjects.orphanIgnores(Loaded(list, fetchedAt = 1), "absent", "lk-appproj"))
    assertEquals(ArgoOrphanIgnores(emptyList(), read = false), ArgoProjects.orphanIgnores(Loaded(null, fetchedAt = 1), "tenants", "lk-appproj"))
    val failed = Loaded<JsonObject?>(error = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("offline")))
    assertEquals(ArgoOrphanIgnores(emptyList(), read = false), ArgoProjects.orphanIgnores(failed, "tenants", "lk-appproj"))
  }

  @Test
  fun anIgnoreEntryWithoutGroupIsTheCoreGroupOnly() {
    assertFalse(OrphanIgnore("", "Deployment", "").matches("apps", "Deployment", "kuma"))
    assertTrue(OrphanIgnore("apps", "Deployment", "").matches("apps", "Deployment", "kuma"))
    assertTrue(OrphanIgnore("", "", "").matches("", "Secret", "any"))
  }
}
