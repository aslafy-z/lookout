package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

/** The claims that fill a quota on storage, or on how many claims there may be. */
class QuotaReadsTest {
  private val json = Json { ignoreUnknownKeys = true }
  private val server = FakeServer()
  private val asked = mutableListOf<String>()

  private fun claim(name: String, size: String, more: String = "", annotations: String = "", owners: String = "") =
    """{"metadata":{"name":"$name","namespace":"shop","annotations":{$annotations},"ownerReferences":[$owners]},"spec":{"resources":{"requests":{"storage":"$size"}}$more}}"""

  private fun pod(name: String, vararg claims: String, phase: String = "Running"): KubePod =
    json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"$name","namespace":"shop"},"spec":{"containers":[{"name":"main"}],
      "volumes":[${claims.joinToString(",") { """{"name":"$it","persistentVolumeClaim":{"claimName":"$it"}}""" }}]},"status":{"phase":"$phase"}}""",
    )

  /** Who fills the cap on [resource] at [hard], as (kind, name, pods, amount), with [claims] in the namespace; null claims may not be listed. */
  private suspend fun filled(resource: String, hard: String, claims: List<String>?, pods: List<KubePod>?, spec: String = ""): List<List<Any?>> {
    asked.clear()
    server.dispatcher = { r ->
      asked += r.url.encodedPath
      if (claims == null) MockResponse(code = 403, body = """{"message":"no"}""") else MockResponse(body = """{"items":[${claims.joinToString(",")}]}""")
    }
    val quota = """{"metadata":{"name":"disks"},"spec":{"hard":{"$resource":"$hard"}$spec},"status":{"hard":{"$resource":"$hard"},"used":{"$resource":"1"}}}"""
    val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    return QuotaReads.uses(client, "shop", listOf(Json.parseToJsonElement(quota).jsonObject), pods).single().shares.map { listOf(it.workload.kind, it.workload.name, it.pods, it.amount) }
  }

  private fun of(name: String, pods: Int?, amount: String) = listOf("PersistentVolumeClaim", name, pods, amount)

  @Test
  fun theClaimsThatTakeTheMostStorageLeadWithHowManyPodsUseEach() = runTest {
    val claims = listOf(claim("logs", "512Mi"), claim("old", "40Gi"), claim("data", "50Gi"), claim("a", "3Gi"), claim("b", "2Gi"), claim("tiny", "1Mi"))
    val pods = listOf(pod("web-0", "data", "logs"), pod("web-1", "data"), pod("import", "old", phase = "Succeeded"))
    assertEquals(listOf(of("data", 2, "50Gi"), of("old", 0, "40Gi"), of("a", 0, "3Gi"), of("b", 0, "2Gi"), of("logs", 1, "0.5Gi")), filled("requests.storage", "100Gi", claims, pods))
    assertEquals(listOf("/api/v1/namespaces/shop/persistentvolumeclaims"), asked)
  }

  @Test
  fun aCapOnAClassCountsTheClaimsOfThatClass() = runTest {
    val claims =
      listOf(
        claim("fast", "10Gi", ""","storageClassName":"ssd""""),
        claim("slow", "20Gi", ""","storageClassName":"disk""""),
        claim("early", "5Gi", annotations = """"volume.beta.kubernetes.io/storage-class":"ssd""""),
      )
    assertEquals(listOf(of("fast", 0, "10Gi"), of("early", 0, "5Gi")), filled("ssd.storageclass.storage.k8s.io/requests.storage", "20Gi", claims, emptyList()))
  }

  @Test
  fun aCapOnHowManyClaimsNamesThoseNoPodUses() = runTest {
    val claims = listOf(claim("data", "50Gi"), claim("old", "4Gi"), claim("older", "8Gi"))
    val expected = listOf(of("older", 0, "8Gi"), of("old", 0, "4Gi"))
    for (cap in listOf("persistentvolumeclaims", "count/persistentvolumeclaims")) assertEquals(cap, expected, filled(cap, "3", claims, listOf(pod("web-0", "data"))))
    assertEquals("which ones no pod uses is not known", emptyList<Any>(), filled("persistentvolumeclaims", "3", claims, null))
  }

  @Test
  fun aClaimMadeForItsPodIsUsedByIt() = runTest {
    val claims = listOf(claim("job-1-scratch", "10Gi", owners = """{"kind":"Pod","name":"job-1"}"""))
    assertEquals(listOf(of("job-1-scratch", 1, "10Gi")), filled("requests.storage", "20Gi", claims, listOf(pod("job-1"))))
  }

  @Test
  fun whatIsNotKnownIsNotTold() = runTest {
    val claims = listOf(claim("data", "50Gi"))
    assertEquals("without the pods, how many use it", listOf(of("data", null, "50Gi")), filled("requests.storage", "100Gi", claims, null))
    assertEquals("claims that may not be listed", emptyList<Any>(), filled("requests.storage", "100Gi", null, emptyList()))
    assertEquals("a quota with scopes counts some alone", emptyList<Any>(), filled("requests.storage", "100Gi", claims, emptyList(), ""","scopes":["BestEffort"]"""))
  }

  @Test
  fun theClaimsAreReadOnlyForAQuotaThatCapsThem() = runTest {
    assertEquals(listOf(listOf("Pod", "web-0", 1, "1")), filled("pods", "4", listOf(claim("data", "50Gi")), listOf(pod("web-0", "data"))))
    assertEquals(emptyList<String>(), asked)
  }
}
