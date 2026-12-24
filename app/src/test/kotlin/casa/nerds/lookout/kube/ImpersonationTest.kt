package casa.nerds.lookout.kube

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ImpersonationTest {
  private val server = MockWebServer()
  private val elsewhere = MockWebServer()

  @Before
  fun start() {
    server.start()
    elsewhere.start()
  }

  @After
  fun stop() {
    server.close()
    elsewhere.close()
  }

  private val alice = Impersonation("alice", listOf("devs", "oncall"), "42", mapOf("scopes" to listOf("view", "edit"), "example.com/team name" to listOf("a")))

  private fun context(impersonation: Impersonation) =
    ResolvedContext("lab", server.url("").toString().trimEnd('/'), caPem = null, insecureSkipTlsVerify = false, namespace = null, auth = Auth.Token("t"), impersonation = impersonation)

  private fun get(impersonation: Impersonation, path: String = "/api/v1/pods") =
    KubeTls.client(context(impersonation)).newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.code }

  @Test
  fun theHeadersOfClientGo() {
    assertEquals(
      listOf(
        "Impersonate-User" to "alice",
        "Impersonate-Group" to "devs",
        "Impersonate-Group" to "oncall",
        "Impersonate-Uid" to "42",
        "Impersonate-Extra-scopes" to "view",
        "Impersonate-Extra-scopes" to "edit",
        // A slash and a space are not token characters: escaped as client-go escapes them.
        "Impersonate-Extra-example.com%2Fteam%20name" to "a",
      ),
      alice.headers(),
    )
    assertEquals("a%25b", Impersonation.escapeKey("a%b"))
    assertEquals(emptyList<Pair<String, String>>(), Impersonation.NONE.headers())
  }

  @Test
  fun whoTheCredentialsAreIsAskedOfThemselves() = runTest {
    server.enqueue(MockResponse(body = """{"status":{"userInfo":{"username":"bob"}}}"""))
    assertEquals("bob", Access(server.url("").toString().trimEnd('/'), KubeTls.client(context(alice))) { emptyList() }.user())
    assertNull(server.takeRequest().headers[Impersonation.USER])
  }

  @Test
  fun groupsWithoutAUserAreRefusedByTheApiServer() {
    assertNull(alice.problem)
    assertNull(Impersonation.NONE.problem)
    assertEquals("Groups, a UID and extra fields need a user to act as.", Impersonation(groups = listOf("devs")).problem!!.en())
  }

  @Test
  fun cleanedDropsBlanks() {
    assertEquals(Impersonation("bob", listOf("a")), Impersonation(" bob ", listOf(" a", "", "a"), " ", mapOf(" " to listOf("x"), "k" to listOf(" "))).cleaned())
    assertTrue(Impersonation(" ", emptyList(), "").cleaned().empty)
  }

  @Test
  fun whatIsTypedRoundTrips() {
    val typed = Impersonation.typed(" alice ", "devs, oncall,,", " 42", "scopes=view\nscopes=edit\nno equals sign\nexample.com/team name=a=b\n")
    assertEquals(Impersonation("alice", listOf("devs", "oncall"), "42", mapOf("scopes" to listOf("view", "edit"), "example.com/team name" to listOf("a=b"))), typed)
    assertEquals(typed, Impersonation.typed(typed.user!!, typed.groupsText, typed.uid!!, typed.extraText))
    assertTrue(Impersonation.typed("", "", "", "").empty)
  }

  @Test
  fun everyCallToTheApiServerCarriesThem() {
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get(alice))
    val request = server.takeRequest()
    assertEquals("alice", request.headers["Impersonate-User"])
    assertEquals(listOf("devs", "oncall"), request.headers.values("Impersonate-Group"))
    assertEquals("42", request.headers["Impersonate-Uid"])
    assertEquals(listOf("view", "edit"), request.headers.values("Impersonate-Extra-scopes"))
    assertEquals("Bearer t", request.headers["Authorization"])
  }

  @Test
  fun noneSendsNoHeader() {
    server.enqueue(MockResponse(body = "{}"))
    get(Impersonation.NONE)
    assertTrue(server.takeRequest().headers.names().none { it.startsWith("Impersonate-") })
  }

  @Test
  fun aRedirectToAnotherHostIsNotFollowed() {
    server.enqueue(MockResponse.Builder().code(302).addHeader("Location", elsewhere.url("/out")).build())
    assertEquals(302, get(alice, "/api/v1/namespaces/x/services/y/proxy/"))
    assertEquals("alice", server.takeRequest().headers["Impersonate-User"])
    assertEquals(0, elsewhere.requestCount)
  }

  @Test
  fun aCallToAnotherHostOnTheClientGoesWithoutThem() {
    elsewhere.enqueue(MockResponse(body = "ok"))
    KubeTls.client(context(alice)).newCall(Request.Builder().url(elsewhere.url("/x")).build()).execute().close()
    assertTrue(elsewhere.takeRequest().headers.names().none { it.startsWith("Impersonate-", ignoreCase = true) })
  }

  private val refusedUser =
    """{"kind":"Status","apiVersion":"v1","status":"Failure","message":"users \"alice\" is forbidden: User \"system:serviceaccount:imp1-test:actor\" cannot impersonate resource \"users\" in API group \"\" at the cluster scope","reason":"Forbidden","details":{"name":"alice","kind":"users"},"code":403}"""

  private val refusedServiceAccount =
    """{"kind":"Status","message":"serviceaccounts \"viewer\" is forbidden: User \"bob\" cannot impersonate resource \"serviceaccounts\" in API group \"\" in the namespace \"imp1-test\"","code":403}"""

  @Test
  fun readsTheRefusalOfTheApiServer() {
    val user = ImpersonationRefusal.parse("users \"alice\" is forbidden: User \"bob\" cannot impersonate resource \"users\" in API group \"\" at the cluster scope")!!
    assertEquals("bob", user.actor)
    assertEquals("users \"alice\"", user.target)
    assertNull(user.namespace)
    val uid = ImpersonationRefusal.parse("uids.authentication.k8s.io \"42\" is forbidden: User \"bob\" cannot impersonate resource \"uids\" in API group \"authentication.k8s.io\" at the cluster scope")!!
    assertEquals("uids.authentication.k8s.io \"42\"", uid.target)
    val extra = ImpersonationRefusal.parse("userextras.authentication.k8s.io \"view\" is forbidden: User \"bob\" cannot impersonate resource \"userextras/scopes\" in API group \"authentication.k8s.io\" at the cluster scope")!!
    assertEquals("userextras/scopes.authentication.k8s.io \"view\"", extra.target)
    // A role that may not list pods says nothing of impersonation.
    assertNull(ImpersonationRefusal.parse("pods is forbidden: User \"alice\" cannot list resource \"pods\" in API group \"\" at the cluster scope"))
  }

  @Test
  fun aRefusedImpersonationFailsEveryCallAsOneFailure() {
    server.enqueue(MockResponse(code = 403, body = refusedUser))
    val e = assertThrows(ImpersonationRefusedException::class.java) { get(alice) }
    assertEquals("system:serviceaccount:imp1-test:actor", e.refusal.actor)
    val failure = ReadFailure.of(e)
    assertEquals(FailureKind.IMPERSONATION, failure.kind)
    assertTrue(failure.kind.connection)
    assertEquals("system:serviceaccount:imp1-test:actor may not act as alice on this cluster: its role needs the verb impersonate on users \"alice\".", failure.sentence.en())
    assertTrue(failure.said.en().startsWith("users \"alice\" is forbidden"))
    server.enqueue(MockResponse(code = 403, body = refusedServiceAccount))
    assertEquals(
      "bob may not act as alice on this cluster: its role needs the verb impersonate on serviceaccounts \"viewer\" in namespace imp1-test.",
      ReadFailure.of(assertThrows(ImpersonationRefusedException::class.java) { get(alice) }).sentence.en(),
    )
  }

  @Test
  fun anotherForbiddenStaysTheAnswer() {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","message":"pods is forbidden: User \"alice\" cannot list resource \"pods\" in API group \"\" at the cluster scope","code":403}"""))
    assertEquals(403, get(alice))
    // Without Act as, nothing is read into a 403.
    server.enqueue(MockResponse(code = 403, body = refusedUser))
    assertEquals(403, get(Impersonation.NONE))
  }

  @Test
  fun aRefusalIsNoListRefusedAndTeachesTheAccessNothing() = runTest {
    // Reviews and lists alike are refused: the impersonation, not the role of the user.
    // Four access reviews when the connection opens, then the list.
    repeat(5) { server.enqueue(MockResponse(code = 403, body = refusedUser)) }
    val kube = KubeClient(context(alice).server, KubeTls.client(context(alice))) { listOf("shop") }
    assertThrows(ImpersonationRefusedException::class.java) { kotlinx.coroutines.runBlocking { kube.access.list(Listed.PODS) { kube.listPods(it).items } } }
    // Then the user is allowed: the list is read across the cluster, never narrowed to namespaces.
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    assertEquals(0, kube.access.list(Listed.PODS) { kube.listPods(it).items }.size)
    val targets = generateSequence { server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS) }.map { it.target }.toList()
    assertEquals(6, targets.size)
    assertEquals("/api/v1/pods", targets.last())
    assertTrue(targets.none { it.contains("/namespaces/shop/") })
  }

  @Test
  fun theKubeconfigAsFieldsAreRead() {
    val text =
      """
      apiVersion: v1
      kind: Config
      clusters:
      - name: lab
        cluster: {server: "https://10.0.0.1:6443"}
      users:
      - name: robot
        user:
          token: abc
          as: alice
          as-uid: "42"
          as-groups: [devs, oncall]
          as-user-extra:
            scopes: [view]
      - name: plain
        user: {token: abc}
      contexts:
      - name: as-alice
        context: {cluster: lab, user: robot}
      - name: plain
        context: {cluster: lab, user: plain}
      """
        .trimIndent()
    val config = Kubeconfig.parse(text)
    assertEquals(Impersonation("alice", listOf("devs", "oncall"), "42", mapOf("scopes" to listOf("view"))), config.resolve("as-alice").impersonation)
    assertTrue(config.resolve("plain").impersonation.empty)
  }

  @Test
  fun onlyPrintableAsciiCanBeSent() {
    assertEquals("josé holds a character a request header cannot carry: use plain ASCII letters, digits and signs.", Impersonation("josé").problem!!.en())
    // A control character, shown as a question mark.
    assertEquals("ops?team holds a character a request header cannot carry: use plain ASCII letters, digits and signs.", Impersonation("alice", listOf("ops\u0007team")).problem!!.en())
    assertTrue(Impersonation("alice", uid = "\u00a042").problem != null)
    assertTrue(Impersonation("alice", extra = mapOf("scopes" to listOf("view\u2019s"))).problem != null)
    // A key is escaped, whatever its characters.
    assertNull(Impersonation("alice", extra = mapOf("équipe" to listOf("a"))).problem)
  }

  @Test
  fun aValueThatCannotBeSentFailsEveryCallInWordsAndNeverThrowsElse() {
    val josé = Impersonation("josé")
    val e = assertThrows(ImpersonationInvalidException::class.java) { get(josé) }
    val failure = ReadFailure.of(e)
    // Not a refusal of the API server: nothing was sent, the setting is mended on the cluster's page.
    assertEquals(FailureKind.ACT_AS_INVALID, failure.kind)
    assertTrue(failure.kind.connection)
    val notice = failure.toNotice()
    assertEquals("Act as cannot be used", notice.title.en())
    assertEquals(casa.nerds.lookout.data.Cause.REJECTED, notice.cause)
    assertEquals(listOf(casa.nerds.lookout.data.Fix.CLUSTER_SETTINGS), notice.fixes)
    assertEquals("Act as cannot be sent: josé holds a character a request header cannot carry: use plain ASCII letters, digits and signs.", failure.sentence.en())
    assertEquals(0, server.requestCount)
    // Asynchronous calls (WebSockets, enqueued reads) get an IOException in their callback, never an exception on the dispatcher thread.
    val failed = java.util.concurrent.CompletableFuture<java.io.IOException>()
    KubeTls.client(context(Impersonation("alice", listOf("ops\u0007team")))).newCall(Request.Builder().url(server.url("/api")).build()).enqueue(
      object : okhttp3.Callback {
        override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
          failed.complete(e)
        }

        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
          response.close()
          failed.completeExceptionally(AssertionError("answered"))
        }
      }
    )
    assertTrue(failed.get(10, java.util.concurrent.TimeUnit.SECONDS) is ImpersonationInvalidException)
    val socketFailed = java.util.concurrent.CompletableFuture<Throwable>()
    KubeTls.client(context(josé)).newWebSocket(Request.Builder().url(server.url("/api/v1/namespaces/a/pods/b/exec")).build(), object : okhttp3.WebSocketListener() {
      override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
        socketFailed.complete(t)
      }
    })
    assertTrue(socketFailed.get(10, java.util.concurrent.TimeUnit.SECONDS) is ImpersonationInvalidException)
  }

  @Test
  fun extraKeysAreKeptInLowercaseAsTheApiServerReadsThem() {
    assertEquals(mapOf("scopes" to listOf("a", "b")), Impersonation("alice", extra = mapOf("Scopes" to listOf("a"), "scopes" to listOf("b"))).cleaned().extra)
  }

  @Test
  fun theSocketClientsFollowNoRedirect() {
    server.enqueue(MockResponse.Builder().code(302).addHeader("Location", elsewhere.url("/out")).build())
    val sockets = KubeTls.sockets(KubeTls.client(context(alice)), 20)
    assertEquals(302, sockets.newCall(Request.Builder().url(server.url("/api/v1/namespaces/a/pods/b/exec")).build()).execute().use { it.code })
    assertEquals(0, elsewhere.requestCount)
    assertEquals(0, sockets.readTimeoutMillis)
  }
}
