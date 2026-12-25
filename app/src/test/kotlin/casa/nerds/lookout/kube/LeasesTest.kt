package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LeasesTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun lease(holder: String?, renewed: String = "2026-12-24T11:59:57.123456Z", name: String = "shop-operator", namespace: String = "shop"): JsonObject =
    Json.parseToJsonElement(
        """{"metadata":{"name":"$name","namespace":"$namespace"},"spec":{${holder?.let { """"holderIdentity":"$it",""" }.orEmpty()}
          "leaseDurationSeconds":15,"acquireTime":"2026-12-22T12:00:00.000000Z","renewTime":"$renewed","leaseTransitions":3}}"""
      )
      .jsonObject

  private val leader = "shop-operator-6d5f7c9b8-x2x7k"

  @Test
  fun aLeaseRenewedSaysWhoHoldsItAndSinceWhen() {
    val read = Leases.page(lease("${leader}_0b7d5a52-3f7e-4d0a-9a55-6f2b1c0e4d11"), now)
    val page = read.en()
    assertEquals("Held", page.headline)
    assertNull(page.problem)
    assertNull(read.health)
    assertEquals(listOf("Held by" to leader, "Held since" to "2 d ago", "Renewed" to "2 s ago", "Lasts" to "15 s without a renewal", "Changed hands" to "3 times"), page.rows)
  }

  @Test
  fun aLeaseNobodyRenewsAnyMoreNeedsALook() {
    val read = Leases.page(lease(leader, renewed = "2026-12-24T11:48:00Z"), now)
    assertEquals("Not renewed", read.en().headline)
    assertEquals("Not renewed for 12 min: its holder is gone or cannot reach the API server.", read.en().problem)
    assertEquals(PageHealth.WARN, read.health)
    assertEquals("the clock of the device may be ahead by some seconds", "Held", Leases.page(lease(leader, renewed = "2026-12-24T11:59:10Z"), now).en().headline)
  }

  @Test
  fun aLeaseGivenUpIsHeldByNobody() {
    for (holder in listOf("", null)) {
      assertEquals("Held by nobody", Leases.page(lease(holder), now).en().headline)
      assertNull("its next holder may be on its way", Leases.page(lease(holder), now).health)
      assertEquals(PageHealth.WARN, Leases.page(lease(holder, renewed = "2026-12-24T11:48:00Z"), now).health)
    }
  }

  @Test
  fun theListOfLeasesNamesWhoHoldsEach() {
    assertEquals(leader, CustomKinds.instance(lease("${leader}_0b7d5a52-3f7e-4d0a-9a55-6f2b1c0e4d11")).state?.en())
    assertEquals("an identity of its own words stays whole", "worker_1", CustomKinds.instance(lease("worker_1")).state?.en())
    assertNull(CustomKinds.instance(lease(null)).state)
  }

  @Test
  fun theOnePodThatHoldsALeaseLeadsTheOthers() {
    val other = "shop-operator-6d5f7c9b8-9wqtz"
    val pods = listOf(other, leader)
    fun leads(vararg leases: JsonObject, of: List<String> = pods) = Leases.leader(leases.toList(), of, now)
    val run = "_0b7d5a52-3f7e-4d0a-9a55-6f2b1c0e4d11"
    assertEquals(leader, leads(lease(leader + run)))
    assertEquals("words of its own after the pod", leader, leads(lease("$leader-external-shop-controller")))
    assertEquals("two leases, one pod", leader, leads(lease(leader + run), lease(leader, name = "shop-webhook")))
    assertNull("each has its share", leads(lease(leader + run, name = "shard-0"), lease(other + run, name = "shard-1")))
    assertNull("not renewed", leads(lease(leader + run, renewed = "2026-12-24T11:48:00Z")))
    assertNull("held by something else", leads(lease("worker-1"), lease(null)))
    assertNull("a single pod leads nobody", leads(lease(leader + run), of = listOf(leader)))
    assertEquals("db-1 is not db-10", "db-10", leads(lease("db-10"), of = listOf("db-1", "db-10")))
  }

  /** The links of the page of [obj] on a cluster that has the pods [pods], and the pods asked for. */
  private suspend fun links(obj: JsonObject, vararg pods: String): Pair<List<Pair<String, Ref>>, List<String>> {
    val asked = mutableListOf<String>()
    val server = FakeServer()
    server.dispatcher = { request ->
      val pod = request.target.substringAfterLast('/')
      asked += pod
      if (pod in pods) MockResponse(body = """{"metadata":{"name":"$pod","namespace":"shop"}}""") else MockResponse(code = 404, body = """{"kind":"Status","message":"pods \"$pod\" not found"}""")
    }
    return Leases.read(KubeClient(server.url("").toString().trimEnd('/'), server.client), obj, now).en().links to asked
  }

  @Test
  fun thePageLeadsToThePodThatHoldsTheLease() = runTest {
    assertEquals(listOf("pod" to Ref("Pod", "shop", leader)) to listOf(leader), links(lease("${leader}_0b7d5a52-3f7e-4d0a-9a55-6f2b1c0e4d11"), leader))
    val scheduler = lease("cp-1_0b7d5a52-3f7e-4d0a-9a55-6f2b1c0e4d11", name = "kube-scheduler", namespace = "kube-system")
    assertEquals("a static pod carries the name of its node", listOf("pod" to Ref("Pod", "kube-system", "kube-scheduler-cp-1")), links(scheduler, "kube-scheduler-cp-1").first)
    assertEquals(emptyList<Pair<String, Ref>>(), links(lease(leader)).first)
    assertEquals("no pod has such a name", emptyList<String>(), links(lease("Shop operator/1")).second)
    assertEquals("a kubelet holds the lease of its node", emptyList<String>(), links(lease("worker-1", name = "worker-1", namespace = "kube-node-lease")).second)
  }
}
