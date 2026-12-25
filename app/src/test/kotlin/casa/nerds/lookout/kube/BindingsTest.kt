package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Who has a role, and what an account is given. */
class BindingsTest {
  private val server = MockWebServer()
  private val answers = mutableMapOf<String, String>()
  private val missing = mutableSetOf<String>()

  @Before
  fun start() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          answers[request.target]?.let { MockResponse(body = it) } ?: MockResponse(code = if (request.target in missing) 404 else 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
      }
    server.start()
  }

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { emptyList() }

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private val rbac = "/apis/rbac.authorization.k8s.io/v1"
  private val group = "rbac.authorization.k8s.io"

  private fun account(namespace: String, name: String) = Holder("ServiceAccount", namespace, name)

  private fun bound(role: String, namespace: String?, vararg to: Holder, kind: String = "ClusterRole", name: String = "$role-binding") = Binding(name, namespace, kind, role, to.toList())

  @Test
  fun aClusterRoleListsWhoHasItAndWhereTheWidestFirst() {
    val bindings =
      listOf(
        bound("edit", "media", account("ci", "deployer"), Holder("User", null, "ada")),
        bound("edit", "home", account("ci", "deployer"), name = "home-edit"),
        bound("edit", null, Holder("Group", null, "ops"), name = "ops-edit"),
        bound("view", null, account("ci", "reader")),
        bound("edit", "media", account("ci", "other"), kind = "Role"),
      )
    assertEquals(
      listOf(
        EntryEn("ops", "Group · in every namespace", target = Ref("ClusterRoleBinding", null, "ops-edit", group)),
        EntryEn("ada", "User · in media", target = Ref("RoleBinding", "media", "edit-binding", group)),
        EntryEn("deployer", "ServiceAccount · ci · in home, media", target = Ref("ServiceAccount", "ci", "deployer")),
      ),
      Bindings.holders("ClusterRole", null, "edit", bindings).map { it.en() },
    )
  }

  @Test
  fun aRoleListsThoseOfItsNamespaceAlone() {
    val bindings = listOf(bound("edit", "media", account("ci", "deployer"), kind = "Role"), bound("edit", "home", account("ci", "other"), kind = "Role"))
    assertEquals(listOf(EntryEn("deployer", "ServiceAccount · ci", target = Ref("ServiceAccount", "ci", "deployer"))), Bindings.holders("Role", "media", "edit", bindings).map { it.en() })
  }

  @Test
  fun aRowNamesThreeNamespacesAndCountsTheOthers() {
    val bindings = listOf("e", "d", "c", "b", "a").map { bound("view", it, account("ci", "reader")) }
    assertEquals(listOf("ServiceAccount · ci · in a, b, c +2"), Bindings.holders("ClusterRole", null, "view", bindings).map { it.en().detail })
  }

  @Test
  fun anAccountListsItsRolesThenThoseEveryAccountHas() {
    val bindings =
      listOf(
        bound("view", null, Holder("Group", null, "system:authenticated")),
        bound("issuer", null, Holder("Group", null, "system:serviceaccounts")),
        bound("puller", "media", Holder("Group", null, "system:serviceaccounts:media"), kind = "Role"),
        bound("other", null, Holder("Group", null, "system:serviceaccounts:home"), account("home", "web"), account("media", "api")),
        bound("logs", "media", Holder("User", null, "system:serviceaccount:media:web")),
        bound("admin", null, account("media", "web")),
        bound("config", "media", account("media", "web"), kind = "Role"),
        bound("config", "home", account("media", "web"), kind = "Role"),
      )
    assertEquals(
      listOf(
        EntryEn("admin", "ClusterRole · in every namespace", target = Ref("ClusterRole", null, "admin", group)),
        EntryEn("config", "Role · in media", target = Ref("Role", "media", "config", group)),
        EntryEn("config", "Role · in home", target = Ref("Role", "home", "config", group)),
        EntryEn("logs", "ClusterRole · in media", target = Ref("ClusterRole", null, "logs", group)),
        EntryEn("issuer", "ClusterRole · in every namespace · as every account", target = Ref("ClusterRole", null, "issuer", group)),
        EntryEn("puller", "Role · in media · as every account of media", target = Ref("Role", "media", "puller", group)),
      ),
      Bindings.given("media", "web", bindings).map { it.en() },
    )
  }

  @Test
  fun theBindingsOfEveryNamespaceAreRead() = runTest {
    answers["$rbac/clusterrolebindings"] = """{"items":[{"metadata":{"name":"a"},"roleRef":{"kind":"ClusterRole","name":"admin"},"subjects":[{"kind":"ServiceAccount","namespace":"media","name":"web"}]}]}"""
    answers["$rbac/rolebindings"] = """{"items":[{"metadata":{"name":"b","namespace":"media"},"roleRef":{"kind":"Role","name":"config"}}]}"""
    val read = Bindings.everywhere(kube(), "media")
    assertEquals(listOf(Binding("a", null, "ClusterRole", "admin", listOf(account("media", "web"))), Binding("b", "media", "Role", "config", emptyList())), read.bindings)
    assertNull(read.failure)
  }

  @Test
  fun credentialsOfOneNamespaceGetItsBindingsAndAreToldThatSomeAreMissing() = runTest {
    answers["$rbac/namespaces/media/rolebindings"] = """{"items":[{"metadata":{"name":"b","namespace":"media"},"roleRef":{"kind":"Role","name":"config"}}]}"""
    val read = Bindings.everywhere(kube(), "media")
    assertEquals(listOf("config"), read.bindings.map { it.role })
    assertNotNull(read.failure)
    assertEquals(listOf("config"), Bindings.ofNamespace(kube(), "media").bindings.map { it.role })
  }

  @Test
  fun theAccountPageTellsItsRolesItsSecretsAndThatNoTokenIsMounted() {
    val obj = json("""{"metadata":{"namespace":"media","name":"web"},"automountServiceAccountToken":false,"imagePullSecrets":[{"name":"registry"}]}""")
    val page = Bindings.account(obj, Bindings.Read(listOf(bound("view", null, account("media", "web")))), null).en()
    assertEquals("Roles", page.listTitle)
    assertEquals(listOf("view"), page.entries.map { it.title })
    assertEquals(listOf("Token mounted" to "no"), page.rows)
    assertEquals(listOf("secret" to Ref("Secret", "media", "registry")), page.links)
    val bare = Bindings.account(json("""{"metadata":{"namespace":"media","name":"web"}}"""), Bindings.Read(emptyList()), null).en()
    assertEquals("No role given to it", bare.empty)
    assertEquals(emptyList<Pair<String, String>>(), bare.rows)
  }

  @Test
  fun theAccountPageTellsWhatItsRolesAllowAndWhichAreNotThere() = runTest {
    answers["$rbac/clusterroles/view"] = """{"rules":[{"apiGroups":[""],"resources":["pods"],"verbs":["get","list"]},{"apiGroups":[""],"resources":["services"],"verbs":["get"]}]}"""
    answers["$rbac/namespaces/media/roles/config"] = """{"rules":[{"apiGroups":[""],"resources":["pods"],"verbs":["get","list"]},{"apiGroups":[""],"resources":["configmaps"],"verbs":["*"]}]}"""
    val web = account("media", "web")
    val obj = json("""{"metadata":{"namespace":"media","name":"web"}}""")
    suspend fun page(vararg bindings: Binding) = Bindings.account(obj, Bindings.Read(bindings.toList()), null, allowed = Bindings.allowed(kube(), "media", "web", bindings.toList())).en()
    val both = page(bound("view", null, web), bound("config", "media", web, kind = "Role"), bound("secret", "media", web, kind = "Role"))
    assertEquals(
      SectionEn("Rules", listOf(EntryEn("configmaps", "every verb · config"), EntryEn("pods", "get, list · view, config"), EntryEn("services", "get · view"))),
      both.sections.single(),
    )
    assertEquals("a role that may not be read is not said to be missing", listOf(null, null, null), both.entries.map { it.ok })
    assertEquals("its one role goes without saying", listOf("get, list", "get"), page(bound("view", null, web)).sections.single().entries.map { it.detail })
    missing += "$rbac/clusterroles/old"
    val gone = page(bound("old", null, web))
    assertEquals(listOf(EntryEn("old", "not in this cluster · ClusterRole · in every namespace", ok = false, target = Ref("ClusterRole", null, "old", group))), gone.entries)
    assertEquals(emptyList<SectionEn>(), gone.sections)
  }

  @Test
  fun theAccountPageListsThePodsThatRunAsIt() {
    fun pod(name: String, account: String?, ready: Boolean = true) =
      KubePod(PodMeta(name = name, namespace = "media"), PodSpec(serviceAccountName = account), PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("main", ready = ready))))
    val pods = listOf(pod("web-1", "web"), pod("web-2", "web", ready = false), pod("api-1", "api"), pod("old-1", null))
    fun of(name: String) = Bindings.account(json("""{"metadata":{"namespace":"media","name":"$name"}}"""), Bindings.Read(emptyList()), pods).en().sections.singleOrNull()
    assertEquals("Pods that run as it", of("web")?.title)
    assertEquals(listOf(EntryEn("web-1", "Running", ok = true, target = Ref("Pod", "media", "web-1")), EntryEn("web-2", "Running", target = Ref("Pod", "media", "web-2"))), of("web")?.entries)
    assertEquals("a pod that names none runs as the default one", listOf("old-1"), of("default")?.entries?.map { it.title })
    assertEquals("No pod runs as it", of("idle")?.empty)
    assertNull("the pods were not read", Bindings.account(json("""{"metadata":{"namespace":"media","name":"web"}}"""), Bindings.Read(emptyList()), null).en().sections.singleOrNull())
  }

  @Test
  fun aPodOfAListIsGreenOnceItEndedWellAndAmberWhenNoNodeTakesIt() {
    fun entry(status: PodStatus, gone: String? = null) = podEntry(KubePod(PodMeta(name = "web-1", namespace = "media", deletionTimestamp = gone), PodSpec(), status))
    val ready = listOf(ContainerStatus("main", ready = true))
    val ended = ContainerStatus("main", state = ContainerState(terminated = StateTerminated(exitCode = 0, reason = "Completed")))
    assertEquals(true, entry(PodStatus(phase = "Running", containerStatuses = ready)).ok)
    assertEquals("a Job's pod that is done", true, entry(PodStatus(phase = "Succeeded", containerStatuses = listOf(ended))).ok)
    assertEquals("one container done beside one that runs", true, entry(PodStatus(phase = "Running", containerStatuses = ready + ended)).ok)
    assertNull("asked to go", entry(PodStatus(phase = "Running", containerStatuses = ready), gone = "2026-12-01T10:00:00Z").ok)
    val held = entry(PodStatus(phase = "Pending", conditions = listOf(PodCondition(type = "PodScheduled", status = "False", reason = "Unschedulable"))))
    assertNull(held.ok)
    assertTrue(held.look)
    assertFalse(entry(PodStatus(phase = "Pending")).look)
  }

  @Test
  fun aRolePageSaysWhoHasItAndThatSomeBindingsAreMissing() {
    val rules = KindPage(rows = listOf(raw("Rules of") to raw("others")))
    val read = Bindings.Read(listOf(bound("edit", null, account("ci", "deployer"))))
    val page = Bindings.held(rules, "ClusterRole", null, "edit", read).en()
    assertEquals(listOf(SectionEn("Given to", listOf(EntryEn("deployer", "ServiceAccount · ci · in every namespace", target = Ref("ServiceAccount", "ci", "deployer"))))), page.sections.map { it.copy(empty = null) })
    assertEquals(listOf("Rules of" to "others"), page.rows)
    assertEquals("Given to nobody", Bindings.held(rules, "ClusterRole", null, "view", read).en().sections.singleOrNull()?.empty)
    // Nobody is never said of bindings that could not be read.
    val unread = Bindings.held(rules, "ClusterRole", null, "view", read, raw("Not allowed.")).en()
    assertEquals(emptyList<SectionEn>(), unread.sections)
    assertEquals("Bindings" to "not all read: Not allowed.", unread.rows.lastOrNull())
    val account = Bindings.account(json("""{"metadata":{"namespace":"media","name":"web"}}"""), Bindings.Read(emptyList()), null, raw("Not allowed.")).en()
    assertNull(account.empty)
    assertEquals(listOf("Bindings" to "not all read: Not allowed."), account.rows)
  }

  @Test
  fun aPodSaysWhichAccountItRunsAsUnlessItIsTheDefaultOne() {
    assertEquals("web", TemplateRefs.account(json("""{"serviceAccountName":"web"}""")))
    assertNull(TemplateRefs.account(json("""{"serviceAccountName":"default"}""")))
    assertNull(TemplateRefs.account(json("""{}""")))
  }
}
