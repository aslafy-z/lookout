package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoApp
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionArgoTest {

  private val json = Json { ignoreUnknownKeys = true }

  private fun app(name: String, sync: String = "Synced", health: String = "Healthy", conditions: String = "") =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"$name","namespace":"argocd"},"status":{"sync":{"status":"$sync"},"health":{"status":"$health"},"conditions":[$conditions]}}""",
    )

  private fun condition(type: String, message: String) = """{"type":"$type","message":"$message"}"""

  @Test
  fun anAppWhoseOnlyTroubleIsAnErrorConditionIsListedWithItsMessage() {
    val unreadable = app("dns", sync = "Unknown", conditions = condition("SharedResourceWarning", "Namespace/dns is shared") + "," + condition("ComparisonError", " failed to resolve revision "))
    val items = Attention.argo(listOf(app("fine"), unreadable))
    assertEquals(listOf(AttentionItem.GitOpsApp("dns", "argocd", "Unknown", "Healthy", "ComparisonError", "failed to resolve revision")), items)
    assertEquals(Severity.WARN, items.single().severity)
    assertEquals("Application|argocd|dns|gitops", items.single().id.key)
  }

  @Test
  fun aWarningConditionAloneListsNothing() {
    assertEquals(emptyList<AttentionItem>(), Attention.argo(listOf(app("edge", conditions = condition("OrphanedResourceWarning", "2 orphaned resources")))))
  }

  @Test
  fun anErrorOnADegradedAppFails() {
    val items = Attention.argo(listOf(app("shop", sync = "OutOfSync", health = "Degraded", conditions = condition("SyncError", "one or more objects failed to apply"))))
    assertEquals(listOf(AttentionItem.GitOpsApp("shop", "argocd", "OutOfSync", "Degraded", "SyncError", "one or more objects failed to apply")), items)
    assertEquals(Severity.FAIL, items.single().severity)
  }

  @Test
  fun degradedMissingAndOutOfSyncAppsAreListedFailingFirstThenByName() {
    val items = Attention.argo(listOf(app("web", sync = "OutOfSync"), app("ghost", health = "Missing"), app("api", health = "Degraded"), app("bad", conditions = condition("InvalidSpecError", "")), app("fine")))
    assertEquals(listOf("api", "ghost", "bad", "web"), items.map { it.name })
    assertEquals(listOf(Severity.FAIL, Severity.FAIL, Severity.WARN, Severity.WARN), items.map { it.severity })
    assertEquals(AttentionItem.GitOpsApp("bad", "argocd", "Synced", "Healthy", "InvalidSpecError", null), items[2])
  }
}
