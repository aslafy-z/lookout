package casa.nerds.lookout.integrations

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoTest {

  private val json = Json { ignoreUnknownKeys = true }

  private fun app(text: String) = json.decodeFromString(ArgoApp.serializer(), text)

  private val shop =
    app(
      """{"metadata":{"name":"shop","namespace":"argocd"},
      "spec":{"project":"tenants","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"}},
      "status":{
        "sync":{"status":"OutOfSync","revision":"4be1a7f0c2d9e1aa4be1a7f0c2d9e1aa4be1a7f0"},
        "health":{"status":"Degraded","message":"Deployment web exceeded its progress deadline"},
        "conditions":[
          {"type":"OrphanedResourceWarning","message":"Application has 2 orphaned resources","lastTransitionTime":"2026-12-06T08:00:00Z"},
          {"type":"SyncError","message":"Failed sync attempt: one or more objects failed to apply","lastTransitionTime":"2026-12-06T09:00:00Z"}],
        "resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"worker","status":"Synced","health":{"status":"Healthy"}},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"OutOfSync","health":{"status":"Degraded","message":"exceeded its progress deadline"}},
          {"kind":"Service","namespace":"shop","name":"web","status":"OutOfSync","health":{"status":"Healthy"}},
          {"kind":"ConfigMap","namespace":"shop","name":"a-flags","status":"Synced"}],
        "history":[
          {"id":7,"revision":"aaaaaaa","deployedAt":"2026-12-01T10:00:00Z","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"}},
          {"id":9,"revision":"ccccccc","deployedAt":"2026-12-05T10:00:00Z","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"},"initiatedBy":{"automated":true}},
          {"id":8,"revision":"bbbbbbb","deployedAt":"2026-12-03T10:00:00Z","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"},"initiatedBy":{"username":"admin"}}],
        "operationState":{"phase":"Failed","message":"one or more objects failed to apply","finishedAt":"2026-12-06T09:00:00Z","syncResult":{"resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced","message":"configmap/web-config unchanged","syncPhase":"Sync"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"migrate","status":"Synced","message":"Job has reached the specified backoff limit","hookType":"PreSync","hookPhase":"Failed","syncPhase":"PreSync"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"SyncFailed","message":"Deployment.apps \"web\" is invalid: spec.selector: field is immutable","syncPhase":"Sync"}]}}}}"""
    )

  private val stack =
    app(
      """{"metadata":{"name":"stack","namespace":"argocd"},
      "spec":{"project":"platform","sources":[
        {"repoURL":"https://charts.example.com","chart":"metrics","targetRevision":"1.4.2","helm":{"valueFiles":["${'$'}values/metrics.yaml"]}},
        {"repoURL":"https://git.example.com/values.git","targetRevision":"main","ref":"values"}]},
      "status":{"sync":{"status":"Synced","revisions":["1.4.2","0123456789abcdef0123456789abcdef01234567"]},"health":{"status":"Healthy"},
        "history":[{"id":3,"revisions":["1.4.1","fedcba9876543210fedcba9876543210fedcba98"],"sources":[
          {"repoURL":"https://charts.example.com","chart":"metrics","targetRevision":"1.4.1"},
          {"repoURL":"https://git.example.com/values.git","targetRevision":"main","ref":"values"}]}]}}"""
    )

  @Test
  fun conditionsComeErrorsFirst() {
    val conditions = Argo.conditions(shop)
    assertEquals(listOf("SyncError", "OrphanedResourceWarning"), conditions.map { it.type })
    assertTrue(Argo.isError(conditions[0]))
    assertFalse(Argo.isError(conditions[1]))
    assertEquals("Failed sync attempt: one or more objects failed to apply", conditions[0].message)
  }

  @Test
  fun syncResultsComeFailedFirstAndAFailedHookCounts() {
    val results = Argo.syncResults(shop.status.operationState)
    assertEquals(listOf("migrate", "web", "web-config"), results.map { it.name })
    assertEquals(listOf(true, true, false), results.map(Argo::failed))
    assertEquals("PreSync", results[0].hookType)
    assertEquals("Failed", results[0].hookPhase)
    assertEquals("batch", results[0].group)
    assertEquals(emptyList<ArgoSyncResource>(), Argo.syncResults(null))
  }

  @Test
  fun aSingleSourceCarriesTheComparedRevision() {
    val line = Argo.sources(shop).single()
    assertEquals("https://git.example.com/shop.git", line.source.repoURL)
    assertEquals("4be1a7f0c2d9e1aa4be1a7f0c2d9e1aa4be1a7f0", line.revision)
  }

  @Test
  fun everySourceOfAMultiSourceAppHasItsOwnRevision() {
    val lines = Argo.sources(stack)
    assertEquals(listOf("metrics", null), lines.map { it.source.chart })
    assertEquals(listOf("1.4.2", "0123456789abcdef0123456789abcdef01234567"), lines.map { it.revision })
    assertEquals("values", lines[1].source.ref)
    val deployed = Argo.sources(stack.status.history.single())
    assertEquals(listOf("1.4.1", "fedcba9876543210fedcba9876543210fedcba98"), deployed.map { it.revision })
  }

  @Test
  fun aCommitIsShortenedAndAVersionIsNot() {
    assertEquals("0123456", Argo.short("0123456789abcdef0123456789abcdef01234567"))
    assertEquals("1.4.2", Argo.short("1.4.2"))
    assertEquals("release-2026-12-06-with-a-very-long-name-xx", Argo.short("release-2026-12-06-with-a-very-long-name-xx"))
  }

  @Test
  fun resourcesAreGroupedByKindWithTroubleFirst() {
    val groups = Argo.resourceGroups(shop.status.resources)
    assertEquals(listOf("Deployment", "Service", "ConfigMap"), groups.map { it.kind })
    assertEquals(listOf("apps", "", ""), groups.map { it.group })
    assertEquals(listOf("web", "worker"), groups[0].resources.map { it.name })
    assertEquals(listOf(1, 1, 0), groups.map { it.troubled })
    assertEquals(listOf("a-flags", "web-config"), groups[2].resources.map { it.name })
    assertEquals("exceeded its progress deadline", groups[0].resources[0].health?.message)
  }

  @Test
  fun aKindServedByTwoGroupsMakesTwoGroups() {
    val resources = listOf(ArgoResource(group = "postgresql.cnpg.io", kind = "Cluster", name = "pg"), ArgoResource(group = "cluster.x-k8s.io", kind = "Cluster", name = "lab"))
    assertEquals(listOf("cluster.x-k8s.io", "postgresql.cnpg.io"), Argo.resourceGroups(resources).map { it.group })
  }

  @Test
  fun historyComesLatestFirstWithWhoStartedIt() {
    val history = Argo.history(shop)
    assertEquals(listOf(9L, 8L, 7L), history.map { it.id })
    assertEquals(true, history[0].initiatedBy?.automated)
    assertEquals("admin", history[1].initiatedBy?.username)
    assertEquals(null, history[2].initiatedBy)
  }

  @Test
  fun theViewHoldsEverySectionOfThePage() {
    val view = Argo.view(shop)
    assertEquals(1, view.sources.size)
    assertEquals(2, view.conditions.size)
    assertEquals(3, view.results.size)
    assertEquals(2, view.failed)
    assertEquals(3, view.groups.size)
    assertEquals(3, view.history.size)
  }

  @Test
  fun rowsCopyAsTabSeparatedLines() {
    assertEquals(
      "Job\tshop\tmigrate\tSynced\tPreSync\tFailed\tJob has reached the specified backoff limit",
      Argo.resultsText(Argo.syncResults(shop.status.operationState)).lines().first(),
    )
    assertEquals("Deployment\tshop\tweb\tOutOfSync\tDegraded\texceeded its progress deadline", Argo.resourcesText(Argo.resourceGroups(shop.status.resources)).lines().first())
  }
}
