package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the check of a change says of the pods it makes when a quota of their namespace has no room for them. */
class QuotaRoomTest {
  private val server = FakeServer()
  private val asked = mutableListOf<String>()

  /** The namespace shop with [quotas], where a GET of a path that ends as a key of [objects] answers its value, and a change is taken as [changed]. */
  private suspend fun check(action: WriteAction, quotas: String, vararg objects: Pair<String, String>, changed: String = "{}", dryRun: Boolean = true): String? {
    asked.clear()
    server.dispatcher = { r ->
      val path = r.url.encodedPath
      asked += "${r.method} ${path.substringAfter("/shop/")}"
      when {
        path.endsWith("/namespaces/shop/resourcequotas") -> if (quotas == REFUSED) MockResponse(code = 403, body = """{"message":"no"}""") else MockResponse(body = """{"items":[$quotas]}""")
        path.endsWith("/namespaces/shop/limitranges") -> MockResponse(body = """{"items":[]}""")
        r.method == "GET" -> MockResponse(body = objects.first { path.endsWith(it.first) }.second)
        else -> MockResponse(body = changed)
      }
    }
    return KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(action, dryRun).caution?.en()
  }

  private fun quota(name: String, resource: String, used: String, hard: String, more: String = "") =
    """{"metadata":{"name":"$name"},"spec":{"hard":{"$resource":"$hard"}$more},"status":{"hard":{"$resource":"$hard"},"used":{"$resource":"$used"}}}"""

  private val full = quota("small", "pods", "10", "10")

  private fun pod(memory: String) = """{"containers":[{"name":"web","image":"nginx:1","resources":{"limits":{"memory":"$memory"}}}]}"""

  /** The Deployment web of [replicas], [running] of them made, whose pods may use [memory]. */
  private fun web(replicas: Int, running: Int = replicas, memory: String = "1Gi", strategy: String = "") =
    """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop","uid":"d-1","resourceVersion":"7"},
    "spec":{"replicas":$replicas,"template":{"spec":${pod(memory)}}$strategy},"status":{"replicas":$running}}"""

  private fun scale(from: Int, to: Int) = WriteAction.Scale("Deployment", "shop", "web", from, to)

  private fun live(replicas: Int) = "/web/scale" to """{"metadata":{"resourceVersion":"7"},"spec":{"replicas":$replicas}}"""

  private val restart = WriteAction.Restart("Deployment", "shop", "web")

  @Test
  fun aScalePastAQuotaSaysHowManyOfItsPodsHaveRoom() = runTest {
    val quotas = quota("many", "pods", "5", "20") + "," + quota("compute", "limits.memory", "14336Mi", "16Gi")
    assertEquals("Quota compute has room for 2 new pods of 3: limits.memory, 14Gi of 16Gi used.", check(scale(2, 5), quotas, live(2), "/web" to web(2)))
    assertEquals("Quota compute has room for 1 new pod of 3: limits.memory, 14Gi of 16Gi used.", check(scale(2, 5), quotas, live(2), "/web" to web(2, memory = "1500Mi")))
    assertEquals("Quota small has no room for a new pod: pods, 10 of 10 used.", check(scale(2, 3), full, live(2), "/web" to web(2)))
  }

  @Test
  fun thePodsAWorkloadIsStillShortOfNeedRoomToo() = runTest {
    // Three wanted and one made: at four, three more are asked for.
    assertEquals("Quota small has room for 2 new pods of 3: pods, 8 of 10 used.", check(scale(3, 4), quota("small", "pods", "8", "10"), live(3), "/web" to web(3, running = 1)))
  }

  @Test
  fun aScaleThatHasRoomOrThatNoQuotaTellsOfSaysNothing() = runTest {
    val web = "/web" to web(2)
    assertNull(check(scale(2, 4), quota("small", "pods", "8", "10"), live(2), web))
    assertNull("a cap on what these pods do not name", check(scale(2, 4), quota("cpu", "requests.cpu", "8", "8"), live(2), web))
    assertNull("a cap on what pods do not take", check(scale(2, 4), quota("disks", "requests.storage", "10Gi", "10Gi"), live(2), web))
    assertNull("which pods a quota with scopes counts is not known", check(scale(2, 4), quota("jobs", "pods", "1", "1", ""","scopes":["Terminating"]"""), live(2), web))
    assertNull(check(scale(2, 4), REFUSED, live(2), web))
  }

  @Test
  fun aScaleReadsOnlyWhatItNeeds() = runTest {
    val nothing = check(scale(2, 4), "", live(2))
    assertEquals("no quota, so the workload is not read: $nothing", listOf("GET deployments/web/scale", "PATCH deployments/web/scale", "GET resourcequotas"), asked)
    assertNull(check(scale(3, 2), full, live(3)))
    assertEquals("fewer pods need no room", listOf("GET deployments/web/scale", "PATCH deployments/web/scale"), asked)
    assertNull(check(scale(2, 4), full, live(2), dryRun = false))
    assertEquals("the change itself reads nothing more", listOf("GET deployments/web/scale", "PATCH deployments/web/scale"), asked)
  }

  @Test
  fun aRestartThatStartsAPodFirstSaysThatItWaitsForRoom() = runTest {
    assertEquals(
      "Quota small has no room for a new pod: pods, 10 of 10 used. This rollout starts a new pod before it stops an old one: it waits until there is room.",
      check(restart, full, "/web" to web(3)),
    )
    assertNull(check(restart, quota("small", "pods", "9", "10"), "/web" to web(3)))
  }

  @Test
  fun aRestartThatMayStopAPodFirstGoesOn() = runTest {
    // A quarter of four pods is one that may be missing; of three, none.
    assertNull(check(restart, full, "/web" to web(4)))
    assertNull(check(restart, full, "/web" to web(3, strategy = ""","strategy":{"type":"Recreate"}""")))
    assertNull(check(restart, full, "/web" to web(3, strategy = ""","strategy":{"type":"RollingUpdate","rollingUpdate":{"maxSurge":1,"maxUnavailable":1}}""")))
    assertNull(check(restart, full, "/web" to web(0)))
    assertEquals("none of them needs the quotas", listOf("GET deployments/web", "PATCH deployments/web"), asked)
  }

  @Test
  fun anEditThatRaisesWhatItsPodsUseIsCountedAsItLeavesThem() = runTest {
    val left = quota("compute", "limits.memory", "15Gi", "16Gi")
    val image = ObjectEdit.Image("web", "nginx:2")
    val edit = WriteAction.Edit("/apis/apps/v1/namespaces/shop/deployments/web", "shop", "web", ObjectEdits.mark(KubeClient.json.parseToJsonElement(web(3)).jsonObject, image), image)
    assertEquals(
      "Quota compute has no room for a new pod: limits.memory, 15Gi of 16Gi used. This rollout starts a new pod before it stops an old one: it waits until there is room.",
      check(edit, left, "/web" to web(3, memory = "1Gi"), changed = web(3, memory = "2Gi")),
    )
    assertNull(check(edit, left, "/web" to web(3, memory = "2Gi"), changed = web(3, memory = "1Gi")))
    assertEquals("Quota compute has room for 1 new pod of 2: limits.memory, 15Gi of 16Gi used.", check(edit, left, "/web" to web(3), changed = web(5)))
    assertNull(check(edit, full, "/web" to web(3), changed = web(3)))
    assertEquals("the same pods need no room", listOf("GET deployments/web", "PATCH deployments/web"), asked)
  }

  @Test
  fun aRollBackIsCountedByThePodsOfItsRevision() = runTest {
    val revision =
      """{"metadata":{"name":"web-1","namespace":"shop","annotations":{"deployment.kubernetes.io/revision":"1"},"ownerReferences":[{"uid":"d-1"}]},"spec":{"template":{"metadata":{},"spec":${pod("2Gi")}}}}"""
    val back = WriteAction.Rollback("shop", "web", "web-1", 2, emptyList(), 1, emptyList())
    assertEquals(
      "Quota compute has no room for a new pod: limits.memory, 15Gi of 16Gi used. This rollout starts a new pod before it stops an old one: it waits until there is room.",
      check(back, quota("compute", "limits.memory", "15Gi", "16Gi"), "/web-1" to revision, "/web" to web(2)),
    )
  }

  @Test
  fun aRunAskedForNowSaysThatItsPodHasNoRoom() = runTest {
    val backup = """{"metadata":{"name":"backup","namespace":"shop","uid":"c-1"},"spec":{"jobTemplate":{"spec":{"template":{"spec":${pod("1Gi")}}}}}}"""
    assertEquals("Quota small has no room for a new pod: pods, 10 of 10 used.", check(WriteAction.RunCronJob("shop", "backup", "backup-manual-1"), full, "/backup" to backup))
  }

  @Test
  fun aRunStartsNoMorePodsThanItHasToComplete() = runTest {
    suspend fun run(job: String) =
      check(WriteAction.RunCronJob("shop", "backup", "backup-manual-1"), quota("small", "pods", "8", "10"), "/backup" to """{"metadata":{"name":"backup","namespace":"shop","uid":"c-1"},"spec":{"jobTemplate":{"spec":{$job"template":{"spec":${pod("1Gi")}}}}}}""")
    assertNull("one pod to complete", run(""""parallelism":5,"completions":1,"""))
    assertEquals("Quota small has room for 2 new pods of 3: pods, 8 of 10 used.", run(""""parallelism":5,"completions":3,"""))
    assertEquals("Quota small has room for 2 new pods of 5: pods, 8 of 10 used.", run(""""parallelism":5,"""))
    assertNull("one at a time", run(""""completions":5,"""))
  }

  private companion object {
    /** Quotas that these credentials may not list. */
    const val REFUSED = "refused"
  }
}
