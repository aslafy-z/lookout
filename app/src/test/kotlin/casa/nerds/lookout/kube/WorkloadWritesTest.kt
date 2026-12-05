package casa.nerds.lookout.kube

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkloadWritesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())

  private val cronJob =
    json(
      """{"metadata":{"name":"backup","namespace":"db","uid":"u-1"},"spec":{"schedule":"0 3 * * *","jobTemplate":{"metadata":{"labels":{"app":"backup"},"annotations":{"team":"data"}},"spec":{"template":{"spec":{"restartPolicy":"Never","containers":[{"name":"c","image":"pg:17"}]}}}}}}"""
    )

  @Test
  fun cordonSetsTheFieldAndUncordonRemovesIt() {
    assertEquals("""{"spec":{"unschedulable":true}}""", WorkloadWrites.cordon(true))
    assertEquals("""{"spec":{"unschedulable":null}}""", WorkloadWrites.cordon(false))
  }

  @Test
  fun aNodeOffersCordonOrUncordonByItsState() {
    assertEquals(listOf(WriteAction.Cordon("n1", cordon = true)), WorkloadWrites.actions("", "Node", json("""{"metadata":{"name":"n1"},"spec":{}}""")))
    assertEquals(listOf(WriteAction.Cordon("n1", cordon = false)), WorkloadWrites.actions("", "Node", json("""{"metadata":{"name":"n1"},"spec":{"unschedulable":true}}""")))
  }

  @Test
  fun aKindOfAnotherGroupWithTheSameNameGetsNothing() {
    assertEquals(emptyList<WriteAction>(), WorkloadWrites.actions("example.com", "Node", json("""{"metadata":{"name":"n1"}}""")))
    assertEquals(emptyList<WriteAction>(), WorkloadWrites.actions("example.com", "CronJob", cronJob))
  }

  @Test
  fun aCronJobOffersRunNowAndSuspendOrResume() {
    assertEquals(listOf(WriteAction.RunCronJob("db", "backup", ""), WriteAction.CronSuspend("db", "backup", suspend = true)), WorkloadWrites.actions("batch", "CronJob", cronJob))
    val suspended = json("""{"metadata":{"name":"backup","namespace":"db"},"spec":{"suspend":true}}""")
    assertEquals(WriteAction.CronSuspend("db", "backup", suspend = false), WorkloadWrites.actions("batch", "CronJob", suspended).last())
    assertEquals("""{"spec":{"suspend":true}}""", WorkloadWrites.cronSuspend(true))
    assertEquals("""{"spec":{"suspend":false}}""", WorkloadWrites.cronSuspend(false))
  }

  @Test
  fun aManualJobIsNamedAfterItsCronJobAndTheSecond() {
    assertEquals("backup-manual-1796472000", WorkloadWrites.jobName("backup", 1796472000))
  }

  @Test
  fun aLongCronJobNameIsCutSoTheJobNameFits() {
    val name = WorkloadWrites.jobName("a".repeat(70), 1796472000)
    assertEquals(63, name.length)
    assertEquals("a".repeat(45) + "-manual-1796472000", name)
    // A cut that lands on a separator leaves no doubled one.
    assertEquals("a".repeat(44) + "-manual-1796472000", WorkloadWrites.jobName("a".repeat(44) + "-" + "b".repeat(10), 1796472000))
  }

  @Test
  fun theJobIsTheCronJobsTemplateMarkedManualAndOwnedByIt() {
    assertEquals(
      """{"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"backup-manual-1","namespace":"db","annotations":{"cronjob.kubernetes.io/instantiate":"manual","team":"data"},"labels":{"app":"backup"},"ownerReferences":[{"apiVersion":"batch/v1","kind":"CronJob","name":"backup","uid":"u-1","controller":true,"blockOwnerDeletion":true}]},"spec":{"template":{"spec":{"restartPolicy":"Never","containers":[{"name":"c","image":"pg:17"}]}}}}""",
      WorkloadWrites.jobFromCronJob(cronJob, "backup-manual-1"),
    )
  }

  @Test
  fun cordonPatchesTheNode() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(WriteAction.Cordon("n1", cordon = true), dryRun = true)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/api/v1/nodes/n1?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"spec":{"unschedulable":true}}""", sent.body)
  }

  @Test
  fun suspendPatchesTheCronJob() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.CronSuspend("db", "backup", suspend = true), dryRun = false)
    val r = server.takeRequest()
    assertEquals("/apis/batch/v1/namespaces/db/cronjobs/backup?fieldManager=lookout", r.target)
    assertEquals("""{"spec":{"suspend":true}}""", r.body!!.utf8())
  }

  @Test
  fun runNowReadsTheCronJobThenCreatesTheJob() = runTest {
    server.enqueue(MockResponse(body = cronJob.toString()))
    server.enqueue(MockResponse(code = 201, body = "{}"))
    val sent = writes().apply(WriteAction.RunCronJob("db", "backup", "backup-manual-1"), dryRun = true)
    assertEquals("/apis/batch/v1/namespaces/db/cronjobs/backup", server.takeRequest().target)
    val r = server.takeRequest()
    assertEquals("POST", r.method)
    assertEquals("/apis/batch/v1/namespaces/db/jobs?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/json; charset=utf-8", r.headers["Content-Type"])
    assertEquals(sent.body, r.body!!.utf8())
    assertTrue(sent.body!!.contains(""""name":"backup-manual-1""""))
  }

  @Test
  fun runNowWithoutAJobNameSendsNothing() = runTest {
    val error = runCatching { writes().apply(WriteAction.RunCronJob("db", "backup", ""), dryRun = true) }.exceptionOrNull()
    assertTrue(error is IllegalArgumentException)
    assertEquals(0, server.requestCount)
  }
}
