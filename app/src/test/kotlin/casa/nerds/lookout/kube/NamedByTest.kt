package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The workloads that name a claim, a ConfigMap or a Secret no pod uses now. */
class NamedByTest {
  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  private val claim = """{"volumes":[{"name":"data","persistentVolumeClaim":{"claimName":"data"}}]}"""

  private fun workload(name: String, pod: String, replicas: Int? = null) =
    json("""{"metadata":{"name":"$name","namespace":"shop"},"spec":{${replicas?.let { "\"replicas\":$it," }.orEmpty()}"template":{"spec":$pod}}}""")

  private fun cron(name: String, pod: String, suspend: Boolean) = json("""{"metadata":{"name":"$name","namespace":"shop"},"spec":{"suspend":$suspend,"jobTemplate":{"spec":{"template":{"spec":$pod}}}}}""")

  private fun said(found: NamedBy.Found) = found.workloads.map { "${it.title}: ${it.detail?.en()}" }

  @Test
  fun eachWorkloadSaysWhyItHasNoPodNow() {
    val found =
      NamedBy.of(
        listOf(
          "Deployment" to workload("web", claim, replicas = 0),
          "Deployment" to workload("api", claim),
          "Deployment" to workload("other", """{"volumes":[{"name":"data","persistentVolumeClaim":{"claimName":"data-2"}}]}"""),
          "CronJob" to cron("dump", claim, suspend = false),
          "CronJob" to cron("old", claim, suspend = true),
        ),
        Ref("PersistentVolumeClaim", "shop", "data"),
      )
    assertEquals(listOf("api: Deployment · no pod now", "dump: CronJob · between two runs", "old: CronJob · suspended", "web: Deployment · 0 replicas"), said(found))
    assertEquals(Ref("CronJob", "shop", "dump"), found.workloads[1].target)
    assertFalse(found.nobody)
  }

  @Test
  fun aSetNamesTheClaimsItMadeForItsReplicas() {
    val set = json("""{"metadata":{"name":"db","namespace":"shop"},"spec":{"replicas":0,"volumeClaimTemplates":[{"metadata":{"name":"data"}}],"template":{"spec":{}}}}""")
    fun of(name: String) = said(NamedBy.of(listOf("StatefulSet" to set), Ref("PersistentVolumeClaim", "shop", name)))
    assertEquals(listOf("db: StatefulSet · 0 replicas"), of("data-db-0"))
    assertEquals(emptyList<String>(), of("data-db-old"))
    assertEquals(emptyList<String>(), of("data-dbs-0"))
  }

  @Test
  fun aWorkloadThatRunsWithoutItSaysHowManyPodsItHas() {
    fun set(status: String) = json("""{"metadata":{"name":"db","namespace":"shop"},"spec":{"replicas":2,"volumeClaimTemplates":[{"metadata":{"name":"data"}}],"template":{"spec":{}}},"status":$status}""")
    fun of(status: String) = said(NamedBy.of(listOf("StatefulSet" to set(status)), Ref("PersistentVolumeClaim", "shop", "data-db-2"))).single()
    assertEquals("db: StatefulSet · 2 replicas, none uses it", of("""{"replicas":2}"""))
    assertEquals("db: StatefulSet · 1 replica, not using it", of("""{"replicas":1}"""))
    assertEquals("db: StatefulSet · no pod now", of("""{"replicas":0}"""))
    val agent = json("""{"metadata":{"name":"agent","namespace":"shop"},"spec":{"template":{"spec":$claim}},"status":{"currentNumberScheduled":3}}""")
    assertEquals(listOf("agent: DaemonSet · 3 replicas, none uses it"), said(NamedBy.of(listOf("DaemonSet" to agent), Ref("PersistentVolumeClaim", "shop", "data"))))
  }

  @Test
  fun noneIsSaidOnlyWhenEachKindWasRead() {
    val server = FakeServer()
    val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val ref = Ref("Secret", "shop", "token")
    var refused: String? = null
    server.dispatcher = { request -> if (request.url.pathSegments.last() == refused) MockResponse(code = 403, body = """{"kind":"Status","code":403}""") else MockResponse(body = """{"items":[]}""") }
    assertTrue(runBlocking { NamedBy.read(client, ref) }.nobody)
    refused = "cronjobs"
    val part = runBlocking { NamedBy.read(client, ref) }
    assertEquals(NamedBy.Found(emptyList(), all = false), part)
    assertFalse(part.nobody)
  }

  @Test
  fun thePageOfAClaimListsThemWhenNoPodMountsIt() {
    val obj = json("""{"metadata":{"name":"data","namespace":"shop"},"spec":{},"status":{"phase":"Bound"}}""")
    val named = NamedBy.of(listOf("Deployment" to workload("web", claim, replicas = 0)), Ref("PersistentVolumeClaim", "shop", "data"))
    assertEquals("Named by" to listOf("web"), KindPages.pvc(obj, emptyList(), named).let { it.listTitle?.en() to it.entries.map { e -> e.title } })
    assertEquals(null, KindPages.pvc(obj, emptyList(), named).empty)
    assertEquals("No Deployment, StatefulSet, DaemonSet or CronJob names it. A custom resource may.", KindPages.pvc(obj, emptyList(), NamedBy.Found(emptyList(), all = true)).empty?.en())
    assertEquals(null, KindPages.pvc(obj, emptyList(), NamedBy.Found(emptyList(), all = false)).empty)
    // The volume of a database that is hibernated: its owner is on the page.
    val owned = json("""{"metadata":{"name":"pg-1","namespace":"shop","ownerReferences":[{"apiVersion":"postgresql.cnpg.io/v1","kind":"Cluster","name":"pg","controller":true}]},"spec":{},"status":{"phase":"Bound"}}""")
    assertEquals(null, KindPages.pvc(owned, emptyList(), NamedBy.Found(emptyList(), all = true)).empty)
  }

  @Test
  fun aConfigMapNoPodReadsListsThemInstead() {
    val list = Readers.list(json("""{"metadata":{"name":"web","namespace":"shop"},"data":{"a":"1"}}"""), "ConfigMap", emptyList())!!
    val named = NamedBy.of(listOf("Deployment" to workload("web", """{"containers":[{"envFrom":[{"configMapRef":{"name":"web"}}]}]}""", replicas = 0)), Ref("ConfigMap", "shop", "web"))
    assertEquals("Named by" to listOf("web"), Readers.unread(list, named).let { it.title.en() to it.entries.map { e -> e.title } })
    assertEquals("No pod reads it now, and no Deployment, StatefulSet, DaemonSet or CronJob names it. A custom resource may.", Readers.unread(list, NamedBy.Found(emptyList(), all = true)).empty?.en())
    assertEquals("No pod reads it now", Readers.unread(list, NamedBy.Found(emptyList(), all = false)).empty?.en())
  }
}
