package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The restart of the workloads that still run with what a ConfigMap or a Secret held before. */
class ReaderRestartTest {
  private val api = WorkloadRef("Deployment", "shop", "api")
  private val db = WorkloadRef("StatefulSet", "shop", "db")
  private val agent = WorkloadRef("DaemonSet", "shop", "agent")

  private fun row(kind: String, name: String, look: Boolean = true) = Entry(name, target = Ref(kind, "shop", name), look = look)

  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  /** A pod of the Deployment [app] whose container started before the change. */
  private fun pod(app: String, spec: String) =
    json(
      """{"metadata":{"name":"$app-5d9-1","namespace":"shop","labels":{"pod-template-hash":"5d9"},"ownerReferences":[{"kind":"ReplicaSet","name":"$app-5d9","controller":true}]},
         "spec":$spec,"status":{"phase":"Running","containerStatuses":[{"name":"app","ready":true,"state":{"running":{"startedAt":"2026-12-24T08:00:00Z"}}}]}}"""
    )

  private fun choices(r: ReaderRestart) = (r.parts.single() as WritePart.Several).choices

  @Test
  fun onlyWhatRunsWithTheOldValuesAndCanBeRestartedIsOffered() {
    val list = EntryList(Readers.KEY, raw("Read by"), listOf(row("Deployment", "api"), row("Job", "import"), row("Pod", "shell"), row("StatefulSet", "db"), row("Deployment", "front", look = false)))
    assertEquals(listOf(api, db), ReaderRestart.of("shop", "login", list)!!.readers)
    assertNull(ReaderRestart.of("shop", "login", list.copy(entries = listOf(row("Deployment", "front", look = false), row("Job", "import")))))
  }

  @Test
  fun whatGetsTheChangeByItselfIsNotOffered() {
    val config = json("""{"metadata":{"name":"web","namespace":"shop","managedFields":[{"manager":"kubectl-edit","time":"2026-12-24T10:00:00Z","fieldsV1":{"f:data":{"f:a":{}}}}]},"data":{"a":"1"}}""")
    val volumes = """"volumes":[{"name":"conf","configMap":{"name":"web"}}]"""
    fun mounted(more: String) = """{"containers":[{"name":"app","volumeMounts":[{"name":"conf","mountPath":"/etc/web"$more}]}],$volumes}"""
    val pods = listOf(pod("variable", """{"containers":[{"name":"app","envFrom":[{"configMapRef":{"name":"web"}}]}]}"""), pod("file", mounted(""","subPath":"web.conf"""")), pod("volume", mounted("")))
    val list = Readers.list(config, "ConfigMap", pods)!!
    assertEquals("the page names all three", setOf("file", "variable", "volume"), list.entries.map { it.title }.toSet())
    assertEquals(listOf("file", "variable"), ReaderRestart.of("shop", "web", list)!!.readers.map { it.name })
    assertNull(ReaderRestart.of("shop", "web", Readers.list(config, "ConfigMap", listOf(pod("volume", mounted(""))))!!))
  }

  @Test
  fun anyOfThemCanBeLeftOut() {
    val all = ReaderRestart("shop", "login", listOf(api, db))
    assertEquals(listOf("api" to true, "db" to true), choices(all).map { it.name to it.on })
    assertNull(all.asks)
    val one = choices(all)[1].toggled as ReaderRestart
    assertEquals(listOf(api), one.picked)
    val none = choices(one)[0].toggled as ReaderRestart
    assertEquals("Pick at least one", none.asks?.en())
    assertEquals("back in the order of the page", listOf(api, db), ((choices(choices(none)[1].toggled as ReaderRestart)[0]).toggled as ReaderRestart).picked)
    assertEquals(listOf("Deployment/db", "StatefulSet/db"), choices(ReaderRestart("shop", "login", listOf(WorkloadRef("Deployment", "shop", "db"), db))).map { it.name })
  }

  @Test
  fun eachIsRestartedAsKubectlDoes() = runBlocking {
    val server = FakeServer()
    val writes = KubeWrites(server.url("").toString().trimEnd('/'), server.client)
    val specs = mutableMapOf("api" to """{"replicas":3,"strategy":{"type":"Recreate"}}""", "db" to """{"replicas":2}""", "agent" to """{"updateStrategy":{"type":"OnDelete"}}""")
    var refuses: String? = null
    val patched = mutableListOf<String>()
    server.dispatcher = { r ->
      val name = r.url.encodedPath.substringAfterLast('/')
      when {
        r.method == "PATCH" && name == refuses -> MockResponse(code = 403, body = """{"kind":"Status","message":"statefulsets.apps \"db\" is forbidden"}""")
        r.method == "PATCH" -> MockResponse(body = "{}").also { patched += r.url.encodedPath }
        else -> MockResponse(body = """{"metadata":{"name":"$name"},"spec":${specs.getValue(name)}}""")
      }
    }
    val restart = ReaderRestart("shop", "login", listOf(api, db, agent)).askedAt(Instant.parse("2026-12-25T06:00:00.123Z"))
    val sent = writes.apply(restart, dryRun = false)
    val paths = listOf("/apis/apps/v1/namespaces/shop/deployments/api", "/apis/apps/v1/namespaces/shop/statefulsets/db", "/apis/apps/v1/namespaces/shop/daemonsets/agent")
    assertEquals(paths, patched)
    assertEquals(paths, (sent.ahead + sent).map { it.path })
    assertEquals(setOf("""{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"2026-12-25T06:00:00Z"}}}}}"""), (sent.ahead + sent).map { it.body }.toSet())
    assertEquals(
      listOf("api: Replaces 3 pods, all at once: nothing answers until one is ready", "db: Replaces 2 pods, 1 at a time", "agent: Replaces no pod: each is made again once you delete it"),
      sent.caution!!.en().lines(),
    )

    refuses = "db"
    val partly = assertThrows(PartlyDoneException::class.java) { runBlocking { writes.apply(restart, dryRun = false) } }
    assertEquals("db: statefulsets.apps \"db\" is forbidden. Restarted: api.", partly.txt.en())
    assertEquals("one that was restarted is not again", listOf(db, agent), (partly.left as ReaderRestart).picked)
    assertThrows("a check restarts none", KubeApiException::class.java) { runBlocking { writes.apply(restart, dryRun = true) } }

    specs["api"] = """{"paused":true}"""
    patched.clear()
    val paused = assertThrows(TxtException::class.java) { runBlocking { writes.apply(restart, dryRun = false) } }
    assertEquals("api is paused: no pod would be replaced until it is resumed. Leave it out, or resume it first", paused.txt.en())
    assertEquals(emptyList<String>(), patched)
  }
}
