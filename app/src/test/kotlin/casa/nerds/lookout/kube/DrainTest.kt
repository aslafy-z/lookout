package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Duration
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DrainTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun pod(name: String, owner: String? = "ReplicaSet", labels: String = "{}", extra: String = "", annotations: String = "{}", phase: String = "Running", namespace: String = "shop") =
    json(
      """{"metadata":{"name":"$name","namespace":"$namespace","uid":"u-$name","labels":$labels,"annotations":$annotations""" +
        (owner?.let { ""","ownerReferences":[{"kind":"$it","name":"own-$name","controller":true}]""" }.orEmpty()) +
        """},"spec":{"nodeName":"n1"$extra},"status":{"phase":"$phase"}}"""
    )

  private fun pdb(name: String, selector: String?, allowed: Int?, namespace: String = "shop") =
    json("""{"metadata":{"name":"$name","namespace":"$namespace"},"spec":{${selector?.let { "\"selector\":$it" }.orEmpty()}}${allowed?.let { ""","status":{"disruptionsAllowed":$it}""" }.orEmpty()}}""")

  private fun plan(pods: List<JsonObject>, pdbs: List<JsonObject> = emptyList(), cordoned: Boolean = false, nodes: List<JsonObject>? = null) =
    Drain.plan("n1", cordoned, pods, Drain.budgets(pdbs), nodes)

  private fun node(name: String, ready: String = "True", cordoned: Boolean = false, taints: String = "[]") =
    json("""{"metadata":{"name":"$name"},"spec":{"unschedulable":$cordoned,"taints":$taints},"status":{"conditions":[{"type":"Ready","status":"$ready"}]}}""")

  @Test
  fun aNodeWhoseKubeletWentSilentIsToldFromOneThatIsNotReady() {
    fun silent(ready: String) = Drain.plan("n1", node("n1", ready), listOf(pod("web-1")), emptyList()).silent
    assertEquals(true, silent("Unknown"))
    assertEquals("its kubelet still answers", false, silent("False"))
    assertEquals(false, silent("True"))
    assertEquals(true, Drain.plan("n1", node("n1", cordoned = true), emptyList(), emptyList()).cordoned)
  }

  @Test
  fun aPodOfAControllerIsEvictedAndNamesItsOwner() {
    val p = plan(listOf(pod("web-1"))).pods.single()
    assertEquals(DrainFate.EVICT, p.fate)
    assertEquals("ReplicaSet own-web-1", p.owner)
    assertEquals("u-web-1", p.uid)
  }

  @Test
  fun daemonSetAndMirrorPodsAreLeftAndABarePodIsSetApart() {
    val p =
      plan(
        listOf(
          pod("proxy", owner = "DaemonSet"),
          pod("etcd-n1", owner = "Node", annotations = """{"kubernetes.io/config.mirror":"abc"}"""),
          pod("lonely", owner = null),
        )
      )
    assertEquals(mapOf("proxy" to DrainFate.DAEMON_SET, "etcd-n1" to DrainFate.MIRROR, "lonely" to DrainFate.BARE), p.pods.associate { it.name to it.fate })
    assertEquals(null, p.pods.first { it.name == "lonely" }.owner)
  }

  @Test
  fun anOwnerThatIsNotTheControllerLeavesThePodBare() {
    val raw = json("""{"metadata":{"name":"x","namespace":"shop","uid":"u","ownerReferences":[{"kind":"ConfigMap","name":"c"}]},"status":{"phase":"Running"}}""")
    assertEquals(DrainFate.BARE, plan(listOf(raw)).pods.single().fate)
  }

  @Test
  fun aBarePodThatHasFinishedIsEvictedLikeTheOthers() {
    assertEquals(DrainFate.EVICT, plan(listOf(pod("done", owner = null, phase = "Succeeded"))).pods.single().fate)
  }

  @Test
  fun bareTargetsOnlyOnRequestAndNeverTheLeftOnes() {
    val p = plan(listOf(pod("web-1"), pod("lonely", owner = null), pod("proxy", owner = "DaemonSet")))
    assertEquals(listOf("web-1"), p.targets(withBare = false).map { it.name })
    assertEquals(listOf("web-1", "lonely"), p.targets(withBare = true).map { it.name })
  }

  @Test
  fun aPodSaysHowLongItHasToStop() {
    assertEquals(Duration.ofMinutes(30), plan(listOf(pod("db-0", extra = ""","terminationGracePeriodSeconds":1800"""))).pods.single().grace)
    assertEquals(null, plan(listOf(pod("web-1"))).pods.single().grace)
  }

  @Test
  fun emptyDirVolumesAreNamed() {
    val p = plan(listOf(pod("cache", extra = ""","volumes":[{"name":"scratch","emptyDir":{}},{"name":"conf","configMap":{"name":"c"}},{"name":"tmp","emptyDir":{"medium":"Memory"}}]"""))).pods.single()
    assertEquals(listOf("scratch", "tmp"), p.emptyDirs)
  }

  @Test
  fun aBudgetWithNothingAllowedBlocksThePodsItSelects() {
    val pods = listOf(pod("api-1", labels = """{"app":"api"}"""), pod("web-1", labels = """{"app":"web"}"""))
    val p = plan(pods, listOf(pdb("api-pdb", """{"matchLabels":{"app":"api"}}""", 0), pdb("web-pdb", """{"matchLabels":{"app":"web"}}""", 1)))
    assertEquals(listOf("api-pdb"), p.pods.first { it.name == "api-1" }.blockedBy)
    assertEquals(emptyList<String>(), p.pods.first { it.name == "web-1" }.blockedBy)
    // One that still allows a disruption is kept as a budget of the pod: it may hold it once another pod took it.
    assertEquals(listOf("web-pdb"), p.pods.first { it.name == "web-1" }.budgets)
  }

  @Test
  fun aBudgetThatNeverLetsAPodGoIsToldFromOneThatWaits() {
    fun kept(spec: String, desired: Int, expected: Int, owners: String = "[]") =
      plan(
          listOf(pod("web-1", labels = """{"app":"web"}""")),
          listOf(json("""{"metadata":{"name":"web","namespace":"shop","ownerReferences":$owners},"spec":{"selector":{"matchLabels":{"app":"web"}},$spec},"status":{"disruptionsAllowed":0,"desiredHealthy":$desired,"expectedPods":$expected}}""")),
        )
        .pods
        .single()
        .kept
    assertEquals("one replica, one kept", BudgetKeeps.UNTIL_MORE, kept(""""minAvailable":1""", desired = 1, expected = 1))
    assertEquals("a share rounded up", BudgetKeeps.UNTIL_MORE, kept(""""minAvailable":"50%"""", desired = 1, expected = 1))
    assertEquals(BudgetKeeps.ALWAYS, kept(""""minAvailable":"100%"""", desired = 3, expected = 3))
    assertEquals(BudgetKeeps.ALWAYS, kept(""""maxUnavailable":0""", desired = 3, expected = 3))
    assertEquals("one waits until another is healthy", null, kept(""""maxUnavailable":1""", desired = 2, expected = 3))
    // Its operator changes it, or moves what it covers, while the node drains.
    assertEquals(null, kept(""""minAvailable":1""", desired = 1, expected = 1, owners = """[{"kind":"Cluster","name":"db","controller":true}]"""))
  }

  @Test
  fun aPodThatSeveralBudgetsCoverIsKeptWhateverTheyAllow() {
    val pods = listOf(pod("api-1", labels = """{"app":"api","tier":"back"}"""))
    val held = plan(pods, listOf(pdb("api", """{"matchLabels":{"app":"api"}}""", 1), pdb("back", """{"matchLabels":{"tier":"back"}}""", 2))).pods.single()
    assertEquals(BudgetKeeps.SEVERAL, held.kept)
    assertEquals(listOf("api", "back"), held.blockedBy)
  }

  @Test
  fun aBudgetOfAnotherNamespaceBlocksNothing() {
    val p = plan(listOf(pod("api-1", labels = """{"app":"api"}""")), listOf(pdb("api-pdb", """{"matchLabels":{"app":"api"}}""", 0, namespace = "other")))
    assertEquals(emptyList<String>(), p.pods.single().blockedBy)
  }

  @Test
  fun anEmptySelectorSelectsTheNamespaceAndAMissingOneNothing() {
    val pods = listOf(pod("api-1", labels = """{"app":"api"}"""))
    assertEquals(listOf("all"), plan(pods, listOf(pdb("all", "{}", 0))).pods.single().blockedBy)
    assertEquals(emptyList<String>(), plan(pods, listOf(pdb("none", null, 0))).pods.single().blockedBy)
  }

  @Test
  fun aBudgetNotCountedYetAllowsNothing() {
    assertEquals(0, Drain.budgets(listOf(pdb("new", "{}", null))).single().allowed)
  }

  @Test
  fun matchExpressionsAreRead() {
    val budget = Drain.budgets(listOf(pdb("x", """{"matchExpressions":[{"key":"tier","operator":"In","values":["db","cache"]},{"key":"canary","operator":"DoesNotExist"}]}""", 0))).single()
    assertTrue(budget.selects("shop", mapOf("tier" to "db")))
    assertFalse(budget.selects("shop", mapOf("tier" to "web")))
    assertFalse(budget.selects("shop", mapOf("tier" to "db", "canary" to "1")))
    assertTrue(LabelSelectors.matches(json("""{"matchExpressions":[{"key":"a","operator":"Exists"}]}"""), mapOf("a" to "")))
    assertTrue(LabelSelectors.matches(json("""{"matchExpressions":[{"key":"a","operator":"NotIn","values":["x"]}]}"""), emptyMap()))
    assertFalse(LabelSelectors.matches(json("""{"matchExpressions":[{"key":"a","operator":"Near","values":["x"]}]}"""), mapOf("a" to "x")))
  }

  @Test
  fun aFinishedPodIsNotHeldByABudget() {
    val p = plan(listOf(pod("job-1", owner = "Job", labels = """{"app":"api"}""", phase = "Succeeded")), listOf(pdb("api-pdb", """{"matchLabels":{"app":"api"}}""", 0)))
    assertEquals(emptyList<String>(), p.pods.single().blockedBy)
  }

  @Test
  fun aPodNotRunningYetOrLeavingIsNotHeldByABudget() {
    // As the eviction handler decides it (canIgnorePDB): neither counts for the budget.
    val budget = listOf(pdb("api-pdb", """{"matchLabels":{"app":"api"}}""", 0))
    val app = """{"app":"api"}"""
    val p = plan(listOf(pod("starting", labels = app, phase = "Pending"), pod("leaving", labels = app, annotations = """{},"deletionTimestamp":"2026-12-22T05:00:00Z""""), pod("up", labels = app)), budget)
    assertEquals(mapOf("starting" to emptyList(), "leaving" to emptyList(), "up" to listOf("api-pdb")), p.pods.associate { it.name to it.blockedBy })
  }

  @Test
  fun thePlanListsEvictionsFirstThenBareThenLeft() {
    val p = plan(listOf(pod("proxy", owner = "DaemonSet"), pod("lonely", owner = null), pod("web-2"), pod("web-1")))
    assertEquals(listOf("web-1", "web-2", "lonely", "proxy"), p.pods.map { it.name })
  }

  @Test
  fun theEvictionHoldsToTheUidAndCarriesTheDryRunInItsOptions() {
    assertEquals(
      """{"apiVersion":"policy/v1","kind":"Eviction","metadata":{"name":"web-1","namespace":"shop"},"deleteOptions":{"preconditions":{"uid":"u-1"}}}""",
      Drain.eviction("shop", "web-1", "u-1"),
    )
    assertEquals(
      """{"apiVersion":"policy/v1","kind":"Eviction","metadata":{"name":"web-1","namespace":"shop"},"deleteOptions":{"preconditions":{"uid":"u-1"},"dryRun":["All"]}}""",
      Drain.eviction("shop", "web-1", "u-1", dryRun = true),
    )
  }

  @Test
  fun aDryRunEvictionAsksForItInTheQueryAndInTheBodyAndShowsTheRealRequest() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient()).apply(WriteAction.Evict("shop", "web-1", "u-1"), dryRun = true)
    val r = server.takeRequest()
    assertEquals("POST", r.method)
    assertEquals("/api/v1/namespaces/shop/pods/web-1/eviction?fieldManager=lookout&dryRun=All", r.target)
    assertEquals(Drain.eviction("shop", "web-1", "u-1", dryRun = true), r.body?.utf8())
    assertEquals(Drain.eviction("shop", "web-1", "u-1"), sent.body)
  }

  @Test
  fun aRealEvictionCarriesNoDryRunAnywhere() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient()).apply(WriteAction.Evict("shop", "web-1", "u-1"), dryRun = false)
    val r = server.takeRequest()
    assertEquals("/api/v1/namespaces/shop/pods/web-1/eviction?fieldManager=lookout", r.target)
    assertFalse(r.body!!.utf8().contains("dryRun"))
  }

  @Test
  fun aBudgetAnswerIsA429WithTheServersWords() = runTest {
    server.enqueue(MockResponse(code = 429, body = """{"kind":"Status","message":"Cannot evict pod as it would violate the pod's disruption budget.","reason":"TooManyRequests","details":{"causes":[{"reason":"DisruptionBudget","message":"The disruption budget web-pdb needs 2 healthy pods and has 2 currently"}]},"code":429}"""))
    val e = runCatching { KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient()).apply(WriteAction.Evict("shop", "web-1", "u-1"), dryRun = false) }.exceptionOrNull() as KubeApiException
    assertEquals(429, e.code)
    assertTrue(e.message!!.contains("disruption budget"))
    assertTrue(e.budget)
  }

  @Test
  fun otherNodesCountOnlyReadyAndSchedulableOnes() {
    val nodes = listOf(node("n1"), node("b", cordoned = true), node("c", ready = "False"), node("d"))
    assertEquals(1, plan(listOf(pod("web-1")), nodes = nodes).otherNodes)
    assertEquals(0, plan(listOf(pod("web-1")), nodes = listOf(node("n1"))).otherNodes)
    assertEquals(null, plan(listOf(pod("web-1"))).otherNodes)
  }

  @Test
  fun aPodThatOnlyThisNodeCanRunSaysWhy() {
    fun named(name: String, cordoned: Boolean = false, labels: String = "") =
      json("""{"metadata":{"name":"$name","labels":{"kubernetes.io/hostname":"$name"$labels}},"spec":{"unschedulable":$cordoned},"status":{"conditions":[{"type":"Ready","status":"True"}]}}""")
    fun here(operator: String, key: String = "kubernetes.io/hostname", value: String = "n1", of: String = "matchExpressions") =
      """{"required":{"nodeSelectorTerms":[{"$of":[{"key":"$key","operator":"$operator","values":["$value"]}]}]}}"""
    fun required(affinity: String) = affinity.replace("required", "requiredDuringSchedulingIgnoredDuringExecution").let { ""","affinity":{"nodeAffinity":$it}""" }
    fun volume(claim: String, affinity: String, namespace: String = "shop", phase: String = "Bound") =
      json("""{"metadata":{"name":"pv-$claim"},"spec":{"claimRef":{"namespace":"$namespace","name":"$claim"},"nodeAffinity":$affinity},"status":{"phase":"$phase"}}""")
    fun claims(claim: String) = ""","volumes":[{"name":"data","persistentVolumeClaim":{"claimName":"$claim"}}]"""

    val nodes = listOf(named("n1", labels = ""","pool":"db""""), named("n2", labels = ""","pool":"db""""), named("n3"))
    fun of(extra: String, nodes: List<JsonObject>, volumes: List<JsonObject> = emptyList(), owner: String = "StatefulSet", phase: String = "Running") =
      Drain.plan("n1", false, listOf(pod("db-0", owner = owner, extra = extra, phase = phase)), emptyList(), nodes, volumes).pods.single().nowhere

    assertEquals("a disk of this machine", Nowhere.VOLUME, of(claims("data-db-0"), nodes, listOf(volume("data-db-0", here("In")))))
    assertEquals("the volume of another namespace", null, of(claims("data-db-0"), nodes, listOf(volume("data-db-0", here("In"), "blog"))))
    assertEquals("a volume every node reaches", null, of(claims("data-db-0"), nodes, listOf(volume("data-db-0", "null"))))
    val earlier = volume("data-db-0", here("In"), phase = "Released")
    assertEquals("the volume of an earlier claim of that name", null, of(claims("data-db-0"), nodes, listOf(earlier, volume("data-db-0", "null"))))
    val scratch = ""","volumes":[{"name":"tmp","ephemeral":{"volumeClaimTemplate":{}}}]"""
    assertEquals("a claim made for the pod", Nowhere.VOLUME, of(scratch, nodes, listOf(volume("db-0-tmp", here("In")))))

    assertEquals(Nowhere.RULES, of(""","nodeSelector":{"kubernetes.io/hostname":"n1"}""", nodes))
    assertEquals(Nowhere.RULES, of(required(here("In")), nodes))
    assertEquals(Nowhere.RULES, of(required(here("In", key = "metadata.name", of = "matchFields")), nodes))
    assertEquals("the others", null, of(required(here("NotIn")), nodes))
    assertEquals("a rule not known here is not held against a node", null, of(required(here("Near")), nodes))
    assertEquals("n2 is of the pool", null, of(""","nodeSelector":{"pool":"db"}""", nodes))
    assertEquals("n2 is of the pool, cordoned", Nowhere.CLOSED, of(""","nodeSelector":{"pool":"db"}""", listOf(nodes[0], named("n2", cordoned = true, labels = ""","pool":"db""""), nodes[2])))
    assertEquals("n2 may run it and does not reach its volume", Nowhere.VOLUME, of(claims("data-db-0") + ""","nodeSelector":{"pool":"db"}""", nodes, listOf(volume("data-db-0", here("NotIn", value = "n2")))))

    assertEquals("nothing starts it again", null, of(""","nodeSelector":{"kubernetes.io/hostname":"n1"}""", nodes, phase = "Succeeded"))
    assertEquals("it stays on the node", null, of(""","nodeSelector":{"kubernetes.io/hostname":"n1"}""", nodes, owner = "DaemonSet"))
  }

  @Test
  fun aPodThatTakesANodePerCopyHasNowhereToGoOnceEachHasOne() {
    fun node(name: String, zone: String, cordoned: Boolean = false) =
      json(
        """{"metadata":{"name":"$name","labels":{"kubernetes.io/hostname":"$name","topology.kubernetes.io/zone":"$zone"}},"spec":{"unschedulable":$cordoned},"status":{"conditions":[{"type":"Ready","status":"True"}]}}"""
      )
    fun line(name: String, node: String?, app: String = "web", status: String = "Running", namespace: String = "shop") = PodSummary(namespace, name, node, status, 1, 1, 0, meta = PodMeta(labels = mapOf("app" to app)))
    fun apart(key: String = "kubernetes.io/hostname", app: String = "web", more: String = "") =
      ""","affinity":{"podAntiAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":[{"topologyKey":"$key","labelSelector":{"matchLabels":{"app":"$app"}}$more}]}}"""
    val nodes = listOf(node("n1", "a"), node("n2", "a"), node("n3", "b"))
    fun of(extra: String, vararg lines: PodSummary, among: List<JsonObject> = nodes) = Drain.plan("n1", false, listOf(pod("web-1", extra = extra)), emptyList(), among, everywhere = listOf(line("web-1", "n1")) + lines)
    val full = arrayOf(line("web-2", "n2"), line("web-3", "n3"))

    assertEquals(Nowhere.APART, of(apart(), *full).pods.single().nowhere)
    assertEquals("it asks for no room", emptyList<ToPlace>(), of(apart(), *full).toPlace)
    val free = of(apart(), line("web-2", "n2"))
    assertEquals("n3 has none", null to listOf("n3"), free.pods.single().nowhere to free.toPlace.single().nodes)
    assertEquals("one that ended, one without a node", null, of(apart(), line("web-2", "n2"), line("web-3", "n3", status = "Completed"), line("web-4", null)).pods.single().nowhere)
    assertEquals("one that failed for good", null, of(apart(), line("web-2", "n2"), line("web-3", "n3", status = "Error").copy(ended = true)).pods.single().nowhere)
    assertEquals("of another namespace", null, of(apart(), line("web-2", "n2"), line("web-3", "n3", namespace = "blog")).pods.single().nowhere)
    val blog = arrayOf(line("web-2", "n2", namespace = "blog"), line("web-3", "n3", namespace = "blog"))
    assertEquals(Nowhere.APART, of(apart(more = ""","namespaces":["blog"]"""), *blog).pods.single().nowhere)
    assertEquals("of every namespace", Nowhere.APART, of(apart(more = ""","namespaceSelector":{}"""), *blog).pods.single().nowhere)
    assertEquals("of namespaces not known here", null, of(apart(more = ""","namespaceSelector":{"matchLabels":{"team":"a"}}"""), *full).pods.single().nowhere)
    assertEquals("a pod of the zone of n1, one of the other", Nowhere.APART, of(apart("topology.kubernetes.io/zone"), *full).pods.single().nowhere)
    assertEquals("its own zone, once it left", null, of(apart("topology.kubernetes.io/zone"), line("web-3", "n3")).pods.single().nowhere)
    assertEquals("a label no node has", null, of(apart("rack"), *full).pods.single().nowhere)
    assertEquals("n3 is cordoned, n2 taken", Nowhere.APART, of(apart(), line("web-2", "n2"), among = nodes.dropLast(1) + node("n3", "b", cordoned = true)).pods.single().nowhere)
    assertEquals("nothing keeps it", null, of("", *full).pods.single().nowhere)
  }

  @Test
  fun aWorkloadWithoutACopyElsewhereIsDownWhileItsPodMoves() {
    fun line(name: String, node: String, owner: String = "StatefulSet", ready: Int = 1) =
      PodSummary("shop", name, node, "Running", ready, 1, 0, meta = PodMeta(ownerReferences = listOf(OwnerReference(owner, "own-" + name.substringBefore('-'), controller = true))))
    val pods = listOf(pod("web-1"), pod("db-1"), pod("db-2"), pod("api-1"), pod("load-1", owner = "Job"), pod("cni-1", owner = "DaemonSet"), pod("slow-1"))
    val table =
      listOf(
        line("web-1", "n1"),
        line("web-2", "n2"),
        line("db-1", "n1"),
        line("db-2", "n1"),
        line("api-1", "n1"),
        line("api-2", "n2", ready = 0),
        line("load-1", "n1", owner = "Job"),
        line("cni-1", "n1", owner = "DaemonSet"),
        line("slow-1", "n1", ready = 0),
      )
    val plan = Drain.withOnlyCopies(plan(pods), table)
    assertEquals(listOf("api-1", "db-1", "db-2"), plan.pods.filter { it.only != null }.map { it.name })
    assertEquals("both pods are of one workload", 2, plan.interrupted)
    assertEquals("the pods of the cluster were not read", 0, Drain.withOnlyCopies(plan(pods), emptyList()).interrupted)
    val stuck = plan(listOf(pod("db-1", extra = ""","nodeSelector":{"disk":"fast"}""")), nodes = listOf(node("n1"), node("n2")))
    assertEquals("it has nowhere to go, which says more", 0, Drain.withOnlyCopies(stuck, table).interrupted)
  }

  @Test
  fun aPlanTellsWhatEachJobLosesWithItsPod() {
    fun ofJob(name: String, meta: String = "", phase: String = "Running", api: String = "batch/v1") =
      json("""{"metadata":{"name":"$name-x","namespace":"shop","uid":"u-$name","ownerReferences":[{"apiVersion":"$api","kind":"Job","name":"$name","controller":true}]$meta},"spec":{"nodeName":"n1"},"status":{"phase":"$phase"}}""")
    fun job(name: String, spec: String, failed: Int = 0) = json("""{"metadata":{"name":"$name","namespace":"shop"},"spec":{$spec},"status":{"active":1,"failed":$failed}}""")
    fun put(action: String) = """"backoffLimit":0,"podFailurePolicy":{"rules":[{"action":"$action","onPodConditions":[{"type":"DisruptionTarget","status":"True"}]}]}"""
    val third = ""","annotations":{"batch.kubernetes.io/job-index-failure-count":"2"}"""
    val pods =
      listOf(
        ofJob("import"), ofJob("load"), ofJob("late"), ofJob("ignored"), ofJob("strict"), ofJob("grid", third), ofJob("wide"), ofJob("unread"),
        ofJob("done", phase = "Succeeded"), ofJob("leaving", ""","deletionTimestamp":"2026-12-25T01:00:00Z""""), ofJob("train", api = "batch.volcano.sh/v1alpha1"), pod("web-1"),
      )
    val limits = """"backoffLimit":2147483647,"backoffLimitPerIndex":2"""
    val jobs =
      listOf(
        job("import", """"backoffLimit":0"""), job("load", """"backoffLimit":6""", failed = 1), job("late", """"backoffLimit":2""", failed = 2), job("ignored", put("Ignore")), job("strict", put("FailJob")),
        job("grid", limits), job("wide", limits), job("done", """"backoffLimit":0"""), job("leaving", """"backoffLimit":0"""), job("train", """"backoffLimit":0"""),
      )
    assertEquals(listOf("import", "load", "late", "ignored", "strict", "grid", "wide", "unread"), Drain.jobs(pods).map { it.second })
    val told = Drain.withJobs(plan(pods), pods, jobs)
    assertEquals(
      mapOf("import" to JobCost.LAST, "load" to JobCost.TRY, "late" to JobCost.LAST, "strict" to JobCost.POLICY, "grid" to JobCost.INDEX, "wide" to JobCost.TRY),
      told.pods.mapNotNull { p -> p.cost?.let { p.name.removeSuffix("-x") to it } }.toMap(),
    )
    assertEquals(3, told.failingJobs)
  }

  @Test
  fun thePodsOfOneJobAreCountedTogether() {
    fun working(job: String, name: String) =
      json("""{"metadata":{"name":"$name","namespace":"shop","uid":"u-$name","ownerReferences":[{"apiVersion":"batch/v1","kind":"Job","name":"$job","controller":true}]},"spec":{"nodeName":"n1"},"status":{"phase":"Running"}}""")
    fun costs(spec: String): List<JobCost?> {
      val pods = listOf(working("import", "import-1"), working("import", "import-2"), working("other", "other-1"))
      val jobs = listOf("import", "other").map { json("""{"metadata":{"name":"$it","namespace":"shop"},"spec":{$spec},"status":{"active":2}}""") }
      return Drain.withJobs(plan(pods), pods, jobs).pods.sortedBy { it.name }.map { it.cost }
    }
    assertEquals("two pods for one try", listOf(JobCost.LAST, JobCost.LAST, JobCost.TRY), costs(""""backoffLimit":1"""))
    assertEquals(listOf(JobCost.TRY, JobCost.TRY, JobCost.TRY), costs(""""backoffLimit":2"""))
    val ignored = """"podFailurePolicy":{"rules":[{"action":"Ignore","onPodConditions":[{"type":"DisruptionTarget"}]}]}"""
    assertEquals("none is counted", listOf(null, null, null), costs(""""backoffLimit":0,$ignored"""))
  }

  @Test
  fun thePlanTellsWhatIsToBePlacedAgainAndWhere() {
    fun with(name: String, cordoned: Boolean = false, pool: String = "a") =
      json("""{"metadata":{"name":"$name","labels":{"pool":"$pool"}},"spec":{"unschedulable":$cordoned},"status":{"allocatable":{"cpu":"3900m","memory":"2Ki","pods":"110"},"conditions":[{"type":"Ready","status":"True"}]}}""")
    val asks = ""","containers":[{"name":"c","resources":{"requests":{"cpu":"500m","memory":"1Ki"}}}]"""
    val nodes = listOf(with("n1"), with("n2"), with("n3", cordoned = true), with("n4", pool = "b"))
    val pods =
      listOf(
        pod("web", extra = asks),
        pod("db", extra = ""","nodeSelector":{"pool":"b"}"""),
        pod("lost", extra = ""","nodeSelector":{"pool":"c"}"""),
        pod("done", phase = "Succeeded"),
        pod("cni", owner = "DaemonSet"),
        pod("lonely", owner = null),
      )
    val plan = plan(pods, nodes = nodes)
    assertEquals(setOf(ToPlace(mapOf("cpu" to 0.5, "memory" to 1024.0, "pods" to 1.0), listOf("n2", "n4")), ToPlace(mapOf("pods" to 1.0), listOf("n4"))), plan.toPlace.toSet())
    assertEquals(2, plan.toPlace.size)
    assertEquals(setOf("n2", "n4"), plan.rooms.keys)
    assertEquals(mapOf("cpu" to 3.9, "memory" to 2048.0, "pods" to 110.0), plan.rooms["n2"])
    assertEquals("the nodes were not read", emptyList<ToPlace>(), plan(pods).toPlace)
  }

  @Test
  fun thePlanSaysHowManyPodsHaveNowhereElseToRun() {
    val nodes = listOf(node("n1"), node("n2"))
    val held = pod("db-0", extra = ""","nodeSelector":{"disk":"fast"}""")
    assertEquals(null, plan(listOf(pod("web-1")), nodes = nodes).stranded?.en())
    assertEquals("1 pod has no other node to run on: it stays Pending until this node is uncordoned.", plan(listOf(pod("web-1"), held), nodes = nodes).stranded?.en())
    val closed = listOf(node("n1"), node("n2", cordoned = true))
    assertEquals(true, plan(listOf(pod("web-1")), nodes = closed).stranded?.en()?.startsWith("No other node is Ready, uncordoned"))
    assertEquals("nothing to evict", null, plan(listOf(pod("proxy", owner = "DaemonSet")), nodes = closed).stranded?.en())
    assertEquals("the nodes were not read", null, plan(listOf(held)).stranded?.en())
  }

  @Test
  fun aNodeTaintedAgainstThePodsToEvictCannotTakeThem() {
    fun taint(key: String, effect: String, value: String? = null) = """[{"key":"$key"${value?.let { ""","value":"$it"""" }.orEmpty()},"effect":"$effect"}]"""
    val nodes =
      listOf(
        node("n1"),
        node("cp", taints = taint("node-role.kubernetes.io/control-plane", "NoSchedule")),
        node("db", taints = taint("dedicated", "NoSchedule", "db")),
        node("gpu", taints = taint("gpu", "NoExecute")),
        node("soft", taints = taint("spot", "PreferNoSchedule")),
      )
    assertEquals(1, plan(listOf(pod("web-1")), nodes = nodes).otherNodes)
    val db = pod("db-1", extra = ""","tolerations":[{"key":"dedicated","operator":"Equal","value":"db","effect":"NoSchedule"}]""")
    assertEquals(2, plan(listOf(pod("web-1"), db), nodes = nodes).otherNodes)
    val wrongValue = pod("db-2", extra = ""","tolerations":[{"key":"dedicated","value":"cache"}]""")
    assertEquals(1, plan(listOf(wrongValue), nodes = nodes).otherNodes)
    val everywhere = pod("agent-1", extra = ""","tolerations":[{"operator":"Exists"}]""")
    assertEquals(4, plan(listOf(everywhere), nodes = nodes).otherNodes)
    // What a DaemonSet's or a static pod tolerates says nothing of where the evicted pods can go.
    val daemon = pod("ds-1", owner = "DaemonSet", extra = ""","tolerations":[{"operator":"Exists"}]""")
    assertEquals(1, plan(listOf(pod("web-1"), daemon), nodes = nodes).otherNodes)
  }
}
