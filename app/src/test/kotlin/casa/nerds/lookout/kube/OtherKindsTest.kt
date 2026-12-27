package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OtherKindsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")
  private val tunnel = ResourceType("Tunnel", "net.example.com", "v1", "tunnels", namespaced = true)

  private fun condition(type: String = "Ready", status: String = "False", reason: String = "Failed", since: String = "2026-12-24T09:00:00Z") =
    """{"type":"$type","status":"$status","reason":"$reason","message":"no route to the edge","lastTransitionTime":"$since"}"""

  private fun tunnel(vararg conditions: String, name: String = "web", meta: String = "", spec: String = "", status: String = "") =
    """{"metadata":{"name":"$name","namespace":"shop","creationTimestamp":"2026-12-20T09:00:00Z"$meta},"spec":{$spec},"status":{$status"conditions":[${conditions.joinToString()}]}}"""

  private fun told(obj: String) = OtherKinds.trouble(tunnel, KubeClient.json.parseToJsonElement(obj) as JsonObject, now)

  @Test
  fun anObjectNotReadyForAWhileIsTold() {
    assertEquals(AttentionItem.NotReadyObject("Tunnel", "net.example.com", "shop", "web", "2026-12-24T09:00:00Z", "no route to the edge"), told(tunnel(condition())))
    assertNotNull(told(tunnel(condition("Available"))))
    assertNotNull("one named after what is ready", told(tunnel(condition("ConnectorReady"))))
    assertNull("its controller has a moment", told(tunnel(condition(since = "2026-12-24T11:55:00Z"))))
    assertNull(told(tunnel(condition(status = "True"))))
    assertNull("not known yet", told(tunnel(condition(status = "Unknown"))))
    assertNull("Ready speaks for the others", told(tunnel(condition("Ready", "True"), condition("ConnectorReady"))))
    assertNull("nothing said", told(tunnel()))
  }

  @Test
  fun oneThatDoesNotSaySinceWhenIsJudgedByItsAge() {
    val told = told(tunnel("""{"type":"Ready","status":"False","reason":"NoEdge"}"""))
    assertEquals("NoEdge", told?.said)
    assertNull(told?.since)
  }

  @Test
  fun whatIsStoppedDoneOrMadeByAnotherIsNotTold() {
    assertNull(told(tunnel(condition(), meta = ""","ownerReferences":[{"kind":"Gateway","name":"edge"}]""")))
    assertNull(told(tunnel(condition(), meta = ""","deletionTimestamp":"2026-12-24T09:00:00Z"""")))
    assertNull(told(tunnel(condition(), spec = """"suspend":true""")))
    assertNull("a machine shut down", told(tunnel(condition(reason = "NotExists"), spec = """"runStrategy":"Halted"""")))
    assertNull(told(tunnel(condition(), spec = """"running":false""")))
    assertNull(told(tunnel(condition(), spec = """"replicas":0""")))
    assertNull("it waits for a person", told(tunnel(condition("Healthy"), condition("Paused", "True"))))
    assertNull("it serves", told(tunnel(condition("Healthy"), condition("Available", "True"))))
    assertNull(told(tunnel(condition(reason = "PodCompleted"))))
    assertNull("a run that failed stays so", told(tunnel(condition("Succeeded"))))
    assertNull("a controller at work", told(tunnel(condition(), condition("Reconciling", "True", "Progressing"))))
  }

  @Test
  fun aVirtualMachineIsToldOnlyWhenItShouldRun() {
    val gone = condition(reason = "VMINotExists")
    for (strategy in listOf("Manual", "RerunOnFailure", "Once")) assertNull(strategy, told(tunnel(gone, spec = """"runStrategy":"$strategy"""")))
    assertNotNull(told(tunnel(gone, spec = """"runStrategy":"Always"""")))
    assertNotNull(told(tunnel(gone, spec = """"running":true""")))
  }

  @Test
  fun aDiskNobodyUsesYetOrBeingFilledIsNotTold() {
    for (phase in listOf("WaitForFirstConsumer", "PendingPopulation")) assertNull(phase, told(tunnel(condition(reason = ""), status = """"phase":"$phase",""")))
    assertNull(told(tunnel(condition(reason = "TransferRunning"), status = """"phase":"ImportInProgress",""")))
    assertNotNull(told(tunnel(condition(reason = "TransferFailed"), status = """"phase":"ImportInProgress",""")))
  }

  @Test
  fun whatIsStoppedOrMatchesNothingIsNotTold() {
    assertNull(told(tunnel(condition(), spec = """"stopped":true""")))
    assertNull(told(tunnel(condition(), condition("Stopped", "True"))))
    assertNull("a policy that matches no node", told(tunnel(condition("Available"), condition("Ignored", "True"))))
    assertNotNull(told(tunnel(condition(), condition("Stopped"))))
  }

  private fun kind(group: String, kind: String, creates: Boolean = true, status: Boolean = true, categories: List<String> = emptyList()) =
    ApiKind(ResourceType(kind, group, "v1", kind.lowercase() + "s", namespaced = true), kind.lowercase(), emptyList(), creates = creates, status = status, categories = categories)

  @Test
  fun onlyTheKindsNobodyTellsOfAreRead() {
    val kinds =
      listOf(
        kind("net.example.com", "Tunnel"),
        kind("", "Pod"),
        kind("cdi.kubevirt.io", "DataSource"),
        kind("apps", "Deployment"),
        kind("snapshot.storage.k8s.io", "VolumeSnapshot"),
        kind("cert-manager.io", "Certificate"),
        kind("packages.example.com", "Offer", creates = false),
        kind("scans.example.com", "VulnerabilityReport", status = false),
        kind("db.example.com", "Database", categories = listOf("composite")),
        kind("cloud.example.com", "Bucket", categories = listOf("crossplane", "managed")),
      )
    assertEquals(listOf("Tunnel"), OtherKinds.of(ApiCatalog(kinds)).map { it.kind })
    assertEquals(OtherKinds.KINDS, OtherKinds.of(ApiCatalog(List(200) { kind("net.example.com", "Kind$it") })).size)
  }

  @Test
  fun aChangeOfOneAsksForThemAgain() {
    assertEquals(ClusterWatch.OTHER_KINDS, ClusterWatch.of("net.example.com/tunnels"))
    assertNull(ClusterWatch.of("cert-manager.io/certificates"))
    assertNull(ClusterWatch.of("apps/deployments"))
    assertNull(ClusterWatch.of("/configmaps"))
  }

  private class Answers(val server: FakeServer, val asked: MutableList<String>)

  /** A server that gives each list what [lists] has for its plural, a code or a body by page. */
  private fun server(lists: (plural: String, query: String?) -> Any): Answers {
    val asked = CopyOnWriteArrayList<String>()
    val server = FakeServer()
    server.dispatcher = { request ->
      val plural = request.url.encodedPath.substringAfterLast('/')
      asked += plural
      when (val answer = lists(plural, request.url.queryParameter("continue"))) {
        is Int -> MockResponse(code = answer, body = """{"kind":"Status","code":$answer}""")
        else -> MockResponse(body = answer.toString())
      }
    }
    return Answers(server, asked)
  }

  private fun catalog(vararg kinds: String) = ApiCatalog(kinds.map { kind("net.example.com", it) })

  private fun Answers.read(catalog: ApiCatalog, before: List<AttentionItem> = emptyList()) = runCatching {
    runBlocking { OtherKinds.read(KubeClient(server.url("").toString().trimEnd('/'), server.client), catalog, before, now) }
  }

  @Test
  fun everyPageOfAKindIsReadUnlessItHasTooMany() {
    val answers = server { plural, next ->
      when {
        plural == "leases" -> """{"metadata":{"continue":"more","remainingItemCount":5000},"items":[${tunnel(condition(), name = "one")}]}"""
        next == null -> """{"metadata":{"continue":"more","remainingItemCount":1},"items":[${tunnel(condition(), name = "b")}]}"""
        else -> """{"metadata":{},"items":[${tunnel(condition(), name = "a")}]}"""
      }
    }
    val catalog = catalog("Lease", "Tunnel")
    repeat(2) { assertEquals(listOf("a", "b"), answers.read(catalog).getOrThrow().map { it.name }) }
    assertEquals("left alone until the next catalog", 1, answers.asked.count { it == "leases" })
    assertEquals(4, answers.asked.count { it == "tunnels" })
  }

  @Test
  fun aKindThatSaysNothingOfItselfIsReadOnce() {
    val answers = server { plural, _ ->
      when (plural) {
        "reports" -> """{"metadata":{"continue":"more","remainingItemCount":300},"items":[${tunnel()}]}"""
        "secrets" -> 403
        else -> """{"items":[]}"""
      }
    }
    val catalog = catalog("Report", "Secret", "Tunnel")
    repeat(2) { assertEquals(emptyList<Any>(), answers.read(catalog).getOrThrow()) }
    assertEquals("one with no object yet may have some later", listOf("reports", "secrets", "tunnels", "tunnels"), answers.asked.sorted())
  }

  @Test
  fun aKindWhoseListFailsKeepsWhatItTold() {
    fun item(kind: String) = AttentionItem.NotReadyObject(kind, "net.example.com", "shop", "web")
    val answers = server { plural, _ -> if (plural == "tunnels") 500 else """{"items":[]}""" }
    assertEquals(listOf(item("Tunnel")), answers.read(catalog("Realm", "Tunnel"), before = listOf(item("Realm"), item("Tunnel"))).getOrThrow())
  }

  @Test
  fun aServerThatAnswersNoneIsAReadThatFailed() {
    assertEquals(503, (server { _, _ -> 503 }.read(catalog("Lease", "Realm")).exceptionOrNull() as? KubeApiException)?.code)
  }
}
