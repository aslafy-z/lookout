package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.WorkloadLive
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Snoozes
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.now.whereOf
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ArgoModuleTest {

  private val json = Json { ignoreUnknownKeys = true }

  private val now = Instant.parse("2026-12-06T12:00:00Z")

  private fun app(name: String, sync: String = "Synced", health: String = "Healthy", conditions: String = "", since: String? = null, created: String? = null, operation: String? = null) =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"$name","namespace":"argocd"${created?.let { ""","creationTimestamp":"$it"""" }.orEmpty()}},
        "status":{"sync":{"status":"$sync"},"health":{"status":"$health"${since?.let { ""","lastTransitionTime":"$it"""" }.orEmpty()}},"conditions":[$conditions]${operation?.let { ""","operationState":$it""" }.orEmpty()}}}""",
    )

  private fun problems(apps: List<ArgoApp>, now: Instant) = ArgoModule.problems(ArgoLists(apps), now)

  private fun underWay(apps: List<ArgoApp>, now: Instant) = ArgoModule.underWay(ArgoLists(apps), now)

  private fun condition(type: String, message: String) = """{"type":"$type","message":"$message"}"""

  @Test
  fun anAppWhoseOnlyTroubleIsAnErrorConditionIsListedWithItsMessage() {
    val unreadable = app("dns", sync = "Unknown", conditions = condition("SharedResourceWarning", "Namespace/dns is shared") + "," + condition("ComparisonError", " failed to resolve revision "))
    val items = problems(listOf(app("fine"), unreadable), now)
    assertEquals(listOf(ArgoModule.item("dns", "argocd", "Unknown", "Healthy", "ComparisonError", "failed to resolve revision")), items)
    assertEquals(Severity.WARN, items.single().severity)
    assertEquals("Application|argocd|dns|gitops", items.single().id.key)
  }

  /** An app whose `enabled: false` was written by [manager], which last changed it at [at]; Lookout wrote down that it did at [noted]. */
  private fun held(name: String, manager: String, at: String, sync: String = "Synced", noted: String? = null) =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"$name","namespace":"argocd",${noted?.let { "\"annotations\":{\"lookout.nerds.casa/auto-sync-off-at\":\"$it\"}," }.orEmpty()}"managedFields":[
        {"manager":"argocd-application-controller","time":"2026-12-06T11:59:00Z","fieldsV1":{"f:status":{"f:sync":{".":{},"f:status":{}}}}},
        {"manager":"$manager","operation":"Update","time":"$at","fieldsV1":{"f:spec":{"f:syncPolicy":{".":{},"f:automated":{".":{},"f:enabled":{}}}}}}]},
        "spec":{"syncPolicy":{"automated":{"enabled":false,"prune":true}}},"status":{"sync":{"status":"$sync"},"health":{"status":"Healthy"}}}""",
    )

  @Test
  fun autoSyncLeftOffByAPersonIsListedAfterADay() {
    val items = problems(listOf(held("web", "lookout", "2026-12-04T12:00:00Z"), held("fresh", "lookout", "2026-12-06T09:00:00Z"), held("api", "argocd-server", "2026-12-03T12:00:00Z"), held("git", "argocd-controller", "2026-11-01T12:00:00Z")), now)
    assertEquals(listOf("api" to "Auto-sync off for at least 3 d", "web" to "Auto-sync off for at least 2 d"), items.map { it.name to it.message.en() })
    assertEquals(setOf(Severity.WARN to Reason.SUSPENDED), items.map { it.severity to it.trouble }.toSet())
  }

  @Test
  fun aSyncAskedForLaterDoesNotMakeItOffForLess() {
    val synced = held("web", "lookout", "2026-12-06T09:00:00Z", noted = "2026-11-26T12:00:00Z")
    assertEquals("Auto-sync off for 10 d", problems(listOf(synced), now).single().message.en())
    // Turned on, then off again in the Argo CD UI: the note is of another time.
    assertEquals(emptyList<AttentionItem>(), problems(listOf(held("web", "argocd-server", "2026-12-06T09:00:00Z", noted = "2026-11-26T12:00:00Z")), now))
  }

  @Test
  fun anAppOutOfSyncSaysThatItsAutoSyncIsOff() {
    val item = problems(listOf(held("web", "lookout", "2026-12-06T09:00:00Z", sync = "OutOfSync")), now).single()
    assertEquals("OutOfSync\nAuto-sync off for at least 3 h", item.message.en())
    assertEquals("OutOfSync", item.trouble)
  }

  @Test
  fun whoTurnedAutoSyncOffIsKeptWithTheApp() {
    val app = held("web", "lookout", "2026-12-04T12:00:00Z")
    assertEquals(app, json.decodeFromString(ArgoApp.serializer(), json.encodeToString(ArgoApp.serializer(), app)))
    assertEquals(ArgoOff("lookout", "2026-12-04T12:00:00Z"), app.metadata.autoSyncOffBy)
  }

  @Test
  fun aWarningConditionAloneListsNothing() {
    assertEquals(emptyList<AttentionItem>(), problems(listOf(app("edge", conditions = condition("OrphanedResourceWarning", "2 orphaned resources"))), now))
  }

  @Test
  fun anErrorOnADegradedAppFails() {
    val items = problems(listOf(app("shop", sync = "OutOfSync", health = "Degraded", conditions = condition("SyncError", "one or more objects failed to apply"))), now)
    assertEquals(listOf(ArgoModule.item("shop", "argocd", "OutOfSync", "Degraded", "SyncError", "one or more objects failed to apply")), items)
    assertEquals(Severity.FAIL, items.single().severity)
  }

  @Test
  fun degradedMissingAndOutOfSyncAppsAreListedFailingFirstThenByName() {
    val items = problems(listOf(app("web", sync = "OutOfSync"), app("ghost", health = "Missing"), app("api", health = "Degraded"), app("bad", conditions = condition("InvalidSpecError", "")), app("fine")), now)
    assertEquals(listOf("api", "ghost", "bad", "web"), items.map { it.name })
    assertEquals(listOf(Severity.FAIL, Severity.FAIL, Severity.WARN, Severity.WARN), items.map { it.severity })
    assertEquals(ArgoModule.item("bad", "argocd", "Synced", "Healthy", "InvalidSpecError", null), items[2])
  }

  @Test
  fun anAppWhoseHealthIsUnknownIsListedOnceItIsNotNew() {
    val items =
      problems(
        listOf(app("blind", health = "Unknown"), app("old", health = "Unknown", created = "2026-12-06T11:57:59Z"), app("new", health = "Unknown", created = "2026-12-06T11:58:30Z"), app("unsure", sync = "Unknown")),
        now,
      )
    assertEquals(listOf(ArgoModule.item("blind", "argocd", "Synced", "Unknown"), ArgoModule.item("old", "argocd", "Synced", "Unknown")), items)
    assertEquals(listOf(Severity.WARN, Severity.WARN), items.map { it.severity })
  }

  @Test
  fun anAppProgressingForOverHalfAnHourIsListedWithSinceWhen() {
    val items =
      problems(
        listOf(app("rolling", health = "Progressing", since = "2026-12-06T11:30:00Z"), app("stuck", health = "Progressing", since = "2026-12-02T08:00:00Z"), app("undated", health = "Progressing")),
        now,
      )
    assertEquals(listOf(ArgoModule.item("stuck", "argocd", "Synced", "Progressing", progressingSince = "2026-12-02T08:00:00Z")), items)
    assertEquals(Severity.WARN, items.single().severity)
  }

  @Test
  fun aSyncRunningForOverHalfAnHourDatesAnAppThatDoesNotDateItsHealth() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T10:00:00Z"}"""
    val ended = """{"phase":"Succeeded","startedAt":"2026-12-06T10:00:00Z","finishedAt":"2026-12-06T10:01:00Z"}"""
    val items = problems(listOf(app("waiting", health = "Progressing", operation = running), app("later", health = "Progressing", operation = ended)), now)
    assertEquals(listOf(ArgoModule.item("waiting", "argocd", "Synced", "Progressing", progressingSince = "2026-12-06T10:00:00Z", syncingSince = "2026-12-06T10:00:00Z")), items)
  }

  @Test
  fun aSyncRunningForOverHalfAnHourListsAHealthyApp() {
    val long = """{"phase":"Running","startedAt":"2026-12-06T10:00:00Z"}"""
    val short = """{"phase":"Running","startedAt":"2026-12-06T11:50:00Z"}"""
    val items = problems(listOf(app("hung", operation = long), app("fresh", operation = short)), now)
    assertEquals(listOf(ArgoModule.item("hung", "argocd", "Synced", "Healthy", syncingSince = "2026-12-06T10:00:00Z")), items)
    assertEquals(Severity.WARN, items.single().severity)
  }

  @Test
  fun anAppThatWaitsForAnApprovalIsListedAtOnce() {
    val at = "2026-12-06T11:59:00Z"
    val waits = """{"phase":"Running","startedAt":"$at","message":"waiting for pruning confirmation of /PersistentVolumeClaim/data and 1 more resources"}"""
    val item = problems(listOf(app("shop", sync = "OutOfSync", operation = waits)), now).single()
    assertEquals(Reason.APPROVAL, item.trouble)
    assertEquals(Severity.WARN, item.severity)
    assertEquals("OutOfSync\nThe sync waits for approval to delete pvc/data and 1 more", item.message.en())
    assertEquals("Sync running" to at, item.event?.let { it.said.en() to it.at })
    assertEquals(emptyList<AttentionItem.OfModule>(), underWay(listOf(app("shop", sync = "OutOfSync", operation = waits)), now))
    val deletion = ArgoModule.item("shop", "argocd", "Synced", "Healthy", approval = ArgoApproval.Deletion(at))
    assertEquals("Being deleted" to at, deletion.event?.let { it.said.en() to it.at })
    assertEquals("Its deletion waits for approval", deletion.message.en())
    assertEquals(Reason.APPROVAL, deletion.trouble)
  }

  @Test
  fun anAppListedForSomethingElseSaysItProgressesOnlyPastTheGrace() {
    val items = problems(listOf(app("a", sync = "OutOfSync", health = "Progressing", since = "2026-12-06T11:50:00Z"), app("b", sync = "OutOfSync", health = "Progressing", since = "2026-12-06T09:00:00Z")), now)
    assertEquals(listOf(null, "2026-12-06T09:00:00Z"), items.map { it.event?.at })
  }

  @Test
  fun anAppOutOfSyncOrMissingWhileItsSyncRunsIsUnderWayNotTrouble() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z","syncResult":{"resources":[]}}"""
    val apps = listOf(app("shop", sync = "OutOfSync", health = "Missing", operation = running), app("web", sync = "OutOfSync", health = "Progressing", operation = running))
    assertEquals(emptyList<AttentionItem>(), problems(apps, now))
    val underWay = underWay(apps, now)
    assertEquals(listOf("shop", "web"), underWay.map { it.name })
    assertEquals("Syncing", underWay.first().message.en())
    assertEquals("2026-12-06T11:58:00Z", underWay.first().event?.at)
    assertEquals(Severity.UNDER_WAY, underWay.first().severity)
    assertEquals("Application|argocd|shop|gitops-under-way", underWay.first().id.key)
    assertEquals("syncing", underWay.first().trouble)
  }

  @Test
  fun aDegradedAppOrAnErrorStaysTroubleWhileItsSyncRuns() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z"}"""
    val apps = listOf(app("api", sync = "OutOfSync", health = "Degraded", operation = running), app("dns", conditions = condition("ComparisonError", "x"), operation = running))
    assertEquals(listOf("api", "dns"), problems(apps, now).map { it.name })
    assertEquals(emptyList<AttentionItem>(), underWay(apps, now))
  }

  @Test
  fun aSyncPastHalfAnHourLeavesUnderWayForTheTroubleItem() {
    val long = """{"phase":"Running","startedAt":"2026-12-06T11:00:00Z"}"""
    val apps = listOf(app("slow", sync = "OutOfSync", operation = long))
    assertEquals(listOf(ArgoModule.item("slow", "argocd", "OutOfSync", "Healthy", syncingSince = "2026-12-06T11:00:00Z")), problems(apps, now))
    assertEquals(emptyList<AttentionItem>(), underWay(apps, now))
  }

  @Test
  fun anAppProgressingWithinHalfAnHourIsUnderWaySyncsFirst() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:59:00Z"}"""
    val apps =
      listOf(
        app("rolling", health = "Progressing", since = "2026-12-06T11:50:00Z"),
        app("undated", health = "Progressing"),
        app("stuck", health = "Progressing", since = "2026-12-06T08:00:00Z"),
        app("syncing", operation = running),
        app("done", operation = """{"phase":"Succeeded","startedAt":"2026-12-06T11:00:00Z"}"""),
        app("fine"),
      )
    val underWay = underWay(apps, now)
    assertEquals(listOf("syncing", "rolling", "undated"), underWay.map { it.name })
    assertEquals(listOf("Syncing", "Progressing", "Progressing"), underWay.map { it.message.en() })
    assertEquals(listOf("2026-12-06T11:59:00Z", "2026-12-06T11:50:00Z", null), underWay.map { it.event?.at })
    assertEquals("progressing-now", underWay[1].trouble)
    assertEquals(listOf("stuck"), problems(apps, now).map { it.name })
  }

  @Test
  fun appsUnderWayFollowTheItemsInNoCountThreeMakingOneGroup() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z"}"""
    val apps = listOf(app("broken", health = "Degraded")) + listOf("a", "b", "c").map { app(it, sync = "OutOfSync", operation = running) } + app("rolling", health = "Progressing")
    val list = Snoozes.arrange(problems(apps, now), emptyMap(), 0, underWay(apps, now))
    assertEquals(1, list.count)
    assertEquals(2, list.underWay.size)
    val group = list.underWay.first() as AttentionEntry.Group
    assertEquals(listOf("a", "b", "c"), group.items.map { it.id.name })
    assertEquals(Severity.UNDER_WAY, group.severity)
    assertEquals("rolling", (list.underWay[1] as AttentionEntry.One).item.id.name)
  }

  @Test
  fun theListRanksASyncUnderWayBelowTroubleAndALongOneWithIt() {
    val apps = listOf(app("syncing", sync = "OutOfSync", health = "Missing", operation = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z"}"""), app("long", operation = """{"phase":"Running","startedAt":"2026-12-06T10:00:00Z"}"""), app("stuck", health = "Progressing", since = "2026-12-06T08:00:00Z"), app("rolling", health = "Progressing", since = "2026-12-06T11:50:00Z"))
    assertEquals(listOf(2, 1, 1, 2), apps.map { Argo.rank(it, now) })
  }

  @Test
  fun anItemSaysTheHealthThenTheSyncThenTheError() {
    fun said(item: AttentionItem.OfModule) = item.event?.let { it.said.en() to it.at } to item.message.en()
    assertEquals(null to "Degraded · OutOfSync\nSyncError: one or more objects failed to apply", said(ArgoModule.item("shop", "argocd", "OutOfSync", "Degraded", "SyncError", "one or more objects failed to apply")))
    assertEquals(null to "Health Unknown · Sync Unknown", said(ArgoModule.item("blind", "argocd", "Unknown", "Unknown")))
    val since = "2026-12-06T10:00:00Z"
    assertEquals("its time says it is Progressing", ("Progressing" to since) to "", said(ArgoModule.item("slow", "argocd", "Synced", "Progressing", progressingSince = since)))
    assertEquals("the time is told once, on the sync", ("Sync running" to since) to "Progressing · OutOfSync", said(ArgoModule.item("long", "argocd", "OutOfSync", "Progressing", progressingSince = since, syncingSince = since)))
  }

  private fun saidOf(status: String): String =
    problems(listOf(json.decodeFromString(ArgoApp.serializer(), """{"metadata":{"name":"shop","namespace":"argocd"},"status":$status}""")), now).single().message.en()

  private val failedSync =
    """"operationState":{"phase":"Failed","message":"one or more objects failed to apply (retried 5 times).","syncResult":{"resources":[
      {"kind":"ConfigMap","namespace":"shop","name":"web","status":"Synced","message":"configured"},
      {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"SyncFailed","message":"Deployment.apps \"web\" is invalid: spec.selector: Invalid value: {\"matchLabels\":{\"app\":\"web\",\"release\":\"shop-2026\"}}: field is immutable"}]}}"""

  @Test
  fun aBrokenAppNamesTheObjectsThatBrokeIt() {
    val caused = """"health":{"status":"Degraded","message":"Caused by apps/Deployment:shop/web"}"""
    assertEquals("Degraded\nDeployment web", saidOf("""{"sync":{"status":"Synced"},$caused}"""))
    assertEquals(
      "Degraded · OutOfSync\nDeployment web and 2 more",
      saidOf("""{"sync":{"status":"OutOfSync"},"health":{"status":"Degraded","message":"Caused by apps/Deployment:shop/web, apps/StatefulSet:shop/db, /Service:shop/web"}}"""),
    )
    val own = """"resources":[{"kind":"Service","name":"web","health":{"status":"Healthy"}},{"group":"apps","kind":"StatefulSet","name":"db","health":{"status":"Missing"}}]"""
    assertEquals("Argo CD 2 keeps the health on each object", "Missing\nStatefulSet db", saidOf("""{"sync":{"status":"Synced"},"health":{"status":"Missing"},$own}"""))
    assertEquals("the object comes before the sync that failed", "Degraded · OutOfSync\nDeployment web", saidOf("""{"sync":{"status":"OutOfSync"},$caused,$failedSync}"""))
    val error = """"conditions":[{"type":"ComparisonError","message":"repository not found"}]"""
    assertEquals("an error Argo CD reports comes first", "Degraded\nComparisonError: repository not found", saidOf("""{"sync":{"status":"Synced"},$caused,$error}"""))
  }

  @Test
  fun anAppOutOfSyncSaysWhyItsLastSyncFailed() {
    val healthy = """"sync":{"status":"OutOfSync"},"health":{"status":"Healthy"}"""
    assertEquals("OutOfSync\nSync failed: Deployment web: spec.selector: Invalid value: {…}: field is immutable", saidOf("""{$healthy,$failedSync}"""))
    assertEquals("OutOfSync\nSync failed: repository not found", saidOf("""{$healthy,"operationState":{"phase":"Error","message":"rpc error: code = Unknown desc = repository not found"}}"""))
    assertEquals("OutOfSync", saidOf("""{$healthy,"operationState":{"phase":"Succeeded","message":"successfully synced (all tasks run)"}}"""))
    assertEquals("nothing names what broke it", "Degraded\nSync failed: hook timed out", saidOf("""{"sync":{"status":"Synced"},"health":{"status":"Degraded"},"operationState":{"phase":"Failed","message":"hook timed out"}}"""))
  }

  @Test
  fun aRowSaysWhatItIsWithoutTheNamespaceEveryAppLivesIn() {
    assertEquals("Argo CD app", whereOf(ArgoModule.item("shop", "argocd", "OutOfSync", "Healthy"))?.en())
  }

  @Test
  fun aSyncUnderWayTellsHowFarItIs() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z","syncResult":{"resources":[{"kind":"Service","name":"a","namespace":"x","status":"Synced"},{"kind":"Deployment","name":"b","namespace":"x","status":"Synced"}]}}"""
    val app = app("shop", sync = "OutOfSync", operation = running)
    val sync = ArgoProgress.sync(app)!!
    val said = underWay(listOf(app), now).single().message.en()
    assertEquals(listOfNotNull("Syncing", sync.step?.let { "$it hooks" }, if (sync.total > 0) "${sync.synced} of ${sync.total}" else null, sync.wave?.let { "wave $it" }).joinToString(" · "), said)
  }

  @Test
  fun theTileCountsTheAppsSyncedAndWaitsForItsFirstRead() {
    fun tile(apps: List<ArgoApp>?) = ArgoModule.tile(apps?.let { ArgoLists(it) }).let { it.value?.en() to it.label.en() }
    assertEquals("2/3" to "apps synced", tile(listOf(app("a"), app("b"), app("c", sync = "OutOfSync"))))
    assertEquals("1/1" to "app synced", tile(listOf(app("a"))))
    assertEquals(null, tile(null).first)
  }

  @Test
  fun aListOfHundredsOfAppsIsReadLessOften() {
    assertEquals(casa.nerds.lookout.data.Resource.POLL, ArgoModule.every(ArgoLists(listOf(app("a")))))
    assertEquals(2 * casa.nerds.lookout.data.Resource.POLL, ArgoModule.every(ArgoLists(List(100) { app("a$it") })))
  }

  private fun set(name: String, error: String): JsonObject =
    json.parseToJsonElement("""{"metadata":{"name":"$name","namespace":"argocd"},"status":{"conditions":[$error]}}""").jsonObject

  private val failed = """{"type":"ErrorOccurred","status":"True","reason":"ApplicationGenerationFromParamsError","message":"repository not found"}"""

  @Test
  fun anApplicationSetWithAnErrorComesBeforeTheAppsOfItsSeverity() {
    val sets = listOf(set("fine", """{"type":"ErrorOccurred","status":"False","reason":"ApplicationSetUpToDate","message":"All applications have been generated successfully"}"""), set("tenants", failed))
    val items = ArgoModule.problems(ArgoLists(listOf(app("api", health = "Degraded"), app("blog", sync = "OutOfSync")), sets), now)
    assertEquals(listOf("api", "tenants", "blog"), items.map { it.name })
    val item = items[1]
    assertEquals("ApplicationSet" to Severity.WARN, item.kind to item.severity)
    assertEquals("ApplicationGenerationFromParamsError: repository not found", item.message.en())
    assertEquals("ApplicationSet", whereOf(item)?.en())
    assertEquals("1 ApplicationSets with an error", txt(ArgoModule.groupTitle(item.trouble), 1).en())
  }

  @Test
  fun aSetListedStaysWhileTheSetsCannotBeRead() {
    val before = ArgoModule.problems(ArgoLists(listOf(app("api", health = "Degraded")), listOf(set("tenants", failed))), now)
    assertEquals(listOf("tenants", "blog"), ArgoModule.problems(ArgoLists(listOf(app("blog", sync = "OutOfSync")), sets = null), now, before).map { it.name })
    assertEquals(emptyList<AttentionItem>(), ArgoModule.problems(ArgoLists(emptyList()), now, before))
  }

  /** A set that syncs by steps: [apps] as name, step and state of each, which took it at [since]. */
  private fun stepped(vararg apps: Triple<String, Int, String>, since: String = "2026-12-06T11:50:00Z"): JsonObject {
    val states = apps.joinToString(",") { (name, step, state) -> """{"application":"$name","step":"$step","status":"$state","lastTransitionTime":"$since"}""" }
    return json
      .parseToJsonElement(
        """{"metadata":{"name":"tenants","namespace":"argocd"},"spec":{"strategy":{"type":"RollingSync","rollingSync":{"steps":[{},{},{}]}}},
        "status":{"conditions":[{"type":"RolloutProgressing","status":"True","lastTransitionTime":"2026-12-06T11:40:00Z"}],"applicationStatus":[$states]}}"""
      )
      .jsonObject
  }

  private val behind = listOf(app("prod-a", sync = "OutOfSync"), app("prod-b", sync = "OutOfSync"))

  @Test
  fun theAppsThatWaitForTheirStepAreToldByTheOneThatHoldsThem() {
    val set = stepped(Triple("qa", 1, "Progressing"), Triple("prod-a", 2, "Waiting"), Triple("prod-b", 3, "Waiting"), since = "2026-12-06T08:00:00Z")
    val read = ArgoLists(behind + app("qa", health = "Degraded") + app("blog", sync = "OutOfSync"), listOf(set))
    val items = ArgoModule.problems(read, now)
    assertEquals(listOf("qa" to 2, "blog" to 0), items.map { it.name to it.holds })
    assertEquals(setOf("prod-a", "prod-b"), items.first().standsFor.map { it.name }.toSet())
    assertEquals("the app says it", emptyList<AttentionItem>(), ArgoModule.underWay(read, now))
  }

  @Test
  fun aSetThatGoesFromStepToStepIsUnderWay() {
    val read = ArgoLists(behind + app("qa"), listOf(stepped(Triple("qa", 1, "Progressing"), Triple("prod-a", 2, "Waiting"), Triple("prod-b", 3, "Waiting"))))
    assertEquals(emptyList<AttentionItem>(), ArgoModule.problems(read, now))
    val item = ArgoModule.underWay(read, now).single()
    assertEquals("ApplicationSet" to "tenants", item.kind to item.name)
    assertEquals("Step 1 of 3", item.message.en())
    assertEquals("2026-12-06T11:40:00Z", item.event?.at)
    assertEquals("2 ApplicationSets syncing step by step", txt(ArgoModule.groupTitle(item.trouble), 2).en())
  }

  @Test
  fun theAppsOfAStepThatDoesNotEndAreListed() {
    val read = ArgoLists(behind + app("qa"), listOf(stepped(Triple("qa", 1, "Progressing"), Triple("prod-a", 2, "Waiting"), Triple("prod-b", 3, "Waiting"), since = "2026-12-06T08:00:00Z")))
    assertEquals(listOf("prod-a", "prod-b"), ArgoModule.problems(read, now).map { it.name })
    assertEquals(emptyList<AttentionItem>(), ArgoModule.underWay(read, now))
  }

  @Test
  fun anAppOutOfSyncThatNothingHoldsIsListed() {
    // A step of a `maxUpdate` of 0 is left to a person, and so is an app in no step.
    val left = ArgoModule.problems(ArgoLists(behind, listOf(stepped(Triple("prod-a", 1, "Waiting"), Triple("prod-b", 2, "Waiting")))), now)
    assertEquals(listOf("prod-a" to 1), left.map { it.name to it.holds })
    val none = ArgoModule.problems(ArgoLists(behind + app("qa"), listOf(stepped(Triple("qa", 1, "Progressing"), Triple("prod-a", -1, "Waiting"), Triple("prod-b", 2, "Waiting")))), now)
    assertEquals(listOf("prod-a"), none.map { it.name })
  }

  @Test
  fun anAppThatWaitsAndHasATroubleOfItsOwnIsListed() {
    val apps = listOf(app("qa", health = "Degraded"), app("prod-a", sync = "OutOfSync", conditions = condition("ComparisonError", "repository not found")), app("prod-b", sync = "OutOfSync", health = "Degraded"))
    val items = ArgoModule.problems(ArgoLists(apps, listOf(stepped(Triple("qa", 1, "Progressing"), Triple("prod-a", 2, "Waiting"), Triple("prod-b", 2, "Waiting")))), now)
    assertEquals(setOf("prod-a", "prod-b", "qa"), items.map { it.name }.toSet())
    assertEquals("each has an item of its own", 0, items.first { it.name == "qa" }.holds)
  }

  @Test
  fun theAppsOfAStepSyncedAFewAtATimeWaitForThoseSynced() {
    val apps = listOf(app("a", health = "Degraded"), app("b", sync = "OutOfSync"))
    assertEquals(listOf("a" to 1), ArgoModule.problems(ArgoLists(apps, listOf(stepped(Triple("a", 1, "Progressing"), Triple("b", 1, "Waiting")))), now).map { it.name to it.holds })
  }

  @Test
  fun anAppUnderWayIsToldWhenASetOfItsNameHasAnError() {
    val apps = listOf(app("tenants", health = "Progressing", since = "2026-12-06T11:50:00Z"))
    assertEquals(listOf("tenants"), ArgoModule.underWay(ArgoLists(apps, listOf(set("tenants", failed))), now).map { it.name })
  }

  @Test
  fun theLiveAppsKeepTheSetsOfTheRead() = runTest {
    val objects =
      object : LiveObjects {
        override suspend fun versionOf(group: String, kind: String): String? = null

        override fun watch(type: ResourceType, namespace: String, name: String): Flow<WorkloadLive> = emptyFlow()
      }
    val read = Loaded(ArgoLists(listOf(app("shop")), listOf(set("tenants", failed))), fetchedAt = 5)
    assertEquals(read, ArgoModule.live(MutableStateFlow(read), objects) {}.first { it.value?.sets?.isNotEmpty() == true })
  }
}
