package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class ImagePodsTest {

  private fun pod(name: String, kind: String? = null, owner: String = "", hash: Pair<String, String>? = null, status: String = "Running", restarts: Int = 0) =
    PodSummary("shop", name, "n1", status, 1, 1, restarts, meta = PodMeta(uid = "uid-$name", labels = listOfNotNull(hash).toMap(), ownerReferences = listOfNotNull(kind?.let { OwnerReference(it, owner, "uid-$owner", true) })))

  private fun web(name: String, hash: String) = pod(name, "ReplicaSet", "web-$hash", "pod-template-hash" to hash)

  private fun templates(vararg pods: PodSummary, listed: Boolean = true) = ImagePods.templates(pods.toList()) { listed }.map { alike -> alike.map { it.name } }

  @Test
  fun aWorkloadTellsTheImageOfItsPodsUnlessARolloutIsUnderWay() {
    val settled = arrayOf(web("web-a-1", "a"), web("web-a-2", "a"))
    assertEquals(emptyList<Any>(), templates(*settled))
    assertEquals(listOf(listOf("web-a-1", "web-a-2"), listOf("web-b-1")), templates(*settled, web("web-b-1", "b")))
    assertEquals("one the index does not have", listOf(listOf("web-a-1", "web-a-2")), templates(*settled, listed = false))
    val set = "controller-revision-hash"
    assertEquals(listOf(listOf("db-0"), listOf("db-1")), templates(pod("db-0", "StatefulSet", "db", set to "db-1"), pod("db-1", "StatefulSet", "db", set to "db-2")))
  }

  @Test
  fun thePodsNoWorkloadOfTheListsMadeAreReadThoseOfAMachineLast() {
    val apiserver = pod("kube-apiserver-n1", "Node", "n1")
    val rolled = arrayOf(pod("api-x-1", "ReplicaSet", "api-x"), pod("api-x-2", "ReplicaSet", "api-x"))
    assertEquals(
      listOf(listOf("pg-1"), listOf("pg-2"), listOf("alone"), listOf("api-x-1", "api-x-2"), listOf("kube-apiserver-n1")),
      templates(apiserver, pod("pg-1", "Cluster", "pg"), pod("pg-2", "Cluster", "pg"), pod("alone"), *rolled),
    )
    assertEquals("one that ended runs nothing", emptyList<Any>(), templates(pod("alone", status = "Completed")))
    val run = pod("dump-1-x", "Job", "dump-1")
    assertEquals("a Job is read with its kind", emptyList<Any>(), templates(run))
    assertEquals(setOf(WorkloadRef("Job", "shop", "dump-1")), ImagePods.jobs(listOf(run, pod("dump-0-x", "Job", "dump-0", status = "Completed"))))
  }

  @Test
  fun manyPodsAreReadAHundredAtATime() = runBlocking {
    val server = FakeServer()
    server.dispatcher = { MockResponse(body = """{"spec":{"containers":[{"name":"db","image":"db:17"}]}}""") }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val known = ConcurrentHashMap<String, List<String>>()
    val pods = (1..150).map { pod("pg-$it", "Cluster", "pg") }
    suspend fun read() = ImagePods.read(kube, pods, known) { true }.let { it.carriers.size to it.unread }
    assertEquals(100 to 50, read())
    assertEquals(150 to 0, read())
  }

  @Test
  fun aPodIsReadOnceUntilItRestarts() = runBlocking {
    val asked = CopyOnWriteArrayList<String>()
    val server = FakeServer()
    server.dispatcher = { request ->
      asked += request.url.encodedPath
      when (request.url.encodedPath) {
        "/api/v1/namespaces/shop/pods/pg-1" -> MockResponse(body = """{"metadata":{"name":"pg-1"},"spec":{"containers":[{"name":"db","image":"db:17"}],"initContainers":[{"name":"copy","image":"tool:1"}]}}""")
        "/apis/batch/v1/jobs" ->
          MockResponse(
            body =
              """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Images"}],"rows":[{"cells":["dump-1","dump:3"],"object":{"metadata":{"namespace":"shop","name":"dump-1"}}},{"cells":["dump-0","dump:3"],"object":{"metadata":{"namespace":"shop","name":"dump-0"}}}]}"""
          )
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound","message":"gone"}""")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val known = ConcurrentHashMap<String, List<String>>()
    suspend fun read(vararg pods: PodSummary) = ImagePods.read(kube, pods.toList(), known) { true }.carriers.map { it.obj.kind + " " + it.obj.name to it.values }
    val pg = pod("pg-1", "Cluster", "pg")
    assertEquals(listOf("Pod pg-1" to listOf("db:17", "tool:1"), "Job dump-1" to listOf("dump:3")), read(pg, pod("gone"), pod("dump-1-x", "Job", "dump-1")))
    asked.clear()
    assertEquals(listOf("Pod pg-1" to listOf("db:17", "tool:1")), read(pg))
    assertEquals(emptyList<String>(), asked)
    repeat(2) {
      asked.clear()
      val _ = read(pg, pod("gone"))
    }
    assertEquals("one that is gone is not asked again", emptyList<String>(), asked)
    val _ = read(pod("pg-1", "Cluster", "pg", restarts = 1))
    assertEquals(listOf("/api/v1/namespaces/shop/pods/pg-1"), asked)
  }
}
