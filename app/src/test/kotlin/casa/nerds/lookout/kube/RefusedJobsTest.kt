package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A Job whose pods the API server refuses: it has none to blame, and its conditions say nothing. */
class RefusedJobsTest {
  private val now = Instant.parse("2026-12-24T10:00:00Z")
  private val quota = "exceeded quota: pods, requested: pods=1, used: pods=2, limited: pods=2"

  private fun job(name: String, cronJob: String? = null, complete: Boolean = false, suspended: Boolean = false) =
    JobRun("shop", name, cronJob, Instant.parse("2026-12-24T09:00:00Z"), complete, failed = false, suspended = suspended)

  private fun warning(job: String, first: String = "2026-12-24T09:40:00Z", reason: String = "FailedCreate") =
    KubeEvent(
      ObjectMeta(name = "$job.$first", uid = "$job.$first"),
      ObjectReference(kind = "Job", name = job, namespace = "shop", apiVersion = "batch/v1"),
      reason = reason,
      message = "Error creating: pods \"$job-x7k2p\" is forbidden: $quota",
      type = "Warning",
      firstTimestamp = first,
      lastTimestamp = "2026-12-24T09:59:00Z",
    )

  private fun pod(job: String, phase: String) = KubePod(PodMeta(name = "$job-abcde", namespace = "shop", ownerReferences = listOf(OwnerReference(kind = "Job", name = job, controller = true))), status = PodStatus(phase = phase))

  private fun items(jobs: List<JobRun>, events: List<KubeEvent>, pods: List<KubePod> = emptyList()) =
    JobHistory.of(jobs).let { Attention.items(pods, emptyList(), now, cronJobs = it.cronJobs, replicas = it.counts, workloadWarnings = EventFold.lastWorkloadWarnings(events)) }

  private fun told(name: String, since: String = "2026-12-24T09:40:00Z") = AttentionItem.ShortWorkload(WorkloadRef("Job", "shop", name), 0, 1, quota, since)

  @Test
  fun aJobWhosePodsAreRefusedIsListedWithTheReason() {
    assertEquals(listOf(told("migrate")), items(listOf(job("migrate")), listOf(warning("migrate"))))
    // The pod of a first completion is over, the next one is refused.
    assertEquals(listOf(told("migrate")), items(listOf(job("migrate")), listOf(warning("migrate")), listOf(pod("migrate", "Succeeded"))))
  }

  @Test
  fun aJobThatRunsEndedOrIsSuspendedIsNot() {
    val refused = listOf(warning("migrate"))
    assertEquals(emptyList<AttentionItem>(), items(listOf(job("migrate")), refused, listOf(pod("migrate", "Running"))))
    assertEquals(emptyList<AttentionItem>(), items(listOf(job("migrate", complete = true)), refused))
    assertEquals(emptyList<AttentionItem>(), items(listOf(job("migrate", suspended = true)), refused))
    // Its controller tries again: a few minutes are no trouble, and another warning says nothing of its pods.
    assertEquals(emptyList<AttentionItem>(), items(listOf(job("migrate")), listOf(warning("migrate", first = "2026-12-24T09:57:00Z"))))
    assertEquals(emptyList<AttentionItem>(), items(listOf(job("migrate")), listOf(warning("migrate", reason = "FailedDelete"))))
  }

  @Test
  fun theRunsOfOneCronJobAreOneItemTheOldest() {
    val jobs = listOf(job("backup-2", "backup"), job("backup-1", "backup"), job("migrate"))
    val events = listOf(warning("backup-2", "2026-12-24T09:50:00Z"), warning("backup-1", "2026-12-24T09:30:00Z"), warning("migrate"))
    assertEquals(listOf(told("backup-1", "2026-12-24T09:30:00Z"), told("migrate")), items(jobs, events))
  }

  @Test
  fun theListOfJobsTellsASuspendedOne() {
    val table = """{"columnDefinitions":[{"name":"Name"},{"name":"Status"},{"name":"Completions"}],"rows":[
      {"cells":["a","Suspended","0/1"],"object":{"metadata":{"name":"a","namespace":"shop"}}},
      {"cells":["b","Running","0/1"],"object":{"metadata":{"name":"b","namespace":"shop"}}},
      {"cells":["c","Complete","1/1"],"object":{"metadata":{"name":"c","namespace":"shop"}}}]}"""
    assertEquals(listOf("b"), JobHistory.of(Jobs.parse(table)).running.map { it.name })
  }

  @Test
  fun thePageOfTheJobSaysTheReason() {
    fun json(spec: String, status: String) = KubeClient.json.parseToJsonElement("""{"metadata":{"namespace":"shop","name":"migrate"},"spec":$spec,"status":$status}""") as JsonObject
    val state = ObjectStates.lasting(emptyList(), Jobs.count(json("{}", "{}")), listOf(warning("migrate")), now)
    assertEquals(quota to PageHealth.FAIL, state?.problem?.en() to state?.health)
    assertNull(Jobs.count(json("""{"suspend":true}""", "{}")))
    assertNull(Jobs.count(json("{}", """{"conditions":[{"type":"Complete","status":"True"}]}""")))
  }
}
