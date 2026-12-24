package casa.nerds.lookout.kube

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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Who has a role, and what an account is given. */
class BindingsTest {
  private val server = MockWebServer()
  private val answers = mutableMapOf<String, String>()

  @Before
  fun start() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = answers[request.target]?.let { MockResponse(body = it) } ?: MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
      }
    server.start()
  }

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { emptyList() }

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private val rbac = "/apis/rbac.authorization.k8s.io/v1"
  private val group = "rbac.authorization.k8s.io"

  private fun account(namespace: String, name: String) = Subject("ServiceAccount", namespace, name)

  private fun bound(role: String, namespace: String?, vararg to: Subject, kind: String = "ClusterRole", name: String = "$role-binding") = Binding(name, namespace, kind, role, to.toList())

  @Test
  fun aClusterRoleListsWhoHasItAndWhereTheWidestFirst() {
    val bindings =
      listOf(
        bound("edit", "media", account("ci", "deployer"), Subject("User", null, "ada")),
        bound("edit", "home", account("ci", "deployer"), name = "home-edit"),
        bound("edit", null, Subject("Group", null, "ops"), name = "ops-edit"),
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
    assertEquals(listOf("ServiceAccount · ci · in a, b, c and 2 more"), Bindings.holders("ClusterRole", null, "view", bindings).map { it.en().detail })
  }

  @Test
  fun anAccountListsItsRolesThenThoseEveryAccountHas() {
    val bindings =
      listOf(
        bound("view", null, Subject("Group", null, "system:authenticated")),
        bound("issuer", null, Subject("Group", null, "system:serviceaccounts")),
        bound("puller", "media", Subject("Group", null, "system:serviceaccounts:media"), kind = "Role"),
        bound("other", null, Subject("Group", null, "system:serviceaccounts:home"), account("home", "web"), account("media", "api")),
        bound("logs", "media", Subject("User", null, "system:serviceaccount:media:web")),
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
    val page = Bindings.account(obj, Bindings.Read(listOf(bound("view", null, account("media", "web"))))).en()
    assertEquals("Roles", page.listTitle)
    assertEquals(listOf("view"), page.entries.map { it.title })
    assertEquals(listOf("Token mounted" to "no"), page.rows)
    assertEquals(listOf("secret" to Ref("Secret", "media", "registry")), page.links)
    val bare = Bindings.account(json("""{"metadata":{"namespace":"media","name":"web"}}"""), Bindings.Read(emptyList())).en()
    assertEquals("No role given to it", bare.empty)
    assertEquals(emptyList<Pair<String, String>>(), bare.rows)
  }

  @Test
  fun aPodSaysWhichAccountItRunsAsUnlessItIsTheDefaultOne() {
    assertEquals("web", TemplateRefs.account(json("""{"serviceAccountName":"web"}""")))
    assertNull(TemplateRefs.account(json("""{"serviceAccountName":"default"}""")))
    assertNull(TemplateRefs.account(json("""{}""")))
  }
}
