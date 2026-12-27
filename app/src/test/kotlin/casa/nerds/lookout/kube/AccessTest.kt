package casa.nerds.lookout.kube

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AccessTest {

  private val server = MockWebServer()

  /** Every request the API server got, as `METHOD target`, reviews aside. */
  private val asked = CopyOnWriteArrayList<String>()

  /** The reviews the API server got, by their kind. */
  private val reviews = CopyOnWriteArrayList<String>()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun client(vararg namespaces: String) = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { namespaces.toList() }

  private val forbidden = MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"pods is forbidden"}""")

  private fun podTable(vararg names: String) =
    """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"Age"},{"name":"IP"},{"name":"Node"}],"rows":[""" +
      names.joinToString(",") { """{"cells":["$it","1/1","Running","0","1h","10.0.0.1","n1"],"object":{"metadata":{"name":"$it","namespace":"${it.substringBefore('-')}"}}}""" } +
      "]}"

  /**
   * An API server for credentials bound to the namespaces `media` and `shop`: reviews answer
   * [allowedEverywhere] for a list across the cluster and [rules] for a namespace, lists across
   * the cluster are refused, and [answer] gives the rest.
   */
  private fun serve(allowedEverywhere: Boolean = false, reviewsWork: Boolean = true, rules: String = """{"status":{"incomplete":true,"resourceRules":[]}}""", answer: (String) -> MockResponse?) {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val target = request.target
          if (target.startsWith("/apis/authorization.k8s.io/")) {
            reviews += target.substringAfterLast('/')
            return when {
              !reviewsWork -> MockResponse(code = 500, body = "down")
              target.endsWith("selfsubjectaccessreviews") -> MockResponse(body = """{"status":{"allowed":$allowedEverywhere}}""")
              else -> MockResponse(body = rules)
            }
          }
          asked += "${request.method} $target"
          return answer(target) ?: forbidden
        }
      }
  }

  @Test
  fun aRulesReviewTellsWhatANamespaceLetsList() {
    val rules =
      NamespaceRules.parse(
        """{"kind":"SelfSubjectRulesReview","status":{"incomplete":false,"nonResourceRules":[{"verbs":["get"],"nonResourceURLs":["/version"]}],"resourceRules":[
          {"verbs":["get","list","watch"],"apiGroups":[""],"resources":["pods","events"]},
          {"verbs":["*"],"apiGroups":["apps"],"resources":["*"]},
          {"verbs":["get"],"apiGroups":[""],"resources":["secrets"]},
          {"verbs":["list"],"apiGroups":[""],"resources":["configmaps"],"resourceNames":["one"]},
          {"verbs":["create"],"apiGroups":["authorization.k8s.io"],"resources":["selfsubjectaccessreviews"]}]}}"""
      )
    assertFalse(rules.incomplete)
    assertTrue(rules.mayList(Listed.PODS))
    assertTrue(rules.mayList(Listed.EVENTS))
    assertTrue(rules.mayList(Listed("apps", "deployments")))
    assertFalse("get alone is not a list", rules.mayList(Listed("", "secrets")))
    assertFalse("a rule on named objects does not list them all", rules.mayList(Listed("", "configmaps")))
    assertFalse(rules.mayList(Listed.JOBS))
  }

  @Test
  fun rulesTheServerCouldNotTellInFullLeaveEveryListToBeTried() {
    val rules = NamespaceRules.parse("""{"status":{"incomplete":true,"resourceRules":[{"verbs":["list"],"apiGroups":[""],"resources":["pods"]}]}}""")
    assertTrue(rules.mayList(Listed.JOBS))
    assertTrue(NamespaceRules.parse("{}").rules.isEmpty())
  }

  private fun rules(vararg rules: String, incomplete: Boolean = false) = NamespaceRules.parse("""{"status":{"incomplete":$incomplete,"resourceRules":[${rules.joinToString(",")}]}}""")

  private val reads = """{"verbs":["get","list","watch"],"apiGroups":["","apps"],"resources":["pods","deployments"]}"""

  /** What every account may do: ask about itself. */
  private val reviewsItself = """{"verbs":["create"],"apiGroups":["authorization.k8s.io"],"resources":["selfsubjectaccessreviews","selfsubjectrulesreviews"]},
    {"verbs":["create"],"apiGroups":["authentication.k8s.io"],"resources":["selfsubjectreviews"]}"""

  @Test
  fun rulesThatOnlyReadLetNothingBeChanged() {
    assertFalse(rules(reads, reviewsItself).mayWrite)
    assertFalse(rules().mayWrite)
  }

  @Test
  fun oneRuleThatWritesLetsSomethingBeChanged() {
    assertTrue(rules(reads, """{"verbs":["create"],"apiGroups":[""],"resources":["pods/exec"]}""").mayWrite)
    assertTrue(rules(reads, """{"verbs":["patch"],"apiGroups":["apps"],"resources":["deployments"],"resourceNames":["web"]}""").mayWrite)
    assertTrue(rules("""{"verbs":["*"],"apiGroups":["*"],"resources":["*"]}""").mayWrite)
    assertTrue("rules not all told may hide one that writes", rules(reads, incomplete = true).mayWrite)
  }

  @Test
  fun eachChangeAsksForItsOwnRight() {
    val team = rules(reads, """{"verbs":["create"],"apiGroups":[""],"resources":["pods/exec"]}""", """{"verbs":["delete"],"apiGroups":[""],"resources":["pods"]}""", """{"verbs":["patch"],"apiGroups":["apps"],"resources":["deployments"],"resourceNames":["web"]}""")
    val web = "/apis/apps/v1/namespaces/shop/deployments/web"
    assertTrue(team.allows(Right.of(WriteAction.Restart("Deployment", "shop", "web"), web)!!))
    assertFalse("another object", team.allows(Right.on("/apis/apps/v1/namespaces/shop/deployments/api")!!))
    assertFalse(team.allows(Right.of(WriteAction.Scale("Deployment", "shop", "web", 1, 2), web)!!))
    assertFalse(team.allows(Right.on(web, "delete")!!))
    assertTrue(team.allows(Right.on("/api/v1/namespaces/shop/pods/web-1", "delete")!!))
    assertTrue(Right.SHELL.any(team::allows))
    assertFalse(Right.FORWARD.any(team::allows))
    assertTrue(rules("""{"verbs":["*"],"apiGroups":["*"],"resources":["*"]}""").allows(Right.of(WriteAction.Scale("Deployment", "shop", "web", 1, 2), web)!!))
    assertTrue(rules("""{"verbs":["patch"],"apiGroups":["apps"],"resources":["*/scale"]}""").allows(Right.of(WriteAction.Scale("Deployment", "shop", "web", 1, 2), web)!!))
    assertTrue("rules not all told", rules(reads, incomplete = true).allows(Right.DEBUG))
  }

  @Test
  fun aNamespaceWhereNothingMayBeListedIsToldFromOneThatIsRead() {
    assertTrue(rules(reads).mayRead)
    assertFalse("what every account may do", rules(reviewsItself).mayRead)
    assertFalse("rights on the cluster's own kinds show in any namespace", rules("""{"verbs":["get","list"],"apiGroups":[""],"resources":["nodes","namespaces"]}""").mayRead)
    assertFalse("nothing to list", rules("""{"verbs":["get"],"apiGroups":[""],"resources":["pods"]}""").mayRead)
    assertTrue("a kind of its own", rules("""{"verbs":["list"],"apiGroups":["example.com"],"resources":["widgets"]}""").mayRead)
    assertTrue(rules(incomplete = true).mayRead)
  }

  @Test
  fun aNamespaceIsAskedAgainWhenItIsAdded() = runTest {
    serve(rules = """{"status":{"incomplete":false,"resourceRules":[]}}""") { null }
    val access = client("shop").access
    assertFalse(access.mayRead("shpo"))
    serve(rules = """{"status":{"incomplete":false,"resourceRules":[$reads]}}""") { null }
    assertTrue(access.mayRead("shpo"))
  }

  @Test
  fun aRightIsReadFromThePathOfTheObject() {
    assertEquals(Right("patch", "", "namespaces", "shop"), Right.on("/api/v1/namespaces/shop"))
    assertEquals(Right("delete", "storage.k8s.io", "storageclasses", "fast"), Right.on("/apis/storage.k8s.io/v1/storageclasses/fast", "delete"))
    assertEquals(Right("patch", "apps", "deployments/scale", "web"), Right.on("/apis/apps/v1/namespaces/shop/deployments/web", sub = "scale"))
    assertNull(Right.on(""))
    assertNull(Right.on("/api/v1/nodes"))
  }

  @Test
  fun whatANamespaceLetsBeChangedIsAskedOnceAndLeftOpenWhenTheReviewFails() = runTest {
    serve(rules = """{"status":{"incomplete":false,"resourceRules":[$reads]}}""") { null }
    val kube = client("shop")
    assertFalse(kube.access.rules("shop").mayWrite)
    assertFalse("the first namespace read tells for the objects without one", kube.access.rules(null).mayWrite)
    assertEquals(listOf("selfsubjectrulesreviews"), reviews.toList())
    serve(reviewsWork = false) { null }
    assertTrue(client("shop").access.rules("shop").mayWrite)
  }

  @Test
  fun theApiServerSaysWhoTheCredentialsAreOnce() = runTest {
    serve { target -> if (target == "/apis/authentication.k8s.io/v1/selfsubjectreviews") MockResponse(body = """{"status":{"userInfo":{"username":"alice","groups":["ops"]}}}""") else null }
    val kube = client()
    assertEquals("alice", kube.access.user())
    assertEquals("alice", kube.access.user())
    assertEquals(listOf("POST /apis/authentication.k8s.io/v1/selfsubjectreviews"), asked.toList())
  }

  @Test
  fun anApiServerThatDoesNotSayWhoIsNotAskedAgain() = runTest {
    serve { null }
    val kube = client()
    assertNull(kube.access.user())
    assertNull(kube.access.user())
    assertEquals(1, asked.size)
  }

  @Test
  fun aBusyApiServerIsAskedWhoAgain() = runTest {
    for (code in listOf(429, 503)) {
      asked.clear()
      var busy = true
      serve { target -> if (!target.endsWith("/selfsubjectreviews")) null else if (busy) MockResponse(code = code) else MockResponse(body = """{"status":{"userInfo":{"username":"alice"}}}""") }
      val kube = client()
      assertNull(kube.access.user())
      busy = false
      assertEquals("$code", "alice", kube.access.user())
      assertEquals(2, asked.size)
    }
  }

  @Test
  fun aListAllowedAcrossTheClusterIsReadOnceAndNoNamespaceIsAsked() = runTest {
    serve(allowedEverywhere = true) { target -> if (target.startsWith("/api/v1/pods?")) MockResponse(body = podTable("media-a", "shop-b")) else null }
    val kube = client("media")
    assertEquals(listOf("media-a", "shop-b"), kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) }.map { it.name })
    assertEquals(listOf("GET /api/v1/pods?includeObject=Metadata&resourceVersion=0"), asked.toList())
    assertEquals("one access review per list asked first, no rules review", List(Listed.ASKED_FIRST.size) { "selfsubjectaccessreviews" }, reviews.toList())
    assertEquals(AccessView(everyNamespace = true, namespaces = listOf("media"), nodes = true), kube.access.view())
  }

  @Test
  fun aLineThatCouldHaveEndedAsksWhichPodsDid() = runTest {
    val head = """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"Age"},{"name":"IP"},{"name":"Node"}],"rows":["""
    fun row(name: String, status: String) = """{"cells":["$name","0/1","$status","0","1d","10.0.0.5","w1"],"object":{"metadata":{"name":"$name","namespace":"shop","ownerReferences":[{"kind":"ReplicaSet","name":"web-7f9","controller":true}]}}}"""
    serve(allowedEverywhere = true) { target ->
      when {
        "status.phase" in target -> MockResponse(body = head + row("old", "Error") + "]}")
        target.startsWith("/api/v1/pods?") -> MockResponse(body = head + row("old", "Error") + "," + row("crashed", "Error") + "]}")
        else -> null
      }
    }
    val kube = client("shop")
    assertEquals(listOf(true, false), kube.podLines().map { it.ended })
    assertEquals("the pods, then those that ended", 2, asked.count { "/pods?" in it })
  }

  @Test
  fun withNothingStoppedThePodsAreAskedOnce() = runTest {
    serve(allowedEverywhere = true) { target -> if (target.startsWith("/api/v1/pods?")) MockResponse(body = podTable("a", "b")) else null }
    assertEquals(2, client("shop").podLines().size)
    assertEquals(1, asked.count { "/pods?" in it })
  }

  @Test
  fun aListRefusedByTheReviewIsReadInEachNamespaceAndMerged() = runTest {
    serve { target ->
      when {
        target.startsWith("/api/v1/namespaces/media/pods?") -> MockResponse(body = podTable("media-a", "media-b"))
        target.startsWith("/api/v1/namespaces/shop/pods?") -> MockResponse(body = podTable("shop-c"))
        else -> null
      }
    }
    val kube = client("media", "shop")
    val pods = kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) }
    assertEquals(listOf("media/media-a", "media/media-b", "shop/shop-c"), pods.map { "${it.namespace}/${it.name}" })
    assertEquals("the review said no: the cluster-wide list is never sent", setOf("GET /api/v1/namespaces/media/pods?includeObject=Metadata&resourceVersion=0", "GET /api/v1/namespaces/shop/pods?includeObject=Metadata&resourceVersion=0"), asked.toSet())
    assertEquals(AccessView(everyNamespace = false, namespaces = listOf("media", "shop"), nodes = false, refused = Listed.ASKED_FIRST.toSet()), kube.access.view())
    assertFalse("both namespaces gave it", kube.access.view().missing(Listed.PODS))
    assertTrue(kube.access.view().missing(Listed.NODES))
  }

  @Test
  fun a403OnTheWholeListFallsBackToTheNamespacesAndIsRemembered() = runTest {
    // The reviews fail, so only the 403 tells.
    serve(reviewsWork = false) { target -> if (target.startsWith("/apis/batch/v1/namespaces/media/jobs")) MockResponse(body = """{"items":[{"metadata":{"namespace":"media","name":"run-1","ownerReferences":[{"kind":"CronJob","name":"run"}]}}]}""") else null }
    val kube = client("media", "shop")
    suspend fun read() = kube.access.perScope(Listed.JOBS) { kube.jobRuns(it).cronJobs }
    assertEquals("shop refuses the list and is left out", mapOf("media" to mapOf(("media" to "run-1") to "run")), read())
    assertEquals("GET /apis/batch/v1/jobs?resourceVersion=0", asked.first())
    asked.clear()
    read()
    assertEquals("the refusal is kept with the connection", setOf("GET /apis/batch/v1/namespaces/media/jobs?resourceVersion=0", "GET /apis/batch/v1/namespaces/shop/jobs?resourceVersion=0"), asked.toSet())
  }

  @Test
  fun aNamespaceWhoseRulesDoNotAllowTheListIsNotAsked() = runTest {
    serve(rules = """{"status":{"incomplete":false,"resourceRules":[{"verbs":["list"],"apiGroups":[""],"resources":["pods"]}]}}""") { target ->
      if (target.startsWith("/api/v1/namespaces/media/pods?")) MockResponse(body = podTable("media-a")) else null
    }
    val kube = client("media")
    assertEquals(1, kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) }.size)
    val refused = runCatching { kube.access.list(Listed("", "secrets")) { kube.listMetadata(ResourceTypes.forKind("Secret")!!, it) } }.exceptionOrNull()
    assertEquals("no namespace may list secrets: refused, not empty", Listed("", "secrets"), (refused as ListRefusedException).what)
    // Whether pods were tried across the cluster first depends on the access review answering in
    // time, which a loaded host does not promise; the secrets are what this test is about.
    val secrets = asked.filter { "secrets" in it }
    assertEquals("secrets are tried across the cluster once, then not in a namespace whose rules leave them out", listOf("GET /api/v1/secrets?resourceVersion=0"), secrets)
    assertTrue(asked.contains("GET /api/v1/namespaces/media/pods?includeObject=Metadata&resourceVersion=0"))
    assertEquals("one rules review per namespace", 1, reviews.count { it == "selfsubjectrulesreviews" })
  }

  @Test
  fun nodesTheCredentialsMayNotListAreRefusedNotEmpty() = runTest {
    serve { null }
    val kube = client("media")
    val e = runCatching { kube.access.list(Listed.NODES) { kube.listNodes().items } }.exceptionOrNull()
    assertEquals(Listed.NODES, (e as ListRefusedException).what)
    assertEquals(FailureKind.FORBIDDEN, ReadFailure.of(e).kind)
    assertEquals("no node list is sent, and none per namespace", emptyList<String>(), asked.toList())
  }

  @Test
  fun aClusterWideListRefusedWithA403IsRefusedNotEmpty() = runTest {
    // The review cannot tell: the list is tried, and its 403 is what the cluster says.
    serve(reviewsWork = false) { null }
    val kube = client("media")
    val e = runCatching { kube.access.list(Listed.NODES) { kube.listNodes().items } }.exceptionOrNull()
    assertTrue(e is ListRefusedException)
    assertEquals(listOf("GET /api/v1/nodes"), asked.map { it.substringBefore('?') })
  }

  @Test
  fun aListEveryNamespaceRefusesIsRefusedNotEmpty() = runTest {
    serve { null }
    val kube = client("media", "shop")
    val e = runCatching { kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) } }.exceptionOrNull()
    assertEquals(Listed.PODS, (e as ListRefusedException).what)
    assertTrue(kube.access.view().missing(Listed.PODS))
  }

  @Test
  fun credentialsWithoutANamespaceAreRefusedEveryNamespacedList() = runTest {
    serve { null }
    val kube = client()
    assertTrue(runCatching { kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) } }.exceptionOrNull() is ListRefusedException)
    assertEquals(AccessView(everyNamespace = false, namespaces = emptyList(), nodes = false, refused = Listed.ASKED_FIRST.toSet()), kube.access.view())
  }

  /**
   * An API server for an account that lists nothing across the cluster: [rules] are those of
   * `default`, whose pods [listsDefault] lets list, and the namespace `shop` is read whole.
   */
  private fun serveDefault(rules: String, listsDefault: Boolean) {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val target = request.target
          val inDefault = request.body?.utf8().orEmpty().contains("\"namespace\":\"default\"")
          return when {
            target.endsWith("selfsubjectaccessreviews") -> MockResponse(body = """{"status":{"allowed":${inDefault && listsDefault}}}""").also { if (inDefault) reviews += "pods of default" }
            target.endsWith("selfsubjectrulesreviews") -> MockResponse(body = if (inDefault) """{"status":$rules}""" else """{"status":{"incomplete":false,"resourceRules":[$reads]}}""")
            target.startsWith("/api/v1/namespaces/default/pods?") && listsDefault -> MockResponse(body = podTable("default-a"))
            target.startsWith("/api/v1/namespaces/shop/pods?") -> MockResponse(body = podTable("shop-b"))
            else -> forbidden
          }
        }
      }
  }

  private fun unnamed(vararg added: String) = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient(), home = "default", named = false) { added.toList() }

  private suspend fun KubeClient.podNames(): List<String> = access.list(Listed.PODS) { podSummaries(namespace = it) }.map { it.name }

  @Test
  fun aContextThatNamesNoNamespaceReadsDefaultAsKubectlDoes() = runTest {
    serveDefault("""{"incomplete":false,"resourceRules":[$reads]}""", listsDefault = true)
    val kube = unnamed("shop")
    assertEquals(listOf("default-a", "shop-b"), kube.podNames())
    val view = kube.access.view()
    assertEquals(listOf("default", "shop"), view.namespaces)
    assertTrue(view.byDefault)
  }

  @Test
  fun defaultIsLeftOutWhereNothingOfItMayBeRead() = runTest {
    // What every account may do in every namespace: ask about itself, and list the projects of OpenShift.
    serveDefault("""{"incomplete":false,"resourceRules":[$reviewsItself,{"verbs":["list"],"apiGroups":["project.openshift.io"],"resources":["projects"]}]}""", listsDefault = false)
    assertEquals(emptyList<String>(), unnamed().access.view().namespaces)
    val kube = unnamed("shop")
    assertEquals(listOf("shop-b"), kube.podNames())
    assertFalse("not a refusal in part: default was not to be read", Listed.PODS in kube.access.view().inPart)
    assertFalse(kube.access.view().byDefault)
  }

  @Test
  fun aRightGivenAcrossTheClusterDoesNotBringDefault() = runTest {
    // The rules of any namespace hold it, and the list is read across the cluster already.
    serveDefault("""{"incomplete":false,"resourceRules":[$reviewsItself,{"verbs":["list"],"apiGroups":[""],"resources":["services"]}]}""", listsDefault = false)
    val kube = unnamed("shop")
    assertEquals(listOf("shop-b"), kube.podNames())
    assertEquals(listOf("shop"), kube.access.view().namespaces)
    assertFalse(Listed.PODS in kube.access.view().inPart)
  }

  @Test
  fun aNamespaceOfTheContextThatLetsNothingBeReadIsTold() = runTest {
    serveDefault("""{"incomplete":false,"resourceRules":[$reviewsItself]}""", listsDefault = false)
    assertEquals(setOf("default"), client("default", "shop").access.view().closed)
    // A right given across the cluster, which the rules of any namespace hold, opens none.
    serveDefault("""{"incomplete":false,"resourceRules":[{"verbs":["list"],"apiGroups":[""],"resources":["services"]}]}""", listsDefault = false)
    assertEquals(setOf("default"), client("default").access.view().closed)
    // Rules that are not all told: its pods are asked about.
    val open = """{"incomplete":true,"resourceRules":[$reviewsItself]}"""
    serveDefault(open, listsDefault = false)
    assertEquals(setOf("default"), client("default").access.view().closed)
    serveDefault(open, listsDefault = true)
    assertEquals(emptySet<String>(), client("default").access.view().closed)
  }

  @Test
  fun aNamespaceOfTheContextThatGivesNothingIsNoPartMissingOnceAnotherIsRead() = runTest {
    serveDefault("""{"incomplete":false,"resourceRules":[$reviewsItself]}""", listsDefault = false)
    fun home(vararg added: String) = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient(), home = "default") { added.toList() }
    val kube = home("shop")
    assertEquals(listOf("shop-b"), kube.podNames())
    val view = kube.access.view()
    assertEquals(listOf("default", "shop"), view.namespaces)
    assertEquals("default", view.aside)
    assertFalse(view.missing(Listed.PODS))
    // One the person added and that gives nothing is told.
    val added = client("shop", "default")
    assertEquals(listOf("shop-b"), added.podNames())
    assertTrue(added.access.view().missing(Listed.PODS))
    assertNull("nothing else to read", home().access.view().aside)
  }

  @Test
  fun rulesNotAllToldHaveThePodsOfDefaultAskedAboutOnce() = runTest {
    val open = """{"incomplete":true,"resourceRules":[$reviewsItself]}"""
    serveDefault(open, listsDefault = false)
    val refused = unnamed()
    assertEquals(emptyList<String>(), refused.access.view().namespaces)
    assertEquals(emptyList<String>(), refused.access.view().namespaces)
    assertEquals(listOf("pods of default"), reviews.toList())
    serveDefault(open, listsDefault = true)
    assertEquals(listOf("default"), unnamed().access.view().namespaces)
  }

  @Test
  fun aContextThatNamesItsNamespaceIsNotGivenDefault() = runTest {
    serveDefault("""{"incomplete":false,"resourceRules":[$reads]}""", listsDefault = true)
    assertEquals(listOf("shop"), client("shop").access.view().namespaces)
  }

  @Test
  fun anAnonymousRefusalLearnedFromAReviewIsStillACredentialsProblem() = runTest {
    // The review says no, so no list across the cluster is sent: each namespace answers that no credentials reached it.
    serve { MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"pods is forbidden: User \"system:anonymous\" cannot list resource \"pods\" in API group \"\" in the namespace \"media\""}""") }
    val kube = client("media", "shop")
    val e = runCatching { kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) } }.exceptionOrNull()
    assertTrue(e is ListRefusedException)
    assertEquals(FailureKind.CREDENTIALS, ReadFailure.of(e!!).kind)
  }

  @Test
  fun anAccessThatLearnedNothingIsNotToldAsFullAccess() = runTest {
    // Offline, or reviews not served and no list sent yet: nothing says what may be read, so nothing is claimed.
    serve(reviewsWork = false) { MockResponse(body = podTable("media-web")) }
    val kube = client("media")
    assertTrue(runCatching { kube.access.view() }.isFailure)
    kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) }
    assertEquals(AccessView(everyNamespace = true, namespaces = listOf("media"), nodes = true), kube.access.view())
  }

  @Test
  fun anotherFailureThanA403IsThrown() = runTest {
    serve(allowedEverywhere = true) { MockResponse(code = 500, body = """{"kind":"Status","code":500,"message":"etcd is down"}""") }
    val kube = client("media")
    val e = assertThrows(KubeApiException::class.java) { kotlinx.coroutines.runBlocking { kube.access.list(Listed.PODS) { kube.podSummaries(namespace = it) } } }
    assertEquals(500, e.code)
  }

  @Test
  fun eventsAreListedPerNamespaceWithTheVersionOfEachList() = runTest {
    serve { target ->
      when (target) {
        "/api/v1/namespaces/media/events?limit=500" -> MockResponse(body = """{"metadata":{"resourceVersion":"7"},"items":[{"metadata":{"name":"e1","namespace":"media","uid":"u1"}}]}""")
        "/api/v1/namespaces/shop/events?limit=500" -> MockResponse(body = """{"metadata":{"resourceVersion":"9"},"items":[]}""")
        else -> null
      }
    }
    val kube = client("media", "shop")
    val lists = kube.access.perScope(Listed.EVENTS) { kube.listEvents(it) }
    assertEquals(mapOf("media" to "7", "shop" to "9"), lists.mapValues { it.value.metadata.resourceVersion })
    assertEquals(listOf("u1"), lists.values.flatMap { it.items }.map { it.metadata.uid })
  }

  @Test
  fun aNamespaceNameIsADnsLabel() {
    assertTrue(Access.isNamespaceName("lookout-scoped"))
    assertTrue(Access.isNamespaceName("a"))
    assertFalse(Access.isNamespaceName(""))
    assertFalse(Access.isNamespaceName("Media"))
    assertFalse(Access.isNamespaceName("-media"))
    assertFalse(Access.isNamespaceName("a,b"))
    assertFalse(Access.isNamespaceName("a".repeat(64)))
  }

  @Test
  fun aRefusalIsAskedAgainAfterAWhileAndForgottenOnceTheListIsAllowed() = runTest {
    var now = 0L
    var starting = true
    // An API server that starts refuses everything for a moment, reviews included.
    serve(reviewsWork = false) { target -> if (!starting && target.startsWith("/api/v1/pods?")) MockResponse(body = podTable("media-a", "shop-b")) else null }
    val access = Access(server.url("").toString().trimEnd('/'), OkHttpClient(), clock = { now }) { listOf("media") }
    val kube = client("media")
    suspend fun pods() = runCatching { access.list(Listed.PODS) { kube.podSummaries(namespace = it) }.map { it.name } }.getOrNull()
    fun wholeLists() = asked.count { it.startsWith("GET /api/v1/pods?") }
    assertEquals(null, pods())
    now += Access.ASK_AGAIN_FIRST - 1
    assertEquals(null, pods())
    assertEquals("not asked across the cluster before its time", 1, wholeLists())
    now += 1
    assertEquals(null, pods())
    assertEquals(2, wholeLists())
    // Refused twice: it holds for twice as long.
    now += Access.ASK_AGAIN_FIRST
    pods()
    assertEquals(2, wholeLists())
    assertFalse(access.view().everyNamespace)
    starting = false
    now += Access.ASK_AGAIN_FIRST
    assertEquals(listOf("media-a", "shop-b"), pods())
    assertEquals(AccessView(everyNamespace = true, namespaces = listOf("media"), nodes = true), access.view())
  }

  @Test
  fun theRulesOfANamespaceAreAskedAgainToo() = runTest {
    var now = 0L
    var granted = false
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          when {
            request.target.endsWith("selfsubjectrulesreviews") -> MockResponse(body = """{"status":{"incomplete":false,"resourceRules":[${if (granted) """{"verbs":["list"],"apiGroups":[""],"resources":["pods"]}""" else ""}]}}""")
            granted && request.target.startsWith("/api/v1/namespaces/media/pods?") -> MockResponse(body = podTable("media-a"))
            else -> forbidden
          }
      }
    val access = Access(server.url("").toString().trimEnd('/'), OkHttpClient(), clock = { now }) { listOf("media") }
    val kube = client("media")
    suspend fun pods() = runCatching { access.list(Listed.PODS) { kube.podSummaries(namespace = it) }.map { it.name } }.getOrNull()
    assertEquals(null, pods())
    granted = true
    assertEquals("the rules read a moment ago still hold", null, pods())
    now += Access.ASK_AGAIN_MOST
    assertEquals(listOf("media-a"), pods())
  }
}
