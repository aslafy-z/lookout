package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the page of an object of an integration reads beside it, through its module. */
class ModulePagesTest {

  private val server = FakeServer()

  private val asked = CopyOnWriteArrayList<String>()

  /** The lists served, by path without the query; the rest is 404. */
  private val lists = mutableMapOf<String, List<JsonObject>>()

  /** The paths the credentials may not read. */
  private val forbidden = mutableSetOf<String>()

  private val firstAsk = CompletableDeferred<Unit>()

  init {
    server.dispatcher = { request ->
      asked += URLDecoder.decode(request.target, "UTF-8")
      firstAsk.complete(Unit)
      val path = request.url.encodedPath
      val list = lists[path]
      when {
        path in forbidden -> MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden","message":"pods is forbidden: User \"viewer\" cannot list resource"}""")
        list != null -> MockResponse(body = JsonObject(mapOf("items" to JsonArray(list))).toString())
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404}""")
      }
    }
  }

  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private val versions: VersionOf = { group, kind -> KnownVersions.of(group, kind)?.versions?.first() }

  private fun items(path: String): List<JsonObject> = (Json.parseToJsonElement(javaClass.getResource("/$path.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private fun JsonObject.meta(key: String): String? = ((this["metadata"] as JsonObject)[key] as? JsonPrimitive)?.content

  private fun named(path: String, name: String) = items(path).first { it.meta("name") == name }

  private fun opened(page: KindPage?): List<Ref> = page!!.let { it.entries + it.lists.flatMap { l -> l.entries } }.mapNotNull { it.target }

  private fun page(group: String, kind: String, obj: JsonObject): KindPage? = runBlocking { withTimeout(10_000) { IntegrationModules.page(PageObject(group, kind, obj.meta("namespace"), obj.meta("name")!!) { obj }, kube, versions) } }

  @Test
  fun aVeleroScheduleListsItsBackups() {
    // As the API server may answer: the items of a list without their kind.
    val backups = items("velero/backups").filter { "hourly-home-" in it.meta("name")!! }.map { JsonObject(it - "kind") }
    lists["/apis/velero.io/v1/namespaces/velero/backups"] = backups
    val page = page("velero.io", "Schedule", named("velero/schedules", "hourly-home"))
    assertEquals(backups.map { it.meta("name") }.toSet(), opened(page).map { it.name }.toSet())
    assertEquals(listOf("/apis/velero.io/v1/namespaces/velero/backups?labelSelector=velero.io/schedule-name=hourly-home"), asked)
  }

  @Test
  fun aVeleroPageStandsWithoutWhatItCannotList() {
    assertTrue(opened(page("velero.io", "Schedule", named("velero/schedules", "hourly-home"))).isEmpty())
    assertEquals(1, asked.size)
  }

  @Test
  fun aKopiurScheduleListsItsSnapshots() {
    val snapshots = items("kopiur/snapshots").filter { "photos-hourly-" in it.meta("name")!! }.map { JsonObject(it - "kind") }
    val schedule = named("kopiur/snapshotschedules", "photos-hourly")
    val path = "/apis/kopiur.home-operations.com/v1alpha1/namespaces/media/snapshots"
    lists[path] = snapshots
    val page = page("kopiur.home-operations.com", "SnapshotSchedule", schedule)
    assertEquals(snapshots.map { it.meta("name") }.toSet(), opened(page).map { it.name }.toSet())
    // Its policy is asked for by name, and this API server has none.
    assertEquals(setOf("$path?labelSelector=kopiur.home-operations.com/schedule=photos-hourly", "/apis/kopiur.home-operations.com/v1alpha1/namespaces/media/snapshotpolicies/photos"), asked.toSet())
    assertEquals(2, asked.size)
    assertEquals("SnapshotPolicy photos does not exist: this schedule takes no snapshot", page?.problem?.en())
  }

  @Test
  fun aNodePoolReadsItsClaimsWithoutWaitingForTheObject() {
    val pool = named("autoscalers/nodepools", "default")
    val claims = items("autoscalers/nodeclaims")
    lists["/apis/karpenter.sh/v1/nodeclaims"] = claims
    val of = PageObject("karpenter.sh", "NodePool", null, "default") { firstAsk.await().let { pool } }
    val page = runBlocking { withTimeout(10_000) { IntegrationModules.page(of, kube, versions) } }
    assertEquals(claims.map { it.meta("name") }.toSet(), opened(page).map { it.name }.toSet())
    assertEquals(listOf("/apis/karpenter.sh/v1/nodeclaims?labelSelector=karpenter.sh/nodepool=default"), asked)
  }

  @Test
  fun aNodeLinksTheClaimAndThePoolThatMadeIt() {
    lists["/apis/karpenter.sh/v1/nodeclaims"] = items("autoscalers/nodeclaims")
    fun links(node: String): List<Ref> = runBlocking { withTimeout(10_000) { IntegrationModules.links(PageObject("", "Node", null, "n") { Json.parseToJsonElement(node).jsonObject }, kube, versions) } }.map { it.second }
    val name = "ip-10-0-2-17.eu-west-1.compute.internal"
    assertEquals(
      listOf(Ref("NodeClaim", null, "default-k9w4m", "karpenter.sh"), Ref("NodePool", null, "default", "karpenter.sh")),
      links("""{"metadata":{"name":"$name","labels":{"karpenter.sh/nodepool":"default"}}}"""),
    )
    asked.clear()
    assertEquals(emptyList<Ref>(), links("""{"metadata":{"name":"$name","labels":{}}}"""))
    assertTrue("a node of no pool asks nothing", asked.isEmpty())
  }

  private fun document(path: String): JsonObject = Json.parseToJsonElement(javaClass.getResource("/$path.json")!!.readText()).jsonObject

  @Test
  fun aVpaReadsThePodsOfItsTargetAndTheAutoscalers() {
    val vpa = document("vpa/vpa-api")
    lists["/api/v1/namespaces/vpa-lab/pods"] = items("vpa/pods")
    lists["/apis/autoscaling/v2/namespaces/vpa-lab/horizontalpodautoscalers"] = items("vpa/hpas")
    assertEquals("Fights an autoscaler", page(Vpas.GROUP, Vpas.KIND, vpa)!!.headline?.en())
    lists.clear()
    assertNotNull("without what it cannot list", page(Vpas.GROUP, Vpas.KIND, vpa))
  }

  @Test
  fun aVpaSaysThatItsPodsAreRefused() {
    forbidden += "/api/v1/namespaces/vpa-lab/pods"
    val page = page(Vpas.GROUP, Vpas.KIND, document("vpa/vpa-api"))!!
    assertEquals(FailureKind.FORBIDDEN, page.podsRefused?.kind)
  }

  @Test
  fun aWorkloadListsTheVpaThatSizesIt() {
    lists["/apis/autoscaling.k8s.io/v1/namespaces/vpa-lab/verticalpodautoscalers"] = listOf(document("vpa/vpa-api"))
    fun guards(kind: String, name: String) =
      runBlocking { withTimeout(10_000) { IntegrationModules.guards(PageObject("apps", kind, "vpa-lab", name) { error("the workload is not waited for") }, kube, versions) } }.map { it.row(emptyList(), emptyList()) }
    assertEquals(listOf(Ref(Vpas.KIND, "vpa-lab", "api", Vpas.GROUP)), guards("Deployment", "api").map { it.target })
    assertTrue(guards("Deployment", "web").isEmpty())
    asked.clear()
    assertTrue(guards("Pod", "api").isEmpty())
    assertTrue("a pod is not asked for", asked.isEmpty())
  }

  @Test
  fun theStatusOfClusterAutoscalerLinksWhatRunsIt() {
    lists["/apis/apps/v1/namespaces/kube-system/deployments"] = listOf("coredns", "aws-cluster-autoscaler").map { Json.parseToJsonElement("""{"metadata":{"name":"$it"}}""").jsonObject }
    val page = page("", "ConfigMap", document("autoscalers/status-structured"))!!
    assertEquals(listOf(Ref("Deployment", "kube-system", "aws-cluster-autoscaler")), page.links.map { it.second })
    asked.clear()
    assertNull(page("", "ConfigMap", Json.parseToJsonElement("""{"metadata":{"name":"settings","namespace":"kube-system"}}""").jsonObject))
    assertTrue("any other ConfigMap asks nothing", asked.isEmpty())
  }

  @Test
  fun aMonitorListsWhatItSelects() {
    lists["/api/v1/namespaces/mon-demo/services"] = items("monitoring/services")
    val page = page(Monitoring.PROMETHEUS, "ServiceMonitor", document("monitoring/servicemonitor-web"))!!.en()
    assertEquals(listOf("cart", "shop"), page.sections.single { it.title == "Services it selects" }.entries.map { it.title }.sorted())
  }

  @Test
  fun aPrometheusListsThePodsThatRunIt() {
    val prometheus = document("monitoring/prometheus-main")
    val pods = "/api/v1/namespaces/${prometheus.meta("namespace")}/pods"
    lists[pods] = items("monitoring/pods").take(1)
    assertEquals(1, page(Monitoring.PROMETHEUS, "Prometheus", prometheus)!!.pods?.size)
    forbidden += pods
    val refused = page(Monitoring.PROMETHEUS, "Prometheus", prometheus)!!
    assertNull(refused.pods)
    assertEquals(FailureKind.FORBIDDEN, refused.podsRefused?.kind)
  }

  @Test
  fun aServiceSaysWhatScrapesItWhereAnOperatorRuns() {
    lists["/apis/monitoring.coreos.com/v1/servicemonitors"] = listOf(document("monitoring/servicemonitor-web"))
    val shop = named("monitoring/services", "shop")
    fun about(found: List<Integration>) = runBlocking { withTimeout(10_000) { IntegrationModules.about(PageObject("", "Service", "mon-demo", "shop", found) { shop }, kube, versions) } }
    assertTrue(about(emptyList()).isEmpty())
    assertTrue("nothing is asked without an operator", asked.isEmpty())
    val list = about(listOf(Integration(IntegrationKind.PROMETHEUS_OPERATOR, raw("")))).single()
    assertEquals("Scraped by", list.title.en())
    assertEquals(listOf(Ref("ServiceMonitor", "mon-demo", "web", Monitoring.PROMETHEUS)), list.entries.map { it.target })
  }

  @Test
  fun aDatabaseListsItsBackups() {
    val base = "/apis/postgresql.cnpg.io/v1/namespaces/media"
    fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
    val cluster = obj("""{"metadata":{"name":"pg","namespace":"media"},"spec":{"instances":1},"status":{"currentPrimary":"pg-1","readyInstances":1}}""")
    lists["$base/backups"] = listOf(obj("""{"metadata":{"name":"pg-20261224","namespace":"media"},"status":{"phase":"completed","stoppedAt":"2026-12-24T02:00:00Z"}}"""))
    forbidden += "$base/scheduledbackups"
    val page = page("postgresql.cnpg.io", "Cluster", cluster)
    assertEquals(listOf(Ref("Backup", "media", "pg-20261224", "postgresql.cnpg.io")), opened(page))
    assertTrue("only its own backups are asked for", asked.any { it.endsWith("$base/backups?labelSelector=cnpg.io/cluster=pg") })
  }

  @Test
  fun anObjectNoModuleKnowsHasNoPageAndAsksNothing() {
    val obj = Json.parseToJsonElement("""{"metadata":{"name":"x","namespace":"a"},"spec":{}}""").jsonObject
    assertNull(page("example.com", "Backup", obj))
    assertNotNull(page("postgresql.cnpg.io", "Backup", obj))
    assertTrue(asked.isEmpty())
  }
}
