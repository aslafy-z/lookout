package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoApp
import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionArgoTest {

  private val json = Json { ignoreUnknownKeys = true }

  private val now = Instant.parse("2026-12-06T12:00:00Z")

  private fun app(name: String, sync: String = "Synced", health: String = "Healthy", conditions: String = "", since: String? = null, created: String? = null, operation: String? = null) =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"$name","namespace":"argocd"${created?.let { ""","creationTimestamp":"$it"""" }.orEmpty()}},
        "status":{"sync":{"status":"$sync"},"health":{"status":"$health"${since?.let { ""","lastTransitionTime":"$it"""" }.orEmpty()}},"conditions":[$conditions]${operation?.let { ""","operationState":$it""" }.orEmpty()}}}""",
    )

  private fun condition(type: String, message: String) = """{"type":"$type","message":"$message"}"""

  @Test
  fun anAppWhoseOnlyTroubleIsAnErrorConditionIsListedWithItsMessage() {
    val unreadable = app("dns", sync = "Unknown", conditions = condition("SharedResourceWarning", "Namespace/dns is shared") + "," + condition("ComparisonError", " failed to resolve revision "))
    val items = Attention.argo(listOf(app("fine"), unreadable), now)
    assertEquals(listOf(AttentionItem.GitOpsApp("dns", "argocd", "Unknown", "Healthy", "ComparisonError", "failed to resolve revision")), items)
    assertEquals(Severity.WARN, items.single().severity)
    assertEquals("Application|argocd|dns|gitops", items.single().id.key)
  }

  @Test
  fun aWarningConditionAloneListsNothing() {
    assertEquals(emptyList<AttentionItem>(), Attention.argo(listOf(app("edge", conditions = condition("OrphanedResourceWarning", "2 orphaned resources"))), now))
  }

  @Test
  fun anErrorOnADegradedAppFails() {
    val items = Attention.argo(listOf(app("shop", sync = "OutOfSync", health = "Degraded", conditions = condition("SyncError", "one or more objects failed to apply"))), now)
    assertEquals(listOf(AttentionItem.GitOpsApp("shop", "argocd", "OutOfSync", "Degraded", "SyncError", "one or more objects failed to apply")), items)
    assertEquals(Severity.FAIL, items.single().severity)
  }

  @Test
  fun degradedMissingAndOutOfSyncAppsAreListedFailingFirstThenByName() {
    val items = Attention.argo(listOf(app("web", sync = "OutOfSync"), app("ghost", health = "Missing"), app("api", health = "Degraded"), app("bad", conditions = condition("InvalidSpecError", "")), app("fine")), now)
    assertEquals(listOf("api", "ghost", "bad", "web"), items.map { it.name })
    assertEquals(listOf(Severity.FAIL, Severity.FAIL, Severity.WARN, Severity.WARN), items.map { it.severity })
    assertEquals(AttentionItem.GitOpsApp("bad", "argocd", "Synced", "Healthy", "InvalidSpecError", null), items[2])
  }

  @Test
  fun anAppWhoseHealthIsUnknownIsListedOnceItIsNotNew() {
    val items =
      Attention.argo(
        listOf(app("blind", health = "Unknown"), app("old", health = "Unknown", created = "2026-12-06T11:57:59Z"), app("new", health = "Unknown", created = "2026-12-06T11:58:30Z"), app("unsure", sync = "Unknown")),
        now,
      )
    assertEquals(listOf(AttentionItem.GitOpsApp("blind", "argocd", "Synced", "Unknown"), AttentionItem.GitOpsApp("old", "argocd", "Synced", "Unknown")), items)
    assertEquals(listOf(Severity.WARN, Severity.WARN), items.map { it.severity })
  }

  @Test
  fun anAppProgressingForOverHalfAnHourIsListedWithSinceWhen() {
    val items =
      Attention.argo(
        listOf(app("rolling", health = "Progressing", since = "2026-12-06T11:30:00Z"), app("stuck", health = "Progressing", since = "2026-12-02T08:00:00Z"), app("undated", health = "Progressing")),
        now,
      )
    assertEquals(listOf(AttentionItem.GitOpsApp("stuck", "argocd", "Synced", "Progressing", progressingSince = "2026-12-02T08:00:00Z")), items)
    assertEquals(Severity.WARN, items.single().severity)
  }

  @Test
  fun aSyncRunningForOverHalfAnHourDatesAnAppThatDoesNotDateItsHealth() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T10:00:00Z"}"""
    val ended = """{"phase":"Succeeded","startedAt":"2026-12-06T10:00:00Z","finishedAt":"2026-12-06T10:01:00Z"}"""
    val items = Attention.argo(listOf(app("waiting", health = "Progressing", operation = running), app("later", health = "Progressing", operation = ended)), now)
    assertEquals(listOf(AttentionItem.GitOpsApp("waiting", "argocd", "Synced", "Progressing", progressingSince = "2026-12-06T10:00:00Z", syncingSince = "2026-12-06T10:00:00Z")), items)
  }

  @Test
  fun aSyncRunningForOverHalfAnHourListsAHealthyApp() {
    val long = """{"phase":"Running","startedAt":"2026-12-06T10:00:00Z"}"""
    val short = """{"phase":"Running","startedAt":"2026-12-06T11:50:00Z"}"""
    val items = Attention.argo(listOf(app("hung", operation = long), app("fresh", operation = short)), now)
    assertEquals(listOf(AttentionItem.GitOpsApp("hung", "argocd", "Synced", "Healthy", syncingSince = "2026-12-06T10:00:00Z")), items)
    assertEquals(Severity.WARN, items.single().severity)
  }

  @Test
  fun anAppListedForSomethingElseSaysItProgressesOnlyPastTheGrace() {
    val items = Attention.argo(listOf(app("a", sync = "OutOfSync", health = "Progressing", since = "2026-12-06T11:50:00Z"), app("b", sync = "OutOfSync", health = "Progressing", since = "2026-12-06T09:00:00Z")), now)
    assertEquals(listOf(null, "2026-12-06T09:00:00Z"), items.map { it.progressingSince })
  }

  @Test
  fun anAppOutOfSyncOrMissingWhileItsSyncRunsIsUnderWayNotTrouble() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z","syncResult":{"resources":[]}}"""
    val apps = listOf(app("shop", sync = "OutOfSync", health = "Missing", operation = running), app("web", sync = "OutOfSync", health = "Progressing", operation = running))
    assertEquals(emptyList<AttentionItem>(), Attention.argo(apps, now))
    val underWay = Attention.argoUnderWay(apps, now)
    assertEquals(listOf("shop", "web"), underWay.map { it.name })
    assertEquals(casa.nerds.lookout.integrations.ArgoOpStage.RUNNING, underWay.first().stage)
    assertEquals("2026-12-06T11:58:00Z", underWay.first().since)
    assertEquals(Severity.UNDER_WAY, underWay.first().severity)
    assertEquals("Application|argocd|shop|argo-under-way", underWay.first().id.key)
    assertEquals("sync-running", underWay.first().trouble)
  }

  @Test
  fun aDegradedAppOrAnErrorStaysTroubleWhileItsSyncRuns() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z"}"""
    val apps = listOf(app("api", sync = "OutOfSync", health = "Degraded", operation = running), app("dns", conditions = condition("ComparisonError", "x"), operation = running))
    assertEquals(listOf("api", "dns"), Attention.argo(apps, now).map { it.name })
    assertEquals(emptyList<AttentionItem>(), Attention.argoUnderWay(apps, now))
  }

  @Test
  fun aSyncPastHalfAnHourLeavesUnderWayForTheTroubleItem() {
    val long = """{"phase":"Running","startedAt":"2026-12-06T11:00:00Z"}"""
    val apps = listOf(app("slow", sync = "OutOfSync", operation = long))
    assertEquals(listOf(AttentionItem.GitOpsApp("slow", "argocd", "OutOfSync", "Healthy", syncingSince = "2026-12-06T11:00:00Z")), Attention.argo(apps, now))
    assertEquals(emptyList<AttentionItem>(), Attention.argoUnderWay(apps, now))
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
    val underWay = Attention.argoUnderWay(apps, now)
    assertEquals(listOf("syncing", "rolling", "undated"), underWay.map { it.name })
    assertEquals(listOf(null, null), underWay.drop(1).map { it.stage })
    assertEquals(listOf("2026-12-06T11:59:00Z", "2026-12-06T11:50:00Z", null), underWay.map { it.since })
    assertEquals("progressing", underWay[1].trouble)
    assertEquals(listOf("stuck"), Attention.argo(apps, now).map { it.name })
  }

  @Test
  fun appsUnderWayFollowTheItemsInNoCountThreeMakingOneGroup() {
    val running = """{"phase":"Running","startedAt":"2026-12-06T11:58:00Z"}"""
    val apps = listOf(app("broken", health = "Degraded")) + listOf("a", "b", "c").map { app(it, sync = "OutOfSync", operation = running) } + app("rolling", health = "Progressing")
    val list = Snoozes.arrange(Attention.argo(apps, now), emptyMap(), 0, Attention.argoUnderWay(apps, now))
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
    assertEquals(listOf(2, 1, 1, 2), apps.map { casa.nerds.lookout.integrations.Argo.rank(it, now) })
  }
}
