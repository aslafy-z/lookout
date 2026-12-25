package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyReportsTest {
  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun result(policy: String, result: String, more: String = "\"source\":\"kyverno\"") = """{"policy":"$policy","result":"$result","scored":true,$more}"""

  private fun report(vararg results: String, summary: String = "\"pass\":0", scope: String = """{"apiVersion":"apps/v1","kind":"Deployment","namespace":"shop","name":"web"}""") =
    json("""{"metadata":{"namespace":"shop","name":"7c1e"},"scope":$scope,"summary":{$summary},"results":[${results.joinToString()}]}""")

  private fun EntryList.said() = entries.map { it.title to it.detail?.en() }

  private val now = Instant.parse("2026-12-25T08:00:00Z")

  private fun only(result: String): Entry = PolicyReports.checks(listOf(report(result)), now)!!.entries.single()

  private fun triedAt(ago: Long) = """"timestamp":{"seconds":${now.epochSecond - ago},"nanos":0}"""

  @Test
  fun thoseItDoesNotFollowComeFirstTheWorstFirst() {
    val list =
      PolicyReports.checks(
        listOf(
          report(
            result("require-probes", "pass"),
            result("best-practices", "warn", """"source":"kyverno","severity":"medium","rule":"owner","message":"An owner is asked for""""),
            result("broken", "error", """"source":"kyverno","rule":"lookup","message":"failed to load the context""""),
            result("low-first", "fail", """"source":"kyverno","severity":"low","rule":"a","message":"rule a failed""""),
            result("require-labels", "fail", """"source":"kyverno","severity":"high","rule":"check-team","message":"validation error: the label team is required. rule check-team failed at path /metadata/labels/team/""""),
            result("other-kinds", "skip"),
            summary = "\"pass\":8,\"fail\":2,\"warn\":1,\"error\":1,\"skip\":1",
          )
        ),
        now,
      )!!
    assertEquals("Policy checks · 8 pass", list.title.en())
    assertEquals(
      listOf(
        "require-labels" to "Severity high · validation error: the label team is required. rule check-team failed at path /metadata/labels/team/",
        "low-first" to "Severity low · rule a failed",
        "broken" to "Not evaluated · lookup: failed to load the context",
        "best-practices" to "Severity medium · owner: An owner is asked for",
      ),
      list.said(),
    )
    assertEquals(listOf(false to false, false to false, null to true, null to true), list.entries.map { it.ok to it.look })
  }

  @Test
  fun anObjectThatFollowsThemAllSaysHowMany() {
    fun said(report: JsonObject) = PolicyReports.checks(listOf(report), now)!!.let { listOf(it.title.en(), it.empty?.en()) + it.said() }
    assertEquals(listOf("Policy checks", "3 pass"), said(report(result("a", "pass"), summary = "\"pass\":3")))
    assertEquals(listOf("Policy checks", "1 passes"), said(report(result("a", "pass"), summary = "\"pass\":1")))
    assertEquals(listOf("Policy checks", "No policy applies"), said(report(summary = "\"skip\":4")))
    // Kubewarden counts a policy it could not run and names it nowhere.
    assertEquals(listOf("Policy checks", "3 pass · 2 not evaluated"), said(report(result("a", "pass"), summary = "\"pass\":3,\"error\":2")))
    assertEquals("no figure in its summary", listOf("Policy checks", "2 pass"), said(report(result("a", "pass"), result("b", "pass"), summary = "")))
    assertNull(PolicyReports.checks(emptyList(), now))
  }

  @Test
  fun theLinesSayWhenTheyWereTried() {
    fun title(vararg results: String) = PolicyReports.checks(listOf(report(*results)), now)!!.let { if (it.entries.isEmpty()) it.empty?.en() else it.title.en() }
    assertEquals("Policy checks · checked 40 min ago", title(result("a", "fail", triedAt(600)), result("b", "warn", triedAt(2_400)), result("c", "pass", triedAt(9_000))))
    assertEquals("No policy applies · checked 10 min ago", title(result("a", "skip", triedAt(600))))
    assertEquals("Policy checks", title(result("a", "fail", """"timestamp":{"seconds":0,"nanos":0}""")))
  }

  @Test
  fun aReportOnSeveralObjectsNamesThemOnItsLines() {
    val of = """"message":"too old","resources":[{"kind":"Deployment","namespace":"shop","name":"web"},{"kind":"Deployment","namespace":"lab","name":"api"}]"""
    val alone = PolicyReports.checks(listOf(report(result("age", "fail", of), scope = "{}")), now)!!
    assertEquals(listOf("age" to "Deployment web, Deployment lab/api · too old"), alone.said())
    assertEquals("its report says which", listOf("age" to "too old"), PolicyReports.checks(listOf(report(result("age", "fail", of))), now)!!.said())
  }

  @Test
  fun aLineOpensThePolicyOfKyverno() {
    fun of(policy: String, source: String) = only(result(policy, "fail", "\"source\":\"$source\"")).let { it.title to it.target }
    assertEquals("require-labels" to Ref("ClusterPolicy", null, "require-labels", "kyverno.io"), of("require-labels", "kyverno"))
    assertEquals("own" to Ref("Policy", "shop", "own", "kyverno.io"), of("shop/own", "kyverno"))
    assertEquals("cel" to Ref("ValidatingPolicy", null, "cel", "policies.kyverno.io"), of("cel", "KyvernoValidatingPolicy"))
    assertEquals("cel" to Ref("NamespacedValidatingPolicy", "shop", "cel", "policies.kyverno.io"), of("shop/cel", "KyvernoValidatingPolicy"))
    assertEquals("signed" to Ref("ImageValidatingPolicy", null, "signed", "policies.kyverno.io"), of("signed", "KyvernoImageValidatingPolicy"))
    assertEquals("replicas" to Ref("ValidatingAdmissionPolicy", null, "replicas", "admissionregistration.k8s.io"), of("replicas", "ValidatingAdmissionPolicy"))
    assertEquals("CVE-1" to null, of("CVE-1", "another"))
  }

  @Test
  fun aLineOpensThePolicyOfKubewardenByItsOwnName() {
    fun of(written: String, name: String, namespace: String? = null) =
      only(result(written, "fail", """"source":"kubewarden","properties":{"policy-name":"$name"${namespace?.let { ",\"policy-namespace\":\"$it\"" }.orEmpty()}}""")).let { it.title to it.target }
    val group = "policies.kubewarden.io"
    for (written in listOf("kw.cap.no-root", "clusterwide-no-root")) assertEquals("no-root" to Ref("ClusterAdmissionPolicy", null, "no-root", group), of(written, "no-root"))
    for (written in listOf("kw.capg.no-root", "clusterwide-group-no-root")) assertEquals("no-root" to Ref("ClusterAdmissionPolicyGroup", null, "no-root", group), of(written, "no-root"))
    for (written in listOf("kw.ap.shop.no-root", "namespaced-shop-no-root")) assertEquals("no-root" to Ref("AdmissionPolicy", "shop", "no-root", group), of(written, "no-root", "shop"))
    for (written in listOf("kw.apg.shop.no-root", "namespaced-group-shop-no-root")) assertEquals("no-root" to Ref("AdmissionPolicyGroup", "shop", "no-root", group), of(written, "no-root", "shop"))
    // One of the whole cluster whose name starts as a group's.
    assertEquals("group-x" to Ref("ClusterAdmissionPolicy", null, "group-x", group), of("clusterwide-group-x", "group-x"))
    assertEquals("no-root" to null, of("another-way", "no-root"))
  }

  @Test
  fun theReportsOfBothGroupsAreOneIntegration() {
    val both = setOf(PolicyReports.POLICY, PolicyReports.OPEN)
    assertEquals(listOf(IntegrationKind.POLICY_REPORTS to false), Discovery.fromGroups(both).map { it.kind to it.unread })
    val found = Discovery.fromGroups(both, mapOf(PolicyReports.POLICY to listOf("v9"), PolicyReports.OPEN to listOf("v1alpha1"))).single()
    assertEquals(PolicyReports.OPEN, found.detail.en())
    assertTrue(!found.unread)
    assertTrue(Discovery.fromGroups(both, both.associateWith { listOf("v9") }).single().unread)
  }

  private val server = FakeServer()

  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private val asked = CopyOnWriteArrayList<String>()

  private val served: VersionOf = { group, kind -> KnownVersions.of(group, kind)?.versions?.first() }

  /** What the page of an object of [namespace] lists where the API server answers [answers] by path, and 404 for the rest. */
  private fun about(namespace: String?, answers: Map<String, MockResponse>, found: List<IntegrationKind> = listOf(IntegrationKind.POLICY_REPORTS), versions: VersionOf = served): EntryList? {
    asked.clear()
    server.dispatcher = { request ->
      asked += request.url.encodedPath
      answers[request.url.encodedPath] ?: MockResponse(code = 404, body = """{"kind":"Status","code":404}""")
    }
    val of = PageObject("apps", "Deployment", namespace, "web", found.map { Integration(it, raw("")) }) { json("""{"metadata":{"name":"web","uid":"7c1e"}}""") }
    return runBlocking { withTimeout(10_000) { PolicyReportsModule.about(of, kube, versions) } }
  }

  private val policyReport = "/apis/wgpolicyk8s.io/v1alpha2/namespaces/shop/policyreports/7c1e"
  private val openReport = "/apis/openreports.io/v1alpha1/namespaces/shop/reports/7c1e"

  @Test
  fun theReportOfAnObjectIsAskedForByItsUid() {
    val one = MockResponse(body = report(result("a", "fail"), summary = "\"pass\":2,\"fail\":1").toString())
    val other = MockResponse(body = report(result("b", "fail"), summary = "\"pass\":3,\"fail\":1").toString())
    val both = about("shop", mapOf(policyReport to one, openReport to other))!!
    assertEquals(listOf("Policy checks · 5 pass", "a", "b"), listOf(both.title.en()) + both.entries.map { it.title })
    assertEquals(setOf(policyReport, openReport), asked.toSet())
    assertNull("no engine reported on it", about("shop", emptyMap()))
    assertNull(about(null, emptyMap()))
    assertEquals(setOf("/apis/wgpolicyk8s.io/v1alpha2/clusterpolicyreports/7c1e", "/apis/openreports.io/v1alpha1/clusterreports/7c1e"), asked.toSet())
  }

  @Test
  fun aReportThatMayNotBeReadIsNamed() {
    val refused = about("shop", mapOf(policyReport to MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")))!!
    assertEquals(listOf("PolicyReport"), refused.unread)
    assertNull("nothing is said of the policies", refused.empty)
  }

  @Test
  fun nothingIsAskedWhereNoEngineReports() {
    assertNull(about("shop", emptyMap(), found = listOf(IntegrationKind.KUEUE)))
    assertNull(about("shop", emptyMap(), versions = { _, _ -> null }))
    assertEquals(emptyList<String>(), asked)
  }

  @Test
  fun thePageOfAReportOpensWhatItIsAbout() {
    val page = PolicyReportsModule.page(PolicyReports.POLICY, "PolicyReport", report(result("a", "fail")), Instant.EPOCH)!!
    assertEquals(listOf("Deployment" to Ref("Deployment", "shop", "web", "apps")), page.links.map { it.first.en() to it.second })
    assertEquals(listOf("a"), page.lists.single().entries.map { it.title })
    val core = PolicyReportsModule.page(PolicyReports.OPEN, "ClusterReport", report(scope = """{"apiVersion":"v1","kind":"Namespace","name":"shop"}"""), Instant.EPOCH)!!
    assertEquals(listOf(Ref("Namespace", null, "shop")), core.links.map { it.second })
    assertEquals(emptyList<Any>(), PolicyReportsModule.page(PolicyReports.OPEN, "ClusterReport", report(scope = "{}"), Instant.EPOCH)!!.links)
    assertNull(PolicyReportsModule.page("example.com", "Report", report(), Instant.EPOCH))
  }
}
