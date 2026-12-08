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
}
