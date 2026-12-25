package casa.nerds.lookout.kube

import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JobsTest {
  private val now = Instant.parse("2026-12-22T08:00:00Z")

  private fun json(text: String) = KubeClient.json.parseToJsonElement(text) as JsonObject

  /** A row of the Table of Jobs; [cronJob] owns it. */
  private fun row(name: String, status: String?, completions: String, created: String, cronJob: String? = "backup") =
    """{"cells":["$name"${status?.let { ""","$it"""" }.orEmpty()},"$completions"],"object":{"metadata":{"name":"$name","namespace":"shop","creationTimestamp":"$created"
      ${cronJob?.let { ""","ownerReferences":[{"kind":"CronJob","name":"$it","controller":true}]""" }.orEmpty()}}}}"""

  private fun table(vararg rows: String, status: Boolean = true) =
    """{"columnDefinitions":[{"name":"Name"},${if (status) """{"name":"Status"},""" else ""}{"name":"Completions"}],"rows":[${rows.joinToString(",")}]}"""

  private fun over(text: String) = JobHistory.of(Jobs.parse(text)).over.map { it.second }.sorted()

  @Test
  fun aJobThatCompletedIsOverAndSoIsARunBeforeALaterSuccess() {
    val runs =
      JobHistory.of(
        Jobs.parse(
          table(
            row("backup-1", "Failed", "0/1", "2026-12-01T02:00:00Z"),
            row("backup-2", "Complete", "1/1", "2026-12-02T02:00:00Z"),
            row("backup-3", "Failed", "0/1", "2026-12-03T02:00:00Z"),
            row("migrate", "Complete", "1/1", "2026-12-03T02:00:00Z", cronJob = null),
            row("import", "Failed", "0/1", "2026-12-01T02:00:00Z", cronJob = null),
          )
        )
      )
    assertEquals(setOf("backup-1", "backup-2", "migrate"), runs.over.map { it.second }.toSet())
    assertEquals(listOf("backup-3", "import"), runs.failed.map { it.name })
    assertEquals(setOf("backup-1", "backup-2", "backup-3"), runs.cronJobs.keys.map { it.second }.toSet())
  }

  @Test
  fun aRunStillGoingIsNotOverThoughALaterOneCompleted() {
    assertEquals(listOf("backup-2"), over(table(row("backup-1", "Running", "0/1", "2026-12-01T02:00:00Z"), row("backup-2", "Complete", "1/1", "2026-12-02T02:00:00Z"))))
  }

  @Test
  fun aServerWithoutTheStatusColumnTellsByTheCompletions() {
    assertEquals(listOf("a"), over(table(row("a", null, "3/3", "2026-12-01T02:00:00Z"), row("b", null, "2/3", "2026-12-01T02:00:00Z"), row("c", null, "1/1 of 4", "2026-12-01T02:00:00Z"), status = false)))
  }

  @Test
  fun thePlainListTellsByTheConditions() {
    val list = """{"items":[{"metadata":{"name":"a","namespace":"shop"},"status":{"conditions":[{"type":"Complete","status":"True"}]}},{"metadata":{"name":"b","namespace":"shop"},"status":{"conditions":[{"type":"Suspended","status":"True"}]}}]}"""
    assertEquals(listOf("a"), over(list))
  }

  private fun failed(job: String) =
    KubePod(
      PodMeta(name = "$job-x", namespace = "shop", ownerReferences = listOf(OwnerReference("Job", job, controller = true))),
      status = PodStatus(phase = "Failed", containerStatuses = listOf(ContainerStatus("main", state = ContainerState(terminated = StateTerminated("Error", 1, finishedAt = "2026-12-01T02:01:00Z"))))),
    )

  @Test
  fun aFailedJobIsToldOnceWithOrWithoutItsPod() {
    fun run(name: String, cronJob: String?, at: String) = JobRun("shop", name, cronJob, java.time.Instant.parse(at), complete = false, failed = true)
    val jobs = listOf(run("import", null, "2026-12-01T01:00:00Z"), run("migrate", null, "2026-12-01T01:00:00Z"), run("backup-1", "backup", "2026-12-01T02:00:00Z"), run("backup-2", "backup", "2026-12-02T02:00:00Z"))
    val items = Attention.items(listOf(failed("import"), failed("backup-1")), emptyList(), now, cronJobs = mapOf(("shop" to "backup-1") to "backup"), failedJobs = jobs)
    assertEquals(listOf("import"), items.filterIsInstance<AttentionItem.FailingWorkload>().map { it.workload.name })
    assertEquals(listOf(AttentionItem.FailedJob("shop", "migrate", "2026-12-01T01:00:00Z")), items.filterIsInstance<AttentionItem.FailedJob>())
    assertEquals(listOf(AttentionItem.FailingCronJob("shop", "backup", 2, "Failed", "2026-12-02T02:00:00Z")), items.filterIsInstance<AttentionItem.FailingCronJob>())
    assertEquals(3, items.map { it.id }.toSet().size)
  }

  @Test
  fun searchFindsAFailedJobAndItsCronJobWithoutAPod() {
    val job = JobRun("shop", "backup-1", "backup", null, complete = false, failed = true)
    val index = Search.index(emptyList(), listOf(IndexedObject("Job", "shop", "backup-1", uid = "a"), IndexedObject("CronJob", "shop", "backup", uid = "b"), IndexedObject("CronJob", "shop", "other", uid = "c")), emptyMap(), failedJobs = listOf(job))
    assertEquals(listOf("Failed", "Failed", null), index.map { it.problem })
  }

  @Test
  fun aFailedPodOfAJobThatIsOverIsNoTrouble() {
    val pods = listOf(failed("migrate"), failed("import"))
    val over = setOf("shop" to "migrate")
    assertEquals(listOf("import"), Attention.items(pods, emptyList(), now, jobsOver = over).map { (it as AttentionItem.FailingWorkload).workload.name })
    assertEquals(listOf("import-x"), Attention.troubled(pods, over).map { it.metadata.name })
    assertEquals(NowSummary(podsRunning = 0, podsFailing = 1, pods = 1), NowSummary().withPods(pods, over))
    // A Deployment of the same name is no Job.
    assertEquals(false, Attention.ofJobOver(KubePod(PodMeta(name = "migrate-1", namespace = "shop", ownerReferences = listOf(OwnerReference("StatefulSet", "migrate", controller = true)))), over))
  }

  @Test
  fun aJobSaysWhatItDoesNotHowManyPodsAreReady() {
    fun said(spec: String, status: String) = Jobs.headline(json("""{"spec":$spec,"status":$status}""")).en()
    assertEquals("Running", said("""{"completions":1}""", """{"active":1,"ready":1}"""))
    assertEquals("Running · 2 of 5 done", said("""{"completions":5}""", """{"active":2,"succeeded":2,"failed":1}"""))
    assertEquals("Suspended", said("""{"suspend":true}""", "{}"))
    assertEquals("Waiting for a pod", said("{}", "{}"))
    assertEquals("Waiting to try again", said("{}", """{"failed":2}"""))
    assertEquals("Complete", said("{}", """{"succeeded":1,"failed":1,"conditions":[{"type":"SuccessCriteriaMet","status":"True"},{"type":"Complete","status":"True"}]}"""))
    assertEquals("Failed", said("{}", """{"failed":3,"conditions":[{"type":"Failed","status":"True"}]}"""))
  }

  @Test
  fun aFailedJobTookTheTimeUntilItFailed() {
    val job = json("""{"spec":{},"status":{"startTime":"2026-12-17T08:00:00Z","failed":3,"conditions":[{"type":"Failed","status":"True","lastTransitionTime":"2026-12-17T08:20:00Z"}]}}""")
    assertEquals(Instant.parse("2026-12-17T08:20:00Z"), Jobs.finishedAt(job))
    assertEquals(casa.nerds.lookout.kube.StatEn("20 min", "took"), KindPages.job(job, now).en().stats.last().let { StatEn(it.value, it.label) })
    assertNull(Jobs.finishedAt(json("""{"status":{"active":1}}""")))
  }

  @Test
  fun aFailedJobSaysWhy() {
    fun why(reason: String, spec: String = "{}", type: String = "Failed") = Jobs.why(json("""{"spec":$spec,"status":{"failed":3,"conditions":[{"type":"$type","status":"True","reason":"$reason","message":"as its controller says"}]}}"""))?.en()
    assertEquals("Stopped at its time limit, 10 min", why("DeadlineExceeded", """{"activeDeadlineSeconds":600}"""))
    assertEquals("3 pods failed, no try is left", why("BackoffLimitExceeded"))
    assertEquals("as its controller says", why("PodFailurePolicy"))
    assertNull(why("CompletionsReached", type = "Complete"))
  }

  @Test
  fun aJobByIndexSaysWhichFailedOnce() {
    fun job(conditions: String) = json("""{"spec":{"completionMode":"Indexed","completions":6,"backoffLimit":2147483647,"backoffLimitPerIndex":1,"maxFailedIndexes":2},"status":{"failedIndexes":"1,3-5","conditions":[$conditions]}}""")
    fun rows(job: JsonObject) = KindPages.job(job, now).rows.associate { (label, value) -> label.en() to value.en() }
    val running = rows(job(""))
    assertEquals(listOf(null, "1", "2", "1, 3-5"), listOf("Retries allowed", "Retries per index", "Failed indexes allowed", "Failed indexes").map(running::get))
    val failed = job("""{"type":"Failed","status":"True","reason":"FailedIndexes","message":"Job has failed indexes"}""")
    assertEquals("Failed indexes: 1, 3-5", Jobs.why(failed)?.en())
    assertNull("the state says it", rows(failed)["Failed indexes"])
    val refused = job("""{"type":"Failed","status":"True","reason":"PodFailurePolicy","message":"exit code 42"}""")
    assertEquals("exit code 42" to "1, 3-5", Jobs.why(refused)?.en() to rows(refused)["Failed indexes"])
    assertEquals("0, 2, 4, …", JobRules.indexes((0..60 step 2).joinToString(","))?.let { it.split(", ").let { all -> (all.take(3) + all.last()).joinToString(", ") } })
  }

  @Test
  fun theRulesOfAJobAreSaidInWords() {
    val job =
      json(
        """{"spec":{"podFailurePolicy":{"rules":[
          {"action":"FailJob","onExitCodes":{"containerName":"app","operator":"In","values":[42,43]}},
          {"action":"FailIndex","onExitCodes":{"operator":"NotIn","values":[0,1]}},
          {"action":"Ignore","onPodConditions":[{"type":"DisruptionTarget","status":"True"}]},
          {"action":"Count","onPodConditions":[{"type":"ConfigIssue"},{"type":"Ready","status":"False"}]}
        ]},"successPolicy":{"rules":[{"succeededIndexes":"0"},{"succeededIndexes":"1-4","succeededCount":2},{"succeededCount":5}]}}}"""
      )
    assertEquals(
      listOf("Fails at once: exit code 42, 43 of app", "Fails its index at once: any exit code but 0, 1", "Not counted: a pod put out by its cluster", "Counted: ConfigIssue, Ready=False"),
      JobRules.onFailure(job)?.en()?.lines(),
    )
    assertEquals(listOf("Indexes 0", "2 of indexes 1-4", "5 of the indexes"), JobRules.enough(job)?.en()?.lines())
    assertNull(JobRules.onFailure(json("{}")) ?: JobRules.enough(json("{}")))
    assertEquals("6", JobRules.tries(json("""{"spec":{"backoffLimit":6}}""")))
  }

  @Test
  fun aJobAnotherControllerRunsNamesIt() {
    fun runBy(controller: String) = KindPages.job(json("""{"spec":{"managedBy":"$controller"}}"""), now).rows.associate { (label, value) -> label.en() to value.en() }["Run by"]
    assertEquals("kueue.x-k8s.io/multikueue", runBy("kueue.x-k8s.io/multikueue"))
    assertNull("Kubernetes itself", runBy("kubernetes.io/job-controller"))
  }

  @Test
  fun aJobSaysItsTimeLimitAndWhenItIsRemoved() {
    fun rows(status: String) = KindPages.job(json("""{"spec":{"activeDeadlineSeconds":600,"ttlSecondsAfterFinished":3600},"status":$status}"""), now).rows.associate { (label, value) -> label.en() to value.en() }
    assertEquals("10 min" to "1 h after it ends", rows("{}").let { it["Time limit"] to it["Removed"] })
    val ended = rows("""{"completionTime":"${now.minusSeconds(1_200L)}","conditions":[{"type":"Complete","status":"True"}]}""")["Removed"].orEmpty()
    assertEquals(ended, true, ended.startsWith("in 40 min"))
  }

  @Test
  fun theRunsOfACronJobAreToldByHowTheyEnded() {
    fun job(name: String, status: String) = json("""{"metadata":{"name":"$name"},"spec":{},"status":$status}""")
    val jobs =
      listOf(
        job("partial", """{"succeeded":2,"failed":7,"conditions":[{"type":"Failed","status":"True"}]}"""),
        job("again", """{"failed":1}"""),
        job("well", """{"succeeded":1,"failed":1,"conditions":[{"type":"Complete","status":"True"}]}"""),
      )
    val obj = json("""{"spec":{"schedule":"0 2 * * *"},"status":{"active":[{"name":"again"}],"lastScheduleTime":"2026-12-22T02:00:00Z","lastSuccessfulTime":"2026-12-21T02:05:00Z"}}""")
    val page = KindPages.cronJob(obj, jobs, now).en()
    assertEquals(listOf("failed" to false, "pending" to null, "succeeded" to true), page.entries.map { it.detail to it.ok })
    val timed = json("""{"metadata":{"name":"last"},"spec":{},"status":{"startTime":"${now.minusSeconds(10_800L)}","conditions":[{"type":"Failed","status":"True","lastTransitionTime":"${now.minusSeconds(10_080L)}"}]}}""")
    assertEquals("failed · 3 h ago · took 12 min", KindPages.cronJob(obj, listOf(timed), now).en().entries.single().detail)
    assertEquals("a run is under way: the last success is as old as it should be", false, page.stats.first { it.label == "last run" }.warn)
  }
}
