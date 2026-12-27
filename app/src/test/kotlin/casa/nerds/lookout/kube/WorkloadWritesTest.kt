package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

  private fun replicaSet(name: String, revision: Long, image: String, owner: String = "d-1") =
    json(
      """{"metadata":{"name":"$name","namespace":"web","annotations":{"deployment.kubernetes.io/revision":"$revision"},"ownerReferences":[{"kind":"Deployment","name":"site","uid":"$owner"}]},"spec":{"template":{"metadata":{"labels":{"app":"site","pod-template-hash":"abc"}},"spec":{"containers":[{"name":"web","image":"$image"}]}}}}"""
    )

  private fun deployment(revision: Long, image: String, paused: Boolean = false) =
    json(
      """{"metadata":{"name":"site","namespace":"web","uid":"d-1","annotations":{"deployment.kubernetes.io/revision":"$revision"}},"spec":{"paused":$paused,"template":{"metadata":{"labels":{"app":"site"}},"spec":{"containers":[{"name":"web","image":"$image"}]}}}}"""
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
  fun aStorageClassIsLetGrowItsVolumes() = runTest {
    fun offered(fields: String) = WorkloadWrites.actions("storage.k8s.io", "StorageClass", json("""{"metadata":{"name":"fast"},"provisioner":"rbd.csi.ceph.com"$fields}"""))
    val grow = StorageClassWrites.LetGrow("fast")
    assertEquals(listOf(grow), offered(""))
    assertEquals(listOf(grow), offered(""","allowVolumeExpansion":false"""))
    assertEquals(emptyList<WriteAction>(), offered(""","allowVolumeExpansion":true"""))
    val local = json("""{"metadata":{"name":"local"},"provisioner":"kubernetes.io/no-provisioner"}""")
    assertEquals("nothing grows a volume made by hand", emptyList<WriteAction>(), WorkloadWrites.actions("storage.k8s.io", "StorageClass", local))
    server.enqueue(MockResponse(body = "{}"))
    assertEquals("""{"allowVolumeExpansion":true}""", writes().apply(grow, dryRun = true).body)
    assertEquals("/apis/storage.k8s.io/v1/storageclasses/fast?fieldManager=lookout&dryRun=All", server.takeRequest().target)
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
  fun rollbackGoesToTheHighestRevisionBelowTheCurrentOne() {
    val sets = listOf(replicaSet("site-1", 1, "nginx:1.25"), replicaSet("site-3", 3, "nginx:1.27"), replicaSet("site-5", 5, "nginx:1.29"), replicaSet("site-4", 4, "nginx:1.28"))
    assertEquals(RollbackTarget("site-3", 3, listOf("nginx:1.27"), changes = listOf("image"), moved = listOf("image 1.28 → 1.27")), WorkloadWrites.rollbackTarget(deployment(4, "nginx:1.28"), sets))
  }

  @Test
  fun rollbackIgnoresReplicaSetsOfOtherOwners() {
    val sets = listOf(replicaSet("other-1", 1, "redis:7", owner = "d-2"), replicaSet("site-2", 2, "nginx:1.28"))
    assertNull(WorkloadWrites.rollbackTarget(deployment(2, "nginx:1.28"), sets))
  }

  @Test
  fun aDeploymentWithoutAnEarlierRevisionOffersNoRollback() {
    assertEquals(
      listOf(WriteAction.RolloutPause("web", "site", pause = true)),
      WorkloadWrites.actions("apps", "Deployment", deployment(1, "nginx:1.27"), listOf(replicaSet("site-1", 1, "nginx:1.27"))),
    )
  }

  @Test
  fun aDeploymentOffersARollbackThatNamesBothRevisionsAndTheirImagesWithItsHistory() {
    val sets = listOf(replicaSet("site-1", 1, "nginx:1.25"), replicaSet("site-3", 3, "nginx:1.27"), replicaSet("site-2", 2, "nginx:1.26"))
    val history = listOf(RollbackTarget("site-2", 2, listOf("nginx:1.26"), changes = listOf("image"), moved = listOf("image 1.27 → 1.26")), RollbackTarget("site-1", 1, listOf("nginx:1.25"), changes = listOf("image"), moved = listOf("image 1.27 → 1.25")))
    assertEquals(
      listOf(
        WriteAction.Rollback("web", "site", "site-2", from = 3, revision = 2, images = listOf("nginx:1.26"), history = history, turns = txt(R.string.write_turns_new_first)),
        WriteAction.RolloutPause("web", "site", pause = true),
      ),
      WorkloadWrites.actions("apps", "Deployment", deployment(3, "nginx:1.27"), sets),
    )
  }

  @Test
  fun aPausedDeploymentOffersToResume() {
    assertEquals(listOf(WriteAction.RolloutPause("web", "site", pause = false)), WorkloadWrites.actions("apps", "Deployment", deployment(1, "nginx:1.27", paused = true)))
    assertEquals("""{"spec":{"paused":true}}""", WorkloadWrites.pause(true))
    assertEquals("""{"spec":{"paused":null}}""", WorkloadWrites.pause(false))
  }

  private fun controllerRevision(name: String, revision: Long, image: String, owner: String = "s-1", created: String = "2026-12-0${revision}T10:00:00Z") =
    json(
      """{"metadata":{"name":"$name","namespace":"db","creationTimestamp":"$created","ownerReferences":[{"kind":"StatefulSet","name":"pg","uid":"$owner","controller":true}]},"revision":$revision,
      "data":{"spec":{"template":{"${'$'}patch":"replace","metadata":{"labels":{"app":"pg"}},"spec":{"containers":[{"name":"pg","image":"$image"}]}}}}}"""
    )

  private val statefulSet = json("""{"metadata":{"name":"pg","namespace":"db","uid":"s-1"},"spec":{"template":{"spec":{"containers":[{"name":"pg","image":"pg:17"}]}}},"status":{"updateRevision":"pg-c"}}""")

  @Test
  fun aStatefulSetGoesBackToARevisionItsControllerKept() {
    val revisions = listOf(controllerRevision("pg-a", 1, "pg:15"), controllerRevision("pg-c", 3, "pg:17"), controllerRevision("pg-b", 2, "pg:16"), controllerRevision("other-a", 9, "redis:7", owner = "s-2"))
    val history = listOf(RollbackTarget("pg-b", 2, listOf("pg:16"), "2026-12-02T10:00:00Z", listOf("image", "label app"), moved = listOf("image 17 → 16")), RollbackTarget("pg-a", 1, listOf("pg:15"), "2026-12-01T10:00:00Z", listOf("image", "label app"), moved = listOf("image 17 → 15")))
    assertEquals(
      listOf(WriteAction.Rollback("db", "pg", "pg-b", from = 3, revision = 2, images = listOf("pg:16"), kind = "StatefulSet", history = history, turns = plural(R.plurals.write_turns_all, 1, 1))),
      WorkloadWrites.actions("apps", "StatefulSet", statefulSet, revisions),
    )
    // A DaemonSet reads the same; one revision alone leaves nothing to go back to.
    assertEquals(emptyList<WriteAction>(), WorkloadWrites.actions("apps", "DaemonSet", statefulSet, listOf(controllerRevision("pg-c", 3, "pg:17"))))
  }

  @Test
  fun revertSendsThePatchTheRevisionHolds() {
    assertEquals(
      """{"spec":{"template":{"${'$'}patch":"replace","metadata":{"labels":{"app":"pg"}},"spec":{"containers":[{"name":"pg","image":"pg:16"}]}}}}""",
      WorkloadWrites.revert(statefulSet, controllerRevision("pg-b", 2, "pg:16"), 2),
    )
  }

  @Test
  fun revertIsRefusedWhenTheRevisionMovedOrIsAnotherWorkloads() {
    assertEquals("Revision 2 changed since it was read; open the page again", runCatching { WorkloadWrites.revert(statefulSet, controllerRevision("pg-b", 4, "pg:16"), 2) }.exceptionOrNull()?.en())
    assertEquals("This revision does not belong to the workload", runCatching { WorkloadWrites.revert(statefulSet, controllerRevision("x-a", 2, "redis:7", owner = "s-9"), 2) }.exceptionOrNull()?.en())
    assertEquals("Revision 2 has no pod template", runCatching { WorkloadWrites.revert(statefulSet, json("""{"metadata":{"ownerReferences":[{"uid":"s-1"}]},"revision":2,"data":{}}"""), 2) }.exceptionOrNull()?.en())
  }

  @Test
  fun theControllerOfAnObjectIsItsOwnerThatControls() {
    assertEquals(Ref("Deployment", "web", "site"), WorkloadWrites.controller(json("""{"metadata":{"namespace":"web","ownerReferences":[{"kind":"Thing","name":"t"},{"kind":"Deployment","name":"site","controller":true}]}}""")))
    assertNull(WorkloadWrites.controller(json("""{"metadata":{"namespace":"web","name":"alone"}}""")))
  }

  @Test
  fun imagesListInitContainersFirst() {
    val template = json("""{"spec":{"containers":[{"image":"app:2"},{"image":"proxy:1"}],"initContainers":[{"image":"migrate:2"}]}}""")
    assertEquals(listOf("migrate:2", "app:2", "proxy:1"), WorkloadWrites.images(template))
  }

  @Test
  fun rollbackReplacesTheTemplateWithoutTheHashLabel() {
    assertEquals(
      """[{"op":"replace","path":"/spec/template","value":{"metadata":{"labels":{"app":"site"}},"spec":{"containers":[{"name":"web","image":"nginx:1.26"}]}}}]""",
      WorkloadWrites.rollback(deployment(2, "nginx:1.27"), replicaSet("site-1", 1, "nginx:1.26"), 1),
    )
  }

  @Test
  fun rollbackIsRefusedWhenPausedOrWhenTheRevisionMoved() {
    val set = replicaSet("site-1", 1, "nginx:1.26")
    assertEquals("This Deployment is paused; resume it before rolling back", runCatching { WorkloadWrites.rollback(deployment(2, "nginx:1.27", paused = true), set, 1) }.exceptionOrNull()?.en())
    assertEquals("Revision 3 changed since it was read; open the page again", runCatching { WorkloadWrites.rollback(deployment(4, "nginx:1.27"), set, 3) }.exceptionOrNull()?.en())
    assertEquals("This ReplicaSet does not belong to the Deployment", runCatching { WorkloadWrites.rollback(deployment(2, "nginx:1.27"), replicaSet("x-1", 1, "redis:7", owner = "d-9"), 1) }.exceptionOrNull()?.en())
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
  fun theCheckOfAResumeSaysThatARunStartsAtOnce() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    server.enqueue(MockResponse(body = """{"metadata":{"creationTimestamp":"2026-01-01T00:00:00Z"},"spec":{"suspend":true,"schedule":"0 3 * * *"}}"""))
    val sent = writes().apply(WriteAction.CronSuspend("db", "backup", suspend = false), dryRun = true)
    assertEquals("PATCH", server.takeRequest().method)
    assertEquals("A run came due while it was suspended: it starts a Job as soon as it is resumed.", sent.caution?.en())
  }

  @Test
  fun runNowReadsTheCronJobThenCreatesTheJob() = runTest {
    server.enqueue(MockResponse(body = cronJob.toString()))
    server.enqueue(MockResponse(code = 201, body = "{}"))
    // The quotas of the namespace, for the pod of the run.
    server.enqueue(MockResponse(body = """{"items":[]}"""))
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
  fun runNowSaysThatARunIsUnderWayWhereTheCronJobLetsOne() {
    fun beside(policy: String, active: String) = WorkloadWrites.beside(json("""{"spec":{$policy},"status":{$active}}"""))?.en()
    val running = """"active":[{"kind":"Job","name":"backup-29944351"}]"""
    val said = "Job backup-29944351 still runs. This one starts beside it, though the CronJob lets one run at a time."
    assertEquals(said, beside(""""concurrencyPolicy":"Forbid"""", running))
    assertEquals(said, beside(""""concurrencyPolicy":"Replace"""", running))
    assertNull("its runs may overlap", beside(""""concurrencyPolicy":"Allow"""", running))
    assertNull("none is under way", beside(""""concurrencyPolicy":"Forbid"""", ""))
  }

  @Test
  fun runNowWithoutAJobNameSendsNothing() = runTest {
    val error = runCatching { writes().apply(WriteAction.RunCronJob("db", "backup", ""), dryRun = true) }.exceptionOrNull()
    assertTrue(error is TxtException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun rollbackReadsTheRevisionThenSendsAJsonPatch() = runTest {
    server.enqueue(MockResponse(body = replicaSet("site-1", 1, "nginx:1.26").toString()))
    server.enqueue(MockResponse(body = deployment(2, "nginx:1.27").toString()))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Rollback("web", "site", "site-1", 2, 1, listOf("nginx:1.26")), dryRun = false)
    assertEquals("/apis/apps/v1/namespaces/web/replicasets/site-1", server.takeRequest().target)
    assertEquals("/apis/apps/v1/namespaces/web/deployments/site", server.takeRequest().target)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/apis/apps/v1/namespaces/web/deployments/site?fieldManager=lookout", r.target)
    assertEquals("application/json-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertTrue(r.body!!.utf8().startsWith("""[{"op":"replace","path":"/spec/template","value":"""))
  }

  @Test
  fun rollbackOfAStatefulSetReadsItsControllerRevisionThenSendsItsPatch() = runTest {
    server.enqueue(MockResponse(body = controllerRevision("pg-b", 2, "pg:16").toString()))
    server.enqueue(MockResponse(body = statefulSet.toString()))
    server.enqueue(MockResponse(body = "{}"))
    // The LimitRanges of the namespace, for the pods of the revision.
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    val sent = writes().apply(WriteAction.Rollback("db", "pg", "pg-b", 3, 2, listOf("pg:16"), kind = "StatefulSet"), dryRun = true)
    assertEquals("/apis/apps/v1/namespaces/db/controllerrevisions/pg-b", server.takeRequest().target)
    assertEquals("/apis/apps/v1/namespaces/db/statefulsets/pg", server.takeRequest().target)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/apis/apps/v1/namespaces/db/statefulsets/pg?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/strategic-merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals(sent.body, r.body!!.utf8())
  }

  @Test
  fun pausePatchesTheDeployment() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.RolloutPause("web", "site", pause = true), dryRun = false)
    val r = server.takeRequest()
    assertEquals("/apis/apps/v1/namespaces/web/deployments/site?fieldManager=lookout", r.target)
    assertEquals("application/merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"spec":{"paused":true}}""", r.body!!.utf8())
  }

  @Test
  fun aReplicaSetIsScaledOnlyWhenNothingControlsIt() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"name":"alone","namespace":"web"}}"""))
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"3"},"spec":{"replicas":1}}"""))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Scale("ReplicaSet", "web", "alone", from = 1, to = 2), dryRun = false)
    assertEquals("/apis/apps/v1/namespaces/web/replicasets/alone", server.takeRequest().target)
    assertEquals("/apis/apps/v1/namespaces/web/replicasets/alone/scale", server.takeRequest().target)
    assertEquals("/apis/apps/v1/namespaces/web/replicasets/alone/scale?fieldManager=lookout", server.takeRequest().target)

    server.enqueue(MockResponse(body = replicaSet("site-1", 1, "nginx:1.26").toString().replace(""""uid":"d-1"""", """"uid":"d-1","controller":true""")))
    val error = runCatching { writes().apply(WriteAction.Scale("ReplicaSet", "web", "site-1", from = 1, to = 2), dryRun = true) }.exceptionOrNull()
    assertEquals("A Deployment owns this ReplicaSet and sets its replicas: scale the Deployment", error?.en())
    assertEquals(4, server.requestCount)
  }
}
