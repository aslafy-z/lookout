package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.WorkloadRef
import java.time.Instant
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ForwardReadsTest {
  private val server = MockWebServer()
  private val answers = mutableMapOf<String, String>()

  @Before
  fun start() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = answers[request.target]?.let { MockResponse(body = it) } ?: MockResponse(code = 404, body = "{}")
      }
    server.start()
  }

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { emptyList() }

  private fun pods(vararg ready: Pair<String, Boolean>, of: String = "web") =
    ready.joinToString(",", """{"items":[""", "]}") { (name, ok) ->
      """{"metadata":{"name":"$name","namespace":"media","labels":{"pod-template-hash":"5d8"},"ownerReferences":[{"kind":"ReplicaSet","name":"$of-5d8","uid":"u1","controller":true}]},"spec":{"containers":[{"ports":[{"name":"web","containerPort":8080}]}]},"status":{"phase":"Running","conditions":[{"type":"Ready","status":"${if (ok) "True" else "False"}"}]}}"""
    }

  @Test
  fun theMembersOfAStatefulSetAndOfADaemonSetDoNotStandInForOneAnother() {
    fun pod(name: String, node: String, ready: Boolean = true, startedAt: String = "2026-12-04T13:00:00Z") =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"$name"},"spec":{"nodeName":"$node","containers":[{"name":"app"}]},"status":{"phase":"Running","startTime":"$startedAt",
          "conditions":[{"type":"Ready","status":"${if (ready) "True" else "False"}"}],"containerStatuses":[{"name":"app","state":{"running":{}}}]}}""",
      )
    val now = Instant.parse("2026-12-04T13:10:00Z")
    fun next(kind: String, node: String? = null, vararg pods: KubePod) = ForwardReads.next(pods.toList(), ForwardTarget("media", "db-0", 5432, workload = WorkloadRef(kind, "media", "db"), node = node), now)?.metadata?.name
    assertNull("db-0 restarts", next("StatefulSet", null, pod("db-1", "b"), pod("db-2", "c")))
    assertEquals("db-0", next("StatefulSet", null, pod("db-1", "b"), pod("db-0", "c")))
    assertEquals("db-xyz", next("DaemonSet", "b", pod("db-abc", "a"), pod("db-xyz", "b")))
    assertNull("no pod on its node", next("DaemonSet", "b", pod("db-abc", "a")))
    assertEquals("one of an app that is never ready", "db-9", next("Deployment", null, pod("db-9", "a", ready = false)))
    assertNull("one that starts", next("Deployment", null, pod("db-9", "a", ready = false, startedAt = "2026-12-04T13:09:30Z")))
    assertEquals("a ready one first", "db-9", next("Deployment", null, pod("db-8", "a", ready = false), pod("db-9", "a")))
  }

  @Test
  fun aServiceLeadsToItsFirstReadyPodAndThePortItHasThere() = runTest {
    answers["/api/v1/namespaces/media/services/web"] = """{"spec":{"selector":{"app":"web"},"ports":[{"port":80,"targetPort":"web"},{"port":9090}]}}"""
    answers["/api/v1/namespaces/media/pods?labelSelector=app%3Dweb"] = pods("web-1" to false, "web-3" to true, "web-2" to true)
    val target = ForwardTarget("media", "web-0", 8000, service = "web", servicePort = 80, scheme = "http")
    assertEquals(target.copy(pod = "web-2", port = 8080), ForwardReads.again(kube(), target))
    assertNull("the Service has that port no more", ForwardReads.again(kube(), target.copy(servicePort = 81)))
  }

  @Test
  fun aWorkloadLeadsToItsFirstReadyPodOnTheSamePort() = runTest {
    answers["/apis/apps/v1/namespaces/media/deployments/web"] = """{"spec":{"selector":{"matchLabels":{"app":"web"}}}}"""
    answers["/api/v1/namespaces/media/pods?labelSelector=app%3Dweb"] = pods("web-1" to false, "web-2" to true)
    val target = ForwardTarget("media", "web-0", 9000, workload = WorkloadRef("Deployment", "media", "web"))
    assertEquals(target.copy(pod = "web-2"), ForwardReads.again(kube(), target))
    answers["/api/v1/namespaces/media/pods?labelSelector=app%3Dweb"] = pods("web-1" to false)
    assertNull(ForwardReads.again(kube(), target))
    answers["/api/v1/namespaces/media/pods?labelSelector=app%3Dweb"] = pods("web-canary-1" to true, of = "web-canary")
    assertNull("the pod of another workload whose labels overlap", ForwardReads.again(kube(), target))
    assertNull("a pod asked by its name is that pod", ForwardReads.again(kube(), target.copy(workload = null)))
  }
}
