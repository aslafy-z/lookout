package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class QuotaSharesTest {
  private val json = Json { ignoreUnknownKeys = true }

  /** A pod of the StatefulSet [of], with [containers] and [inits] as its spec writes them. */
  private fun pod(of: String, containers: String, inits: String = "", phase: String = "Running", pod: String = ""): KubePod =
    json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"$of-0","namespace":"media","ownerReferences":[{"kind":"StatefulSet","name":"$of","controller":true}]},
      "spec":{"containers":[$containers],"initContainers":[$inits]$pod},"status":{"phase":"$phase"}}""",
    )

  private fun asks(requests: String = "", limits: String = "", more: String = "") = """{"name":"main","resources":{"requests":{$requests},"limits":{$limits}}$more}"""

  private fun shares(resource: String, hard: String, vararg pods: KubePod) = QuotaShares.of(resource, hard, pods.toList()).map { Triple(it.workload.name, it.pods, it.amount) }

  @Test
  fun theFiveWorkloadsThatTakeTheMostOfACapLeadInItsUnit() {
    fun of(name: String, limit: String) = pod(name, asks(limits = """"memory":"$limit""""))
    assertEquals(
      listOf(Triple("index", 2, "6Gi"), Triple("video", 1, "4Gi"), Triple("photos", 1, "1.5Gi"), Triple("books", 1, "1Gi"), Triple("music", 1, "0.5Gi")),
      shares("limits.memory", "14Gi", of("music", "512Mi"), of("notes", "256Mi"), of("index", "3Gi"), of("video", "4Gi"), of("photos", "1536Mi"), of("index", "3Gi"), of("books", "1Gi"), of("tiny", "64Mi")),
    )
  }

  @Test
  fun aRequestIsCountedAsTheApiServerCountsIt() {
    // Two containers add up; an init step that asks for more than both is what the pod takes; a sidecar runs beside them.
    val two = pod("two", asks(""""cpu":"300m"""") + "," + asks(""""cpu":"200m""""))
    val init = pod("init", asks(""""cpu":"100m""""), inits = asks(""""cpu":"2""""))
    val sidecar = pod("sidecar", asks(""""cpu":"100m""""), inits = asks(""""cpu":"150m"""", more = ""","restartPolicy":"Always""""))
    val whole = pod("whole", asks(), pod = ""","resources":{"requests":{"cpu":"3"}},"overhead":{"cpu":"250m"}""")
    val expected = listOf(Triple("whole", 1, "3.25"), Triple("init", 1, "2"), Triple("two", 1, "0.5"), Triple("sidecar", 1, "0.25"))
    assertEquals(expected, shares("requests.cpu", "8", two, init, sidecar, whole))
    assertEquals("a cap named without requests is one of requests", expected, shares("cpu", "8", two, init, sidecar, whole))
    assertEquals("nothing caps them", emptyList<Any>(), shares("limits.cpu", "8", two, init, sidecar, whole))
  }

  @Test
  fun podsAreCountedAndOnesThatEndedTakeNothing() {
    val running = pod("web", asks(""""memory":"1Gi""""))
    val ended = pod("backup", asks(""""memory":"8Gi""""), phase = "Succeeded")
    assertEquals(listOf(Triple("web", 2, "2")), shares("pods", "4", running, running, ended))
    assertEquals(listOf(Triple("web", 1, "1Gi")), shares("requests.memory", "4Gi", running, ended))
    assertEquals(listOf(Triple("gpu", 1, "1")), shares("requests.nvidia.com/gpu", "2", running, pod("gpu", asks(""""nvidia.com/gpu":"1"""", """"nvidia.com/gpu":"1""""))))
  }

  @Test
  fun whatPodsDoNotTakeHasNoShare() {
    val web = pod("web", asks(""""memory":"1Gi","storage":"1Gi"""", """"memory":"1Gi""""))
    for (resource in listOf("requests.storage", "persistentvolumeclaims", "count/configmaps", "services", "fast.storageclass.storage.k8s.io/requests.storage")) {
      assertEquals(resource, emptyList<Any>(), shares(resource, "10", web))
    }
  }

  @Test
  fun aQuotaTellsWhoFillsItUnlessItCountsSomePodsAlone() {
    fun quota(spec: String) =
      Namespaces.quotas(listOf(Json.parseToJsonElement("""{"metadata":{"name":"q"},"spec":{"hard":{"pods":"4"}$spec},"status":{"hard":{"pods":"4"},"used":{"pods":"1"}}}""").jsonObject), listOf(pod("web", asks()))).single().shares.map { it.workload.name }
    assertEquals(listOf("web"), quota(""))
    // Which pods a scope takes in is the API server's to say: no name rather than a wrong one.
    assertEquals(emptyList<String>(), quota(""","scopes":["BestEffort"]"""))
    assertEquals(emptyList<String>(), quota(""","scopeSelector":{"matchExpressions":[{"scopeName":"PriorityClass","operator":"Exists"}]}"""))
  }
}
