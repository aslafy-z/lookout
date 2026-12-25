package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The restart of several workloads at once: those that still run with what a ConfigMap or a Secret held before, or those of a namespace. */
class SeveralRestartTest {
  private val api = WorkloadRef("Deployment", "shop", "api")
  private val db = WorkloadRef("StatefulSet", "shop", "db")
  private val agent = WorkloadRef("DaemonSet", "shop", "agent")

  private fun row(kind: String, name: String, look: Boolean = true) = Entry(name, target = Ref(kind, "shop", name), look = look)

  private fun choices(r: SeveralRestart) = (r.parts.last() as WritePart.Several).choices

  @Test
  fun onlyWhatRunsWithTheOldValuesAndCanBeRestartedIsOffered() {
    val list = EntryList(Readers.KEY, raw("Read by"), listOf(row("Deployment", "api"), row("Job", "import"), row("Pod", "shell"), row("StatefulSet", "db"), row("Deployment", "front", look = false)))
    assertEquals(listOf(api, db), SeveralRestart.of("shop", "login", list)!!.workloads)
    assertNull(SeveralRestart.of("shop", "login", list.copy(entries = listOf(row("Deployment", "front", look = false), row("Job", "import")))))
  }

  @Test
  fun anyOfThemCanBeLeftOut() {
    val all = SeveralRestart("shop", "login", listOf(api, db))
    assertEquals(listOf("api" to true, "db" to true), choices(all).map { it.name to it.on })
    assertNull(all.asks)
    val one = choices(all)[1].toggled as SeveralRestart
    assertEquals(listOf(api), one.picked)
    val none = choices(one)[0].toggled as SeveralRestart
    assertEquals("Pick at least one", none.asks?.en())
    assertEquals("back in the order of the page", listOf(api, db), ((choices(choices(none)[1].toggled as SeveralRestart)[0]).toggled as SeveralRestart).picked)
    assertEquals(listOf("Deployment/db", "StatefulSet/db"), choices(SeveralRestart("shop", "login", listOf(WorkloadRef("Deployment", "shop", "db"), db))).map { it.name })
  }

  @Test
  fun aNamespaceOffersItsWorkloadsNonePicked() {
    fun held(kind: String, name: String, namespace: String = "shop", group: String? = null) = IndexedObject(kind, namespace, name, group = group)
    val objects = listOf(held("StatefulSet", "db"), held("Deployment", "api"), held("Service", "api"), held("Deployment", "api", "media"), held("StatefulSet", "queue", group = "apps.kruise.io"), held("DaemonSet", "agent"))
    val some = SeveralRestart.of("shop", objects, unread = listOf("Certificate"))!!
    assertEquals(listOf(agent, api, db), some.workloads)
    assertEquals("Pick at least one", some.asks?.en())
    assertEquals("few enough to tap each", 1, some.parts.size)
    assertNull("a kind not read yet would be missing without a word", SeveralRestart.of("shop", objects, unread = listOf("DaemonSet")))
    assertNull(SeveralRestart.of("empty", objects, unread = emptyList()))

    val more = SeveralRestart.of("shop", objects + held("Deployment", "front"), unread = emptyList())!!
    fun all(r: SeveralRestart) = (r.parts.first() as WritePart.Options).options.single()
    assertEquals(false, all(more).on)
    val every = all(more).toggled as SeveralRestart
    assertEquals(4, every.picked.size)
    assertEquals(true, all(every).on)
    assertEquals(emptyList<WorkloadRef>(), (all(every).toggled as SeveralRestart).picked)
  }

  @Test
  fun eachIsRestartedAsKubectlDoes() = runBlocking {
    val server = FakeServer()
    val writes = KubeWrites(server.url("").toString().trimEnd('/'), server.client)
    val specs = mutableMapOf("api" to """{"strategy":{"type":"Recreate"}}""", "db" to "{}", "agent" to """{"updateStrategy":{"type":"OnDelete"}}""")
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
    val restart = SeveralRestart("shop", "login", listOf(api, db, agent)).askedAt(Instant.parse("2026-12-25T06:00:00.123Z"))
    val sent = writes.apply(restart, dryRun = false)
    val paths = listOf("/apis/apps/v1/namespaces/shop/deployments/api", "/apis/apps/v1/namespaces/shop/statefulsets/db", "/apis/apps/v1/namespaces/shop/daemonsets/agent")
    assertEquals(paths, patched)
    assertEquals(paths, (sent.ahead + sent).map { it.path })
    assertEquals(setOf("""{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"2026-12-25T06:00:00Z"}}}}}"""), (sent.ahead + sent).map { it.body }.toSet())
    assertEquals(listOf("api: Its strategy is Recreate", "agent: Its update strategy is OnDelete"), sent.caution!!.en().lines().map { it.substringBefore(':') + ":" + it.substringAfter(':').substringBefore(':') })

    refuses = "db"
    val partly = assertThrows(PartlyDoneException::class.java) { runBlocking { writes.apply(restart, dryRun = false) } }
    assertEquals("db: statefulsets.apps \"db\" is forbidden. Restarted: api.", partly.txt.en())
    assertEquals("one that was restarted is not again", listOf(db, agent), (partly.left as SeveralRestart).picked)
    assertThrows("a check restarts none", KubeApiException::class.java) { runBlocking { writes.apply(restart, dryRun = true) } }

    specs["api"] = """{"paused":true}"""
    patched.clear()
    val paused = assertThrows(TxtException::class.java) { runBlocking { writes.apply(restart, dryRun = false) } }
    assertEquals("api is paused: no pod would be replaced until it is resumed. Leave it out, or resume it first", paused.txt.en())
    assertEquals(emptyList<String>(), patched)
  }
}
