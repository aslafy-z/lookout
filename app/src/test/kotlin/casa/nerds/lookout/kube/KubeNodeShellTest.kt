package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KubeNodeShellTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  // A loaded build machine (other Gradle builds in parallel) can be slower than OkHttp's 10 s default.
  private val http = OkHttpClient.Builder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()

  private fun shell() = KubeNodeShell(server.url("").toString().trimEnd('/'), http)

  private fun json(text: String): JsonObject = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun body(name: String = "lookout-node-worker-1-ab12c", namespace: String = "default", node: String = "worker-1", image: String = "busybox:stable") =
    json(KubeNodeShell.pod(name, namespace, node, image))

  @Test
  fun theNameCarriesTheNodeAndFiveRandomCharacters() {
    assertEquals("lookout-node-worker-1-ab12c", KubeNodeShell.name("worker-1", "ab12c"))
    assertTrue(Regex("[a-z0-9]{5}").matches(KubeNodeShell.newSuffix()))
  }

  @Test
  fun aLongNodeNameIsCutToKeepTheNameWithin63Characters() {
    val node = "ip-10-0-12-34.eu-west-3.compute.internal.some-very-long-cluster-domain.example"
    val name = KubeNodeShell.name(node, "ab12c")
    assertEquals(63, name.length)
    assertEquals("lookout-node-" + node.take(44) + "-ab12c", name)
  }

  @Test
  fun aCutThatEndsOnADotStaysAValidName() {
    // 43 characters, then a dot where the cut falls.
    val name = KubeNodeShell.name("a".repeat(43) + ".example.com", "ab12c")
    assertEquals("lookout-node-" + "a".repeat(43) + "-ab12c", name)
  }

  @Test
  fun thePodIsPinnedToTheNodeInItsNamespaces() {
    val pod = body()
    val spec = pod["spec"]!!.jsonObject
    assertEquals("Pod", pod["kind"]!!.jsonPrimitive.content)
    assertEquals("lookout-node-worker-1-ab12c", pod["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    assertEquals("default", pod["metadata"]!!.jsonObject["namespace"]!!.jsonPrimitive.content)
    assertEquals("worker-1", spec["nodeName"]!!.jsonPrimitive.content)
    assertEquals(JsonPrimitive(true), spec["hostPID"])
    assertEquals(JsonPrimitive(true), spec["hostNetwork"])
    assertEquals(JsonPrimitive(true), spec["hostIPC"])
    assertEquals("Never", spec["restartPolicy"]!!.jsonPrimitive.content)
    assertEquals(JsonPrimitive(3600), spec["activeDeadlineSeconds"])
  }

  @Test
  fun theContainerIsPrivilegedSleepsAnHourAndMountsTheHostRoot() {
    val spec = body(image = "alpine:3.22")["spec"]!!.jsonObject
    val container = spec["containers"]!!.jsonArray.single().jsonObject
    assertEquals("shell", container["name"]!!.jsonPrimitive.content)
    assertEquals("alpine:3.22", container["image"]!!.jsonPrimitive.content)
    assertEquals(listOf("sleep", "3600"), container["command"]!!.jsonArray.map { it.jsonPrimitive.content })
    assertEquals(JsonPrimitive(true), container["securityContext"]!!.jsonObject["privileged"])
    val mount = container["volumeMounts"]!!.jsonArray.single().jsonObject
    val volume = spec["volumes"]!!.jsonArray.single().jsonObject
    assertEquals("/host", mount["mountPath"]!!.jsonPrimitive.content)
    assertEquals(mount["name"], volume["name"])
    assertEquals("/", volume["hostPath"]!!.jsonObject["path"]!!.jsonPrimitive.content)
  }

  @Test
  fun thePodCarriesTheLabelThatMarksItAsLookouts() {
    assertEquals(setOf("lookout.nerds.casa/node-shell"), body()["metadata"]!!.jsonObject["labels"]!!.jsonObject.keys)
    assertTrue(KubeNodeShell.owned(body()))
  }

  @Test
  fun aPodWithTheLabelOfOlderBuildsIsLookoutsToo() {
    assertTrue(KubeNodeShell.owned(json("""{"metadata":{"name":"lookout-node-worker-1-ab12c","labels":{"lookout.casa.nerds/node-shell":"true"}}}""")))
  }

  @Test
  fun oneTolerationWithoutAKeyToleratesEveryTaint() {
    val tolerations = KubeNodeShell.tolerations()
    assertEquals(mapOf("operator" to JsonPrimitive("Exists")), tolerations.single().jsonObject.toMap())
    assertEquals(tolerations, body()["spec"]!!.jsonObject["tolerations"])
  }

  @Test
  fun aPodWithoutTheLabelIsNotLookouts() {
    assertFalse(KubeNodeShell.owned(json("""{"metadata":{"name":"node-debugger-worker-1-x7k2p","labels":{"app":"debug"}}}""")))
    assertFalse(KubeNodeShell.owned(json("""{"metadata":{"name":"lookout-node-worker-1-ab12c"}}""")))
  }

  @Test
  fun deletingNamesThePodReadByItsUid() {
    val options = json(KubeNodeShell.deleteOptions(json("""{"metadata":{"name":"lookout-node-worker-1-ab12c","uid":"u-1","labels":{"lookout.nerds.casa/node-shell":"true"}}}""")))
    assertEquals("DeleteOptions", options["kind"]!!.jsonPrimitive.content)
    assertEquals("u-1", options["preconditions"]!!.jsonObject["uid"]!!.jsonPrimitive.content)
  }

  @Test
  fun aPodOfAnOlderBuildIsDeletedByItsUidToo() {
    val options = json(KubeNodeShell.deleteOptions(json("""{"metadata":{"name":"lookout-node-worker-1-ab12c","uid":"u-2","labels":{"lookout.casa.nerds/node-shell":"true"}}}""")))
    assertEquals("u-2", options["preconditions"]!!.jsonObject["uid"]!!.jsonPrimitive.content)
  }

  @Test
  fun deletingAPodLookoutDidNotCreateIsRefused() {
    val error = runCatching { KubeNodeShell.deleteOptions(json("""{"metadata":{"name":"lookout-node-worker-1-ab12c","uid":"u-1","labels":{"app":"x"}}}""")) }.exceptionOrNull()
    assertTrue(error is IllegalStateException)
    assertTrue(error!!.en().contains("lookout-node-worker-1-ab12c"))
  }

  @Test
  fun theListKeepsLookoutsPodsThatAreNotBeingDeletedOldestFirst() {
    val list =
      json(
        """
        {"items":[
          {"metadata":{"namespace":"default","name":"lookout-node-b-22222","creationTimestamp":"2026-12-06T10:00:00Z","labels":{"lookout.nerds.casa/node-shell":"true"}},"spec":{"nodeName":"b"},"status":{"phase":"Running"}},
          {"metadata":{"namespace":"kube-system","name":"lookout-node-a-11111","creationTimestamp":"2026-12-06T09:00:00Z","labels":{"lookout.casa.nerds/node-shell":"true"}},"spec":{"nodeName":"a"},"status":{"phase":"Succeeded"}},
          {"metadata":{"namespace":"default","name":"lookout-node-a-33333","deletionTimestamp":"2026-12-06T10:01:00Z","labels":{"lookout.nerds.casa/node-shell":"true"}},"spec":{"nodeName":"a"},"status":{"phase":"Running"}},
          {"metadata":{"namespace":"default","name":"someone-elses","labels":{"app":"x"}},"spec":{"nodeName":"a"},"status":{"phase":"Running"}}
        ]}
        """
      )
    val pods = KubeNodeShell.pods(list)
    assertEquals(listOf("lookout-node-a-11111", "lookout-node-b-22222"), pods.map { it.name })
    assertEquals(NodeShellPod("kube-system", "lookout-node-a-11111", "a", "Succeeded", "2026-12-06T09:00:00Z", built = false), pods.first())
    assertFalse(pods.first().running)
    assertTrue(pods.last().running)
  }

  @Test
  fun onlyAPodBuiltAsLookoutsIsOne() {
    assertTrue(KubeNodeShell.built(body()))
    assertFalse("another name", KubeNodeShell.built(body(name = "web-0")))
    for (part in listOf("\"hostPID\":true", "\"privileged\":true", "\"path\":\"/\"", "\"mountPath\":\"/host\"", "\"name\":\"shell\"")) {
      val text = body().toString()
      assertTrue(part, part in text)
      assertFalse(part, KubeNodeShell.built(json(text.replace(part, "\"other\":1"))))
    }
  }

  @Test
  fun aPodRunsOnceItsContainerDoes() {
    assertTrue(KubeNodeShell.state(json("""{"status":{"phase":"Running","containerStatuses":[{"name":"shell","state":{"running":{}}}]}}""")).running)
    assertEquals(NodeShellState(running = false), KubeNodeShell.state(json("""{"status":{"phase":"Pending"}}""")))
    assertEquals(NodeShellState(running = false), KubeNodeShell.state(json("""{"metadata":{}}""")))
  }

  @Test
  fun aPullFailureIsToldInPlainWordsThenTheKubeletsOwn() {
    val state =
      KubeNodeShell.state(json("""{"status":{"phase":"Pending","containerStatuses":[{"name":"shell","state":{"waiting":{"reason":"ErrImagePull","message":"failed to pull nope:1"}}}]}}"""))
    assertEquals(NodeShellState(running = false, reason = "ErrImagePull", message = "failed to pull nope:1"), state)
    assertEquals("The node cannot pull the image (ErrImagePull): failed to pull nope:1", KubeNodeShell.explain(state).en())
  }

  @Test
  fun aPodThatEndedSaysWhy() {
    val evicted = KubeNodeShell.state(json("""{"status":{"phase":"Failed","reason":"Evicted","message":"The node was low on resource: memory."}}"""))
    assertEquals(NodeShellState(running = false, ended = true, reason = "Evicted", message = "The node was low on resource: memory."), evicted)
    assertEquals("The node evicted the pod (Evicted): The node was low on resource: memory.", KubeNodeShell.explain(evicted).en())
    val done = KubeNodeShell.state(json("""{"status":{"phase":"Succeeded","containerStatuses":[{"name":"shell","state":{"terminated":{"reason":"Completed","exitCode":0}}}]}}"""))
    assertTrue(done.ended)
    assertEquals("The pod's command ended (Completed)", KubeNodeShell.explain(done).en())
    assertEquals("The pod stopped at once", KubeNodeShell.explain(NodeShellState(running = false, ended = true)).en())
  }

  @Test
  fun creatingPostsThePodAndCanDryRun() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    server.enqueue(MockResponse(body = "{}"))
    val sent = shell().create("kube-system", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = true)
    val dry = server.takeRequest()
    val posted = dry.body!!.utf8()
    assertEquals("POST", dry.method)
    assertEquals("/api/v1/namespaces/kube-system/pods?fieldManager=lookout&dryRun=All", dry.target)
    assertEquals(KubeNodeShell.pod("lookout-node-worker-1-ab12c", "kube-system", "worker-1", "busybox:stable"), posted)
    assertEquals(Sent("POST", "/api/v1/namespaces/kube-system/pods", posted), sent)
    shell().create("kube-system", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = false)
    assertEquals("/api/v1/namespaces/kube-system/pods?fieldManager=lookout", server.takeRequest().target)
  }

  @Test
  fun aRefusalByPodSecurityComesBackInTheApiServersWords() = runTest {
    val message = """pods "lookout-node-worker-1-ab12c" is forbidden: violates PodSecurity "restricted:latest": host namespaces, privileged"""
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":${JsonPrimitive(message)}}"""))
    val error = runCatching { shell().create("shell-restricted", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = true) }.exceptionOrNull()
    assertEquals(message, error!!.en())
  }

  @Test
  fun waitingEndsWhenThePodRuns() = runTest {
    server.enqueue(MockResponse(body = """{"status":{"phase":"Pending"}}"""))
    server.enqueue(MockResponse(body = """{"status":{"phase":"Running","containerStatuses":[{"name":"shell","state":{"running":{}}}]}}"""))
    shell().awaitRunning("default", "lookout-node-worker-1-ab12c")
    assertEquals("/api/v1/namespaces/default/pods/lookout-node-worker-1-ab12c", server.takeRequest().target)
    assertEquals(2, server.requestCount)
  }

  @Test
  fun waitingGoesOnThroughALookThatGotNoAnswer() = runTest {
    server.enqueue(MockResponse(code = 503, body = "{}"))
    server.enqueue(MockResponse(body = """{"status":{"phase":"Running","containerStatuses":[{"name":"shell","state":{"running":{}}}]}}"""))
    shell().awaitRunning("default", "lookout-node-worker-1-ab12c")
    assertEquals(2, server.requestCount)
  }

  @Test
  fun aPodThatEndedIsOverAndOneWhoseImageIsNotThereMayStillRun() = runTest {
    server.enqueue(MockResponse(body = """{"status":{"phase":"Failed","reason":"Evicted"}}"""))
    server.enqueue(MockResponse(body = """{"status":{"phase":"Pending","containerStatuses":[{"name":"shell","state":{"waiting":{"reason":"ErrImagePull"}}}]}}"""))
    fun over(end: Result<Unit>) = (end.exceptionOrNull() as NodeShellException).over
    assertTrue(over(runCatching { shell().awaitRunning("default", "lookout-node-worker-1-ab12c") }))
    assertFalse(over(runCatching { shell().awaitRunning("default", "lookout-node-worker-1-ab12c") }))
  }

  @Test
  fun waitingFailsWithWhyThePodCannotStart() = runTest {
    server.enqueue(MockResponse(body = """{"status":{"phase":"Pending","containerStatuses":[{"name":"shell","state":{"waiting":{"reason":"ImagePullBackOff","message":"Back-off pulling image"}}}]}}"""))
    val error = runCatching { shell().awaitRunning("default", "lookout-node-worker-1-ab12c") }.exceptionOrNull()
    assertTrue(error is NodeShellException)
    assertEquals("The node cannot pull the image (ImagePullBackOff): Back-off pulling image", error!!.en())
  }

  @Test
  fun listingAsksForEachLabelInEveryNamespace() = runTest {
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    assertEquals(emptyList<NodeShellPod>(), shell().list())
    assertEquals("/api/v1/pods?labelSelector=lookout.nerds.casa%2Fnode-shell", server.takeRequest().target)
    assertEquals("/api/v1/pods?labelSelector=lookout.casa.nerds%2Fnode-shell", server.takeRequest().target)
  }

  @Test
  fun theListJoinsThePodsOfBothLabelsAndNamesEachOnce() = runTest {
    val both = """{"metadata":{"namespace":"default","name":"lookout-node-a-22222","creationTimestamp":"2026-12-06T10:00:00Z","labels":{"lookout.nerds.casa/node-shell":"true","lookout.casa.nerds/node-shell":"true"}},"spec":{"nodeName":"a"},"status":{"phase":"Running"}}"""
    val old = """{"metadata":{"namespace":"default","name":"lookout-node-b-11111","creationTimestamp":"2026-12-06T09:00:00Z","labels":{"lookout.casa.nerds/node-shell":"true"}},"spec":{"nodeName":"b"},"status":{"phase":"Running"}}"""
    server.enqueue(MockResponse(body = """{"items":[$both]}"""))
    server.enqueue(MockResponse(body = """{"items":[$old,$both]}"""))
    assertEquals(listOf("lookout-node-b-11111", "lookout-node-a-22222"), shell().list().map { it.name })
  }
}
