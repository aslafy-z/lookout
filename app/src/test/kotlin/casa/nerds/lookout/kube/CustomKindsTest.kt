package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.DesignedObjects
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomKindsTest {

  private fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun crd(versions: String, scope: String = "Namespaced", status: String = "", conversion: String = "") =
    json(
      """{"kind":"CustomResourceDefinition","metadata":{"name":"widgets.example.com"},
      "spec":{"group":"example.com","scope":"$scope","names":{"kind":"Widget","plural":"widgets"},"versions":[$versions]$conversion}$status}"""
    )

  @Test
  fun theStoredVersionIsListedWhenItIsServed() {
    val kind = CustomKinds.of(crd("""{"name":"v1","served":true,"storage":false},{"name":"v2","served":true,"storage":true}"""))!!
    assertEquals(ResourceType("Widget", "example.com", "v2", "widgets", true), kind.type)
    assertNull(kind.unserved)
  }

  @Test
  fun aStoredVersionNoLongerServedLeavesTheFirstServedOne() {
    val kind = CustomKinds.of(crd("""{"name":"v1","served":false,"storage":true},{"name":"v2","served":true,"storage":false}"""))!!
    assertEquals("v2", kind.type?.version)
  }

  @Test
  fun aKindServedAtNoVersionSaysSo() {
    val kind = CustomKinds.of(crd("""{"name":"v1","served":false,"storage":true}"""))!!
    assertNull(kind.type)
    assertEquals("The cluster serves Widget at no version: no object of it can be listed.", kind.unserved?.en())
  }

  @Test
  fun aKindNotEstablishedSaysWhyInTheClustersWords() {
    val status = ""","status":{"conditions":[{"type":"NamesAccepted","status":"True"},{"type":"Established","status":"False","reason":"Installing","message":"the initial names have not been accepted"}]}"""
    val kind = CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true}""", status = status))!!
    assertEquals("Widget is not served yet: the initial names have not been accepted", kind.unserved?.en())
  }

  @Test
  fun namesRefusedMakeTheKindUnserved() {
    val status = ""","status":{"conditions":[{"type":"NamesAccepted","status":"False","reason":"ShortNamesConflict","message":"\"wd\" is already in use"},{"type":"Established","status":"True"}]}"""
    assertEquals("Widget is not served yet: \"wd\" is already in use", CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true}""", status = status))!!.unserved?.en())
  }

  @Test
  fun aConversionWebhookIsNamedByItsService() {
    val conversion = ""","conversion":{"strategy":"Webhook","webhook":{"clientConfig":{"service":{"namespace":"widgets","name":"webhook"}}}}"""
    assertEquals("widgets/webhook", CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true}""", conversion = conversion))!!.webhook)
    val url = ""","conversion":{"strategy":"Webhook","webhook":{"clientConfig":{"url":"https://hooks.example.com/convert"}}}"""
    assertEquals("https://hooks.example.com/convert", CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true}""", conversion = url))!!.webhook)
    assertNull(CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true}""", conversion = ""","conversion":{"strategy":"None"}"""))!!.webhook)
  }

  @Test
  fun aClusterScopedKindIsListedWithoutNamespaces() {
    val kind = CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true}""", scope = "Cluster"))!!
    assertFalse(kind.namespaced)
    assertFalse(kind.type!!.namespaced)
  }

  @Test
  fun notACrdIsNoKind() {
    assertNull(CustomKinds.of(json("""{"kind":"ConfigMap","metadata":{"name":"x"}}""")))
  }

  @Test
  fun theCatalogsPreferredVersionWinsOverTheStoredOne() {
    val kind = CustomKinds.of(crd("""{"name":"v1","served":true,"storage":true},{"name":"v2","served":true,"storage":false}"""))!!
    val catalog = ApiCatalog(listOf(ApiKind(ResourceType("Widget", "example.com", "v2", "widgets", true), "widget", emptyList(), listOf("v2", "v1"))))
    assertEquals("v2", kind.listed(catalog)?.version)
    assertEquals("v1", kind.listed(null)?.version)
    assertEquals("v1", kind.listed(ApiCatalog(emptyList()))?.version)
  }

  private fun item(name: String, namespace: String? = "shop", status: String = "", deleting: Boolean = false) =
    json(
      """{"metadata":{"name":"$name"${namespace?.let { ""","namespace":"$it"""" } ?: ""}${if (deleting) ""","deletionTimestamp":"2026-12-13T10:00:00Z"""" else ""}}${if (status.isEmpty()) "" else ""","status":$status"""}}"""
    )

  @Test
  fun readyTrueIsHealthyAndSaysNothing() {
    val i = CustomKinds.instance(item("a", status = """{"conditions":[{"type":"Ready","status":"True","reason":"Ready"}]}"""))
    assertEquals(InstanceHealth.OK, i.health)
    assertNull(i.state)
  }

  @Test
  fun readyFalseFailsWithTheClustersMessage() {
    val i = CustomKinds.instance(item("a", status = """{"conditions":[{"type":"Ready","status":"False","reason":"DoesNotExist","message":"Issuer letsencrypt not found"}]}"""))
    assertEquals(InstanceHealth.FAIL, i.health)
    assertEquals("Issuer letsencrypt not found", i.state?.en())
    assertEquals("Not ready", CustomKinds.instance(item("b", status = """{"conditions":[{"type":"Ready","status":"False"}]}""")).state?.en())
    assertEquals("Pending", CustomKinds.instance(item("c", status = """{"conditions":[{"type":"Ready","status":"False","reason":"Pending"}]}""")).state?.en())
  }

  @Test
  fun notReadyWhileAControllerWorksIsUnderWay() {
    val i = CustomKinds.instance(item("a", status = """{"conditions":[{"type":"Ready","status":"False","reason":"DoesNotExist","message":"Issuing certificate as Secret does not exist"},{"type":"Issuing","status":"True"}]}"""))
    assertEquals(InstanceHealth.PENDING, i.health)
    assertEquals("Issuing certificate as Secret does not exist", i.state?.en())
  }

  @Test
  fun aControllerTryingAgainAfterAFailureIsStillFailing() {
    val flux = """{"conditions":[{"type":"Ready","status":"False","reason":"GitOperationFailed","message":"failed to checkout"},{"type":"Reconciling","status":"True","reason":"ProgressingWithRetry"},{"type":"FetchFailed","status":"True"}]}"""
    assertEquals(InstanceHealth.FAIL, CustomKinds.instance(item("a", status = flux)).health)
    val retry = """{"conditions":[{"type":"Ready","status":"False","reason":"BuildFailed"},{"type":"Reconciling","status":"True","reason":"ProgressingWithRetry"}]}"""
    assertEquals(InstanceHealth.FAIL, CustomKinds.instance(item("b", status = retry)).health)
  }

  @Test
  fun anArgoCdAppTellsItsHealthApart() {
    assertEquals(InstanceHealth.OK, CustomKinds.instance(item("a", status = """{"health":{"status":"Healthy"},"sync":{"status":"Synced"}}""")).health)
    CustomKinds.instance(item("b", status = """{"health":{"status":"Degraded","message":"Deployment web exceeded its progress deadline"},"conditions":[{"type":"SyncError","message":"x"}]}""")).let {
      assertEquals(InstanceHealth.FAIL, it.health)
      assertEquals("Deployment web exceeded its progress deadline", it.state?.en())
    }
    assertEquals(InstanceHealth.FAIL, CustomKinds.instance(item("c", status = """{"health":{"status":"Missing"}}""")).health)
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(item("d", status = """{"health":{"status":"Progressing"}}""")).health)
    assertNull(CustomKinds.instance(item("e", status = """{"health":{"status":"Suspended"}}""")).health)
  }

  @Test
  fun readyUnknownIsUnderWay() {
    val i = CustomKinds.instance(item("a", status = """{"conditions":[{"type":"Ready","status":"Unknown","reason":"Progressing","message":"Reconciliation in progress"}]}"""))
    assertEquals(InstanceHealth.PENDING, i.health)
    assertEquals("Reconciliation in progress", i.state?.en())
  }

  @Test
  fun aTroubleConditionFailsAnObjectWithoutReady() {
    val i = CustomKinds.instance(item("a", status = """{"conditions":[{"type":"Available","status":"True"},{"type":"Degraded","status":"True","message":"2 replicas down"}]}"""))
    assertEquals(InstanceHealth.FAIL, i.health)
    assertEquals("2 replicas down", i.state?.en())
    // Conditions that tell nothing of health leave it unknown.
    assertNull(CustomKinds.instance(item("b", status = """{"conditions":[{"type":"Synced","status":"True"}]}""")).health)
  }

  @Test
  fun aPhaseTellsHealthWhenNoConditionDoes() {
    assertEquals(InstanceHealth.OK, CustomKinds.instance(item("a", status = """{"phase":"Completed"}""")).health)
    assertNull(CustomKinds.instance(item("a", status = """{"phase":"Completed"}""")).state)
    CustomKinds.instance(item("b", status = """{"phase":"Failed"}""")).let {
      assertEquals(InstanceHealth.FAIL, it.health)
      assertEquals("Failed", it.state?.en())
    }
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(item("c", status = """{"phase":"InProgress"}""")).health)
    // A phase Lookout cannot read is shown as written, with no health.
    CustomKinds.instance(item("d", status = """{"phase":"Sleeping"}""")).let {
      assertNull(it.health)
      assertEquals("Sleeping", it.state?.en())
    }
  }

  @Test
  fun aStateUnderAnotherNameIsReadAsAPhase() {
    // As cert-manager's Order and the operator of VictoriaMetrics write it.
    assertEquals(Instance("shop", "a", InstanceHealth.OK, null), CustomKinds.instance(item("a", status = """{"state":"valid"}""")))
    assertEquals(Instance("shop", "b", InstanceHealth.OK, null), CustomKinds.instance(item("b", status = """{"updateStatus":"operational"}""")))
    val failed = CustomKinds.instance(item("c", status = """{"updateStatus":"failed","reason":"bad expression in group a"}"""))
    assertEquals(InstanceHealth.FAIL to "failed: bad expression in group a", failed.health to failed.state?.en())
    // A state that is no word, as an object of fields, tells nothing here.
    assertNull(CustomKinds.instance(item("d", status = """{"state":{"running":true}}""")).health)
  }

  @Test
  fun conditionsAloneTellTheWorstOfThem() {
    fun told(vararg conditions: String) = CustomKinds.instance(item("a", status = """{"conditions":[${conditions.joinToString(",")}]}""")).let { it.health to it.state?.en() }
    // A policy of Cilium that does not parse, a queue of Kueue with no room left, one its owner stopped.
    assertEquals(InstanceHealth.LOOK to "Valid=False: unknown entity", told("""{"type":"Valid","status":"False","message":"unknown entity"}"""))
    assertEquals(InstanceHealth.PENDING to "QuotaReserved=False: no room left", told("""{"type":"QuotaReserved","status":"False","reason":"Pending","message":"no room left"}"""))
    assertEquals(InstanceHealth.LOOK to "Active=False: Stopped", told("""{"type":"Active","status":"False","reason":"Stopped"}"""))
    assertEquals(InstanceHealth.OK to null, told("""{"type":"Valid","status":"True"}""", """{"type":"Paused","status":"False"}"""))
  }

  @Test
  fun anObjectBeingDeletedIsUnderWay() {
    val i = CustomKinds.instance(item("a", status = """{"conditions":[{"type":"Ready","status":"True"}]}""", deleting = true))
    assertEquals(InstanceHealth.PENDING, i.health)
    assertEquals("Being deleted", i.state?.en())
  }

  @Test
  fun theWorstComeFirstThenByNamespaceAndName() {
    val ok = Instance("b", "z", InstanceHealth.OK, null)
    val unknown = Instance("a", "y", null, null)
    val failing = Instance("c", "x", InstanceHealth.FAIL, null)
    val pending = Instance("a", "w", InstanceHealth.PENDING, null)
    val ok2 = Instance("a", "v", InstanceHealth.OK, null)
    assertEquals(listOf(failing, pending, ok2, unknown, ok), CustomKinds.sorted(listOf(ok, unknown, failing, pending, ok2)))
  }

  @Test
  fun theNamespaceIsSaidOnceWhenAllShareIt() {
    val one = InstanceList(listOf(Instance("shop", "a", InstanceHealth.OK, null), Instance("shop", "b", InstanceHealth.FAIL, null)), total = 2)
    assertEquals("shop", one.sharedNamespace)
    assertEquals("All in shop · 1 failing", CustomKinds.summary(one)?.en())
    val many = InstanceList(listOf(Instance("shop", "a", InstanceHealth.PENDING, null), Instance("media", "b", null, null)), total = 2)
    assertNull(many.sharedNamespace)
    assertEquals("In 2 namespaces · 1 under way", CustomKinds.summary(many)?.en())
    val cluster = InstanceList(listOf(Instance(null, "a", InstanceHealth.OK, null)), total = 1)
    assertNull(cluster.sharedNamespace)
    assertNull(CustomKinds.summary(cluster))
    assertNull(CustomKinds.summary(InstanceList(emptyList(), total = 0)))
  }

  @Test
  fun aListPastItsCapSaysHowManyItLeftOut() {
    val capped = InstanceList(listOf(Instance(null, "a", null, null)), total = 3000, more = true)
    assertEquals("The first 1 of 3000 are listed.", CustomKinds.capped(capped)?.en())
    assertNull(CustomKinds.capped(InstanceList(listOf(Instance(null, "a", null, null)), total = 1)))
    assertEquals("The first 1 are listed; the cluster did not say how many more there are.", CustomKinds.capped(InstanceList(listOf(Instance(null, "a", null, null)), total = 1, more = true))?.en())
  }

  @Test
  fun aRowTellsWhatThePageOfItsKindTells() {
    val type = ResourceType("HTTPRoute", "gateway.networking.k8s.io", "v1", "httproutes", namespaced = true)
    fun route(status: String) = json("""{"metadata":{"name":"web","namespace":"shop"},"spec":{"parentRefs":[{"name":"main"}],"rules":[{"backendRefs":[{"name":"web","port":80}]}]}$status}""")
    fun told(status: String, of: ResourceType = type) = route(status).let { CustomKinds.instance(it, DesignedObjects.page(of, it, Instant.parse("2026-12-24T20:00:00Z"))) }
    fun answer(accepted: String, reason: String, message: String) =
      ""","status":{"parents":[{"parentRef":{"name":"main"},"controllerName":"x","conditions":[{"type":"Accepted","status":"$accepted","reason":"$reason","message":"$message"},{"type":"ResolvedRefs","status":"True"}]}]}"""
    val refused = told(answer("False", "NoMatchingListenerHostname", "No listener takes web.example.com"))
    assertEquals(InstanceHealth.FAIL, refused.health)
    assertTrue(refused.state?.en().orEmpty(), "No listener takes web.example.com" in refused.state?.en().orEmpty())
    // Accepted is all its Gateway says: whether its Services have a pod is read on its page.
    val taken = told(answer("True", "Accepted", ""))
    assertNull(taken.health)
    assertEquals("Accepted", taken.state?.en())
    // At a version the page does not know, the row is that of any kind.
    assertEquals(Instance("shop", "web", null, null), told(answer("False", "NotAllowedByListeners", "x"), type.copy(version = "v1alpha9")))
  }

  @Test
  fun aRowKeepsWhatAnyKindTellsWhereThePageSaysNoMore() {
    val ready = item("a", status = """{"conditions":[{"type":"Ready","status":"False","reason":"Creating"},{"type":"Reconciling","status":"True"}]}""")
    assertEquals(CustomKinds.instance(ready), CustomKinds.instance(ready, KindPage()))
    assertEquals(CustomKinds.instance(ready), CustomKinds.instance(ready, null))
    // Under way stays so when the page heads it in its own words; nothing answered yet is not fine.
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(ready, KindPage(headline = raw("Creating"))).health)
    for (told in listOf("", ""","status":{}""", ""","status":{"processing":true}""")) {
      val waiting = CustomKinds.instance(json("""{"metadata":{"name":"b"}$told}"""), KindPage(headline = raw("Pending")))
      assertNull(waiting.health)
      assertEquals("Pending", waiting.state?.en())
    }
    // Amber on the page is amber in the list, counted apart.
    val look = CustomKinds.instance(item("c", status = """{"phase":"Completed"}"""), KindPage(headline = raw("Completed"), problem = raw("2 of 40 volumes left out"), health = PageHealth.WARN))
    assertEquals(InstanceHealth.LOOK, look.health)
    assertEquals("2 of 40 volumes left out", look.state?.en())
    val rows = CustomKinds.sorted(listOf(Instance("shop", "d", InstanceHealth.PENDING, null), look.copy(namespace = "shop"), Instance("shop", "e", InstanceHealth.FAIL, null)))
    assertEquals(listOf("e", "c", "d"), rows.map { it.name })
    assertEquals("All in shop · 1 failing · 1 to look at · 1 under way", CustomKinds.summary(InstanceList(rows, 3))?.en())
  }

  @Test
  fun aPageWithNothingWrongToTellNeverClearsAFailure() {
    val failing = item("a", status = """{"phase":"Initializing","conditions":[{"type":"Ready","status":"False","reason":"BackendUnreachable"}]}""")
    val row = CustomKinds.instance(failing, KindPage(headline = raw("Initializing")))
    assertEquals(CustomKinds.instance(failing), row)
    assertEquals(InstanceHealth.FAIL, row.health)
  }

  @Test
  fun whatIsStoppedOnPurposeSaysSo() {
    val page = KindPage(headline = raw("Failed"), stopped = raw("Suspended"))
    // Whatever its status said when it was stopped: ready, failing or under way.
    for (status in listOf("True", "False", "Unknown")) {
      val obj = item("a", status = """{"conditions":[{"type":"Ready","status":"$status"}]}""")
      assertEquals(listOf(null, "Suspended"), CustomKinds.instance(obj, page).let { listOf(it.health, it.state?.en()) })
      assertNull(ObjectStates.designed(ObjectStates.custom(obj), page).health)
      // What the page finds wrong with it still leads.
      val broken = CustomKinds.instance(obj, page.copy(problem = raw("The cron cannot be read")))
      assertEquals(InstanceHealth.FAIL, broken.health)
      assertEquals("The cron cannot be read", broken.state?.en())
    }
  }

  @Test
  fun theKindsThatCanBeHeldSayTheyAre() {
    fun row(type: ResourceType, text: String) = json(text).let { CustomKinds.instance(it, DesignedObjects.page(type, it, Instant.parse("2026-12-24T20:00:00Z"))) }
    val ready = """"status":{"conditions":[{"type":"Ready","status":"True"}]}"""
    val held =
      listOf(
        row(ResourceType("Kustomization", "kustomize.toolkit.fluxcd.io", "v1", "kustomizations", namespaced = true), """{"metadata":{"name":"a","namespace":"b"},"spec":{"suspend":true},$ready}"""),
        row(ResourceType("HelmRelease", "helm.toolkit.fluxcd.io", "v2", "helmreleases", namespaced = true), """{"metadata":{"name":"a","namespace":"b"},"spec":{"suspend":true},$ready}"""),
        row(ResourceType("GitRepository", "source.toolkit.fluxcd.io", "v1", "gitrepositories", namespaced = true), """{"metadata":{"name":"a","namespace":"b"},"spec":{"suspend":true},$ready}"""),
        row(ResourceType("Schedule", "velero.io", "v1", "schedules", namespaced = true), """{"metadata":{"name":"a","namespace":"b"},"spec":{"paused":true,"schedule":"0 1 * * *"},"status":{"phase":"Enabled"}}"""),
        row(ResourceType("Cluster", "postgresql.cnpg.io", "v1", "clusters", namespaced = true), """{"metadata":{"name":"a","namespace":"b","annotations":{"cnpg.io/hibernation":"on"}},"spec":{"instances":1},$ready}"""),
      )
    assertEquals(listOf(null, null, null, null, null), held.map { it.health })
    assertEquals(listOf("Suspended", "Suspended", "Suspended", "Paused", "Hibernated"), held.map { it.state?.en() })
  }

  private fun page(names: List<String>, next: String? = null, remaining: Int? = null) =
    json(
      """{"metadata":{${listOfNotNull(next?.let { """"continue":"$it"""" }, remaining?.let { """"remainingItemCount":$it""" }).joinToString(",")}},
      "items":[${names.joinToString(",") { """{"metadata":{"name":"$it","namespace":"shop"}}""" }}]}"""
    )

  @Test
  fun pagesAreReadUntilTheListEnds() = runTest {
    val asked = mutableListOf<String>()
    val list =
      CustomKinds.readPages("/apis/example.com/v1/widgets", pageSize = 2, cap = 10) { path ->
        asked += path
        if ("continue" in path) page(listOf("c")) else page(listOf("a", "b"), next = "t 1", remaining = 1)
      }
    assertEquals(listOf("/apis/example.com/v1/widgets?limit=2", "/apis/example.com/v1/widgets?limit=2&continue=t+1"), asked)
    assertEquals(listOf("a", "b", "c"), list.rows.map { it.name })
    assertEquals(3, list.total)
    assertFalse(list.more)
  }

  @Test
  fun readingStopsAtTheCapAndCountsTheRest() = runTest {
    var calls = 0
    val list =
      CustomKinds.readPages("/apis/example.com/v1/widgets", pageSize = 2, cap = 2) {
        calls++
        page(listOf("a", "b"), next = "t", remaining = 98)
      }
    assertEquals(1, calls)
    assertEquals(2, list.rows.size)
    assertEquals(100, list.total)
    assertTrue(list.more)
  }

  @Test
  fun anExpiredContinueStartsTheListAgainOnce() = runTest {
    var expired = false
    val list =
      CustomKinds.readPages("/apis/example.com/v1/widgets", pageSize = 2, cap = 10) { path ->
        when {
          "continue" in path && !expired -> { expired = true; throw KubeApiException(410, "the provided continue parameter is too old") }
          "continue" in path -> page(listOf("c"))
          else -> page(listOf("a", "b"), next = "t", remaining = 1)
        }
      }
    assertEquals(listOf("a", "b", "c"), list.rows.map { it.name })
  }

  @Test
  fun namespacesReadSideBySideShareOneCap() = runTest {
    val budget = java.util.concurrent.atomic.AtomicInteger(3)
    val first = CustomKinds.readPages("/apis/example.com/v1/namespaces/a/widgets", pageSize = 2, budget = budget) { page(listOf("a", "b"), next = "t", remaining = 10) }
    val second = CustomKinds.readPages("/apis/example.com/v1/namespaces/b/widgets", pageSize = 2, budget = budget) { page(listOf("c", "d"), next = "t", remaining = 10) }
    // The first reads past the shared cap of 3 by one page, the second stops after its first page.
    assertEquals(4, first.rows.size)
    assertTrue(first.more)
    assertEquals(2, second.rows.size)
    assertTrue(second.more)
  }

  @Test
  fun aCountReadTakesTheRemainingItems() {
    assertEquals(41, CustomKinds.count(page(listOf("a"), next = "t", remaining = 40)))
    assertEquals(2, CustomKinds.count(page(listOf("a", "b"))))
    // A list cut short that does not say how much is left counts nothing.
    assertNull(CustomKinds.count(page(listOf("a"), next = "t")))
  }

  @Test
  fun listsOfSeveralNamespacesAreJoined() {
    val joined = InstanceList.join(listOf(InstanceList(listOf(Instance("a", "x", null, null)), 1), InstanceList(listOf(Instance("b", "y", null, null)), 5, more = true)))
    assertEquals(2, joined.rows.size)
    assertEquals(6, joined.total)
    assertTrue(joined.more)
  }
}
