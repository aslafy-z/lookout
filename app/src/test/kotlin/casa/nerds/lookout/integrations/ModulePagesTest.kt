package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.testing.FakeServer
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

  private val firstAsk = CompletableDeferred<Unit>()

  init {
    server.dispatcher = { request ->
      asked += URLDecoder.decode(request.target, "UTF-8")
      firstAsk.complete(Unit)
      lists[request.url.encodedPath]?.let { MockResponse(body = JsonObject(mapOf("items" to JsonArray(it))).toString()) } ?: MockResponse(code = 404, body = """{"kind":"Status","code":404}""")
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
    assertEquals(snapshots.map { it.meta("name") }.toSet(), opened(page("kopiur.home-operations.com", "SnapshotSchedule", schedule)).map { it.name }.toSet())
    assertEquals(listOf("$path?labelSelector=kopiur.home-operations.com/schedule=photos-hourly"), asked)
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

  @Test
  fun anObjectNoModuleKnowsHasNoPageAndAsksNothing() {
    val obj = Json.parseToJsonElement("""{"metadata":{"name":"x","namespace":"a"},"spec":{}}""").jsonObject
    assertNull(page("example.com", "Backup", obj))
    assertNotNull(page("postgresql.cnpg.io", "Backup", obj))
    assertTrue(asked.isEmpty())
  }
}
