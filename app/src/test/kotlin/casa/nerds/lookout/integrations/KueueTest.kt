package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KueueTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private val samples = Json.parseToJsonElement(File("src/test/resources/kueue/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun condition(type: String, status: String, reason: String, message: String = "", since: String = "2026-12-24T22:12:00Z") =
    """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$since"}"""

  /** The Workload of the Job [job] in the queue night, made at 22:00. */
  private fun workload(job: String, vararg conditions: String, active: Boolean = true) =
    json(
      """{"metadata":{"namespace":"lab","name":"job-$job-1f2e3","creationTimestamp":"2026-12-24T22:00:00Z","ownerReferences":[{"apiVersion":"batch/v1","kind":"Job","name":"$job","controller":true}]},""" +
        """"spec":{"queueName":"night","active":$active},"status":{"conditions":[${conditions.joinToString()}]}}"""
    )

  private fun reserved(reason: String, message: String) = condition("QuotaReserved", "False", reason, message)

  private fun closed(kind: String, name: String, reason: String, message: String = "", since: String = "2026-12-24T22:00:00Z", spec: String = "", status: String = "False") =
    json("""{"kind":"$kind","metadata":{${if (kind == "LocalQueue") """"namespace":"lab",""" else ""}"name":"$name"},"spec":{$spec},"status":{"pendingWorkloads":3,"conditions":[${condition("Active", status, reason, message, since)}]}}""")

  private fun KindPage.rows() = rows.associate { (label, value) -> label.en() to value.en() }

  private fun KindPage.stats() = stats.map { it.value.en() to it.label.en() }

  private fun said(workload: JsonObject) = Kueue.standing(workload).let { Triple(it.said.en(), it.why?.en(), it.health) }

  @Test
  fun aWorkloadSaysWhereItIsAndWhy() {
    val short = "couldn't assign flavors to pod set main: insufficient unused quota for cpu in flavor spot, 2 more needed"
    val most = "couldn't assign flavors to pod set main: insufficient quota for cpu in flavor spot, previously considered podsets requests (0) + current podset request (300) > maximum capacity (100)"
    assertEquals(Triple("Waits in the queue", "insufficient unused quota for cpu in flavor spot, 2 more needed", PageHealth.PENDING), said(workload("a", reserved("Pending", short))))
    assertEquals(Triple("Waits in the queue", null, PageHealth.PENDING), said(workload("a")))
    val never = said(workload("a", reserved("Pending", most)))
    assertEquals(listOf("Never let in as it is", PageHealth.WARN), listOf(never.first, never.third))
    assertEquals("another flavor may free up", "Waits in the queue", said(workload("a", reserved("Pending", "$most, ${short.substringAfter(": ")}"))).first)
    assertEquals("Never let in as it is", said(workload("a", reserved("Misconfigured", "LocalQueue night doesn't exist"))).first)
    assertEquals(Triple("Taken out of the queue", "Exceeded the maximum number of retries", PageHealth.WARN), said(workload("a", condition("Evicted", "True", "Deactivated", "Exceeded the maximum number of retries."), active = false)))
    assertEquals(Triple("Failed", "Job has reached the specified backoff limit", PageHealth.FAIL), said(workload("a", condition("Finished", "True", "Failed", "Job has reached the specified backoff limit"))))
    assertEquals(Triple("Finished", null, null), said(workload("a", condition("Finished", "True", "Succeeded", "done"))))
  }

  @Test
  fun aWorkloadLetInSaysHowLongItWaited() {
    fun letIn(since: String, vararg more: String) = said(workload("a", condition("Admitted", "True", "Admitted", since = since), *more)).first
    assertEquals("Let in after 12 min", letIn("2026-12-24T22:12:00Z"))
    assertEquals("Let in at once", letIn("2026-12-24T22:00:02Z"))
    assertEquals("put back since", "Let in", letIn("2026-12-24T23:00:00Z", condition("Evicted", "False", "QuotaReserved")))
  }

  @Test
  fun aWorkloadTellsWhatItAsksFor() {
    val page = Kueue.workload(samples.getValue("Workload"))
    assertEquals("Has its quota, waits for a check", page.headline?.en())
    assertEquals("capacity: waits for machines", page.problem?.en())
    assertEquals(mapOf("Priority" to "urgent · 100", "Put back" to "2 × Preempted, 1 × PodsReadyTimeout"), page.rows())
    assertEquals(listOf("driver" to "1 pod · cpu 1 · on-demand", "workers" to "4 pods · cpu 8 · memory 16Gi · spot"), page.entries.map { it.title to it.detail?.en() })
    assertEquals(listOf(Ref("LocalQueue", "lab", "night", Kueue.GROUP), Ref("ClusterQueue", null, "batch", Kueue.GROUP)), page.links.map { it.second })
  }

  @Test
  fun aLocalQueueListsWhatWaitsFirst() {
    val inside =
      listOf(
        workload("done", condition("Finished", "True", "Succeeded")),
        workload("runs", condition("Admitted", "True", "Admitted")),
        workload("waits", reserved("WaitingForQuota", "2 more cpu needed")),
        json("""{"metadata":{"namespace":"lab","name":"other"},"spec":{"queueName":"day"}}"""),
      )
    val page = Kueue.localQueue(samples.getValue("LocalQueue"), Kueue.Read(inside))
    assertEquals(listOf("1" to "let in", "2" to "waiting"), page.stats())
    assertEquals(listOf(Triple("waits", "Waits in the queue · 2 more cpu needed", null), Triple("runs", "Let in after 12 min", true)), page.entries.map { Triple(it.title, it.detail?.en(), it.ok) })
    assertEquals(Ref("Job", "lab", "waits", "batch"), page.entries.first().target)
    assertNull(page.headline)
    val behind = Kueue.localQueue(closed("LocalQueue", "night", "ClusterQueueIsInactive", "Can't submit new workloads to clusterQueue"))
    assertEquals("Its ClusterQueue lets nothing in", behind.problem?.en())
  }

  @Test
  fun aClusterQueueTellsWhatIsLeftOfItsQuotas() {
    val locals = listOf(samples.getValue("LocalQueue"), json("""{"metadata":{"namespace":"lab","name":"day"},"spec":{"clusterQueue":"other"}}"""))
    val page = Kueue.clusterQueue(samples.getValue("ClusterQueue"), Kueue.Read(locals))
    assertEquals(listOf("2" to "let in", "3" to "waiting"), page.stats())
    assertEquals(mapOf("Namespaces" to "kueue=enabled", "Cohort" to "research", "Order" to "Strict: the first holds back those behind it"), page.rows())
    assertEquals(
      listOf("cpu" to "12.5 of 32 reserved · on-demand", "memory" to "48Gi of 64Gi reserved · on-demand", "cpu" to "110 of 100 reserved · 10 borrowed · spot", "memory" to "0 of 200Gi reserved · spot"),
      page.entries.map { it.title to it.detail?.en() },
    )
    assertEquals(listOf("night" to "lab · 2 waiting"), page.lists.single().entries.map { it.title to it.detail?.en() })
    val stopped = Kueue.clusterQueue(closed("ClusterQueue", "batch", "Stopped", "Can't admit new workloads: is stopped.", spec = """"stopPolicy":"HoldAndDrain""""))
    assertEquals("Stopped and emptied: nothing goes in", stopped.stopped?.en())
    assertNull("on purpose", stopped.health)
    assertEquals("None: it has no namespace selector", stopped.rows()["Namespaces"])
  }

  @Test
  fun aQueueThatLetsNothingInIsToldUnlessAPersonStoppedIt() {
    val flavor = "Can't admit new workloads: references missing ResourceFlavor(s): spot."
    val cluster =
      listOf(
        samples.getValue("ClusterQueue"),
        closed("ClusterQueue", "broken", "FlavorNotFound", flavor),
        closed("ClusterQueue", "new", "FlavorNotFound", flavor, since = "2026-12-24T23:58:00Z"),
        closed("ClusterQueue", "held", "Stopped", spec = """"stopPolicy":"Hold""""),
      )
    val local = listOf(closed("LocalQueue", "lost", "ClusterQueueDoesNotExist", "Can't submit new workloads to clusterQueue", spec = """"clusterQueue":"gone""""), closed("LocalQueue", "behind", "ClusterQueueIsInactive"))
    val items: List<AttentionItem.OfModule> = KueueModule.problems(KueueLists(cluster, local), now)
    assertEquals(
      listOf(Triple("broken", "references missing ResourceFlavor(s): spot", 3), Triple("lost", "There is no ClusterQueue gone", 3)),
      items.map { Triple(it.name, it.message.en(), it.holds) },
    )
    assertTrue(items.none { it.failing })
  }

  private val asked = CopyOnWriteArrayList<String>()
  private val served = mutableListOf<JsonObject>()
  private val server =
    FakeServer().apply {
      dispatcher = { request ->
        asked += "${request.url.encodedPath} ${request.url.queryParameter("labelSelector")}"
        MockResponse(body = JsonObject(mapOf("items" to JsonArray(served))).toString())
      }
    }

  private fun about(labels: String, vararg found: IntegrationKind): EntryList? {
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject("batch", "Job", "lab", "train", found.map { Integration(it, raw("")) }) { json("""{"metadata":{"namespace":"lab","name":"train","uid":"5d0c","labels":{$labels}}}""") }
    return runBlocking { withTimeout(10_000) { KueueModule.about(of, kube) { _, _ -> "v1beta2" } } }
  }

  @Test
  fun aJobSaysWhyItWaitsInItsQueue() {
    val label = """"kueue.x-k8s.io/queue-name":"night""""
    assertNull("Kueue is not in the cluster", about(label))
    assertNull("it asks for no queue", about("", IntegrationKind.KUEUE))
    assertTrue(asked.isEmpty())
    assertNull("no Workload yet", about(label, IntegrationKind.KUEUE))
    assertEquals(listOf("/apis/kueue.x-k8s.io/v1beta2/namespaces/lab/workloads kueue.x-k8s.io/job-uid=5d0c"), asked.toList())
    served += workload("train", reserved("ExceedsMaxQuota", "asks for 300 cpu, the queue has 100"))
    val entry = about(label, IntegrationKind.KUEUE)?.entries?.single()
    assertEquals(Triple("night", "Never let in as it is · asks for 300 cpu, the queue has 100", false), Triple(entry?.title, entry?.detail?.en(), entry?.ok))
    assertEquals(Ref("LocalQueue", "lab", "night", Kueue.GROUP), entry?.target)
    served.clear()
    served += workload("train", condition("Finished", "True", "Succeeded"))
    assertNull("its page says how it ended", about(label, IntegrationKind.KUEUE))
  }
}
