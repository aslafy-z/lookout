package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages of the admission objects and the words of a check, on the configurations of [AdmissionTest]. */
class AdmissionPagesTest {

  private fun items(name: String) = (Json.parseToJsonElement(javaClass.getResource("/admission/$name.json")!!.readText()).jsonObject["items"] as JsonArray).map { it as JsonObject }

  private fun named(name: String, kind: String) = items(name).single { (it["kind"] as JsonPrimitive).content == kind }

  private val kyvernoSvc = AdmissionService("kyverno", "kyverno-svc")

  private val kinds =
    listOf(
      ApiKind(ResourceType("Pod", "", "v1", "pods", true), "pod", listOf("po")),
      ApiKind(ResourceType("ConfigMap", "", "v1", "configmaps", true), "configmap", listOf("cm")),
      ApiKind(ResourceType("Deployment", "apps", "v1", "deployments", true), "deployment", listOf("deploy")),
    )

  @Test
  fun aConfigurationThatTrustsACaThatHasEndedSaysSo() {
    val end = Instant.now().minus(Duration.ofDays(3))
    val ca = Base64.getEncoder().encodeToString(HeldCertificate.Builder().certificateAuthority(0).validityInterval(end.minus(Duration.ofDays(365)).toEpochMilli(), end.toEpochMilli()).build().certificatePem().toByteArray())
    fun hook(name: String, extra: String) = """{"name": "$name", "clientConfig": {"service": {"namespace": "guard", "name": "guard-svc"}$extra}, "rules": []}"""
    val guard = """{"metadata": {"name": "guard"}, "webhooks": [${hook("pods.guard.dev", ""","caBundle":"$ca"""")}, ${hook("claims.guard.dev", "")}]}"""
    fun page(ready: Int) = AdmissionPages.config(Json.parseToJsonElement(guard).jsonObject, AdmissionRead(backends = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(ready, 1))), kinds).en()
    val expired = "1 webhook trusts a CA certificate that has expired and fails closed: the writes it catches fail"
    assertEquals(expired, page(ready = 1).problem)
    assertEquals(listOf("Its CA certificate has expired: the writes it catches fail", "1 of 1 endpoints ready · Writes fail while it is down"), page(ready = 1).entries.map { it.detail })
    assertEquals("$expired\n1 webhook has no ready endpoint and fails closed: the writes it catches fail", page(ready = 0).problem)
    assertTrue(page(ready = 1).entries[0].lines.orEmpty().contains("caBundle: ended ${end.toString().take(10)}"))
  }

  @Test
  fun aConfigurationWhoseServiceIsDownIsBrokenWhenItFailsClosed() {
    val read = AdmissionRead(backends = mapOf(kyvernoSvc to AdmissionBackend(0, 2)), namespaceLabels = mapOf("shop" to mapOf("kubernetes.io/metadata.name" to "shop"), "kyverno" to mapOf("kubernetes.io/metadata.name" to "kyverno")))
    val page = AdmissionPages.config(named("kyverno", "ValidatingWebhookConfiguration"), read, kinds)
    val en = page.en()
    assertEquals("Not answering", en.headline)
    assertEquals("1 webhook has no ready endpoint and fails closed: the writes it catches fail", en.problem)
    assertEquals(casa.nerds.lookout.page.PageHealth.FAIL, page.health)
    val fail = en.entries[0]
    assertEquals("validate.kyverno.svc-fail", fail.title)
    assertEquals("No ready endpoint: the writes it catches fail", fail.detail)
    assertEquals(false, fail.ok)
    assertEquals(Ref("Service", "kyverno", "kyverno-svc"), fail.target)
    assertEquals(listOf("In" to "shop"), fail.facts)
    assertEquals(
      """
      CREATE, UPDATE, DELETE, CONNECT  pods, pods/ephemeralcontainers
      CREATE, UPDATE, DELETE, CONNECT  apps/deployments, apps/deployments/scale (Namespaced)
      namespaceSelector: kubernetes.io/metadata.name notin (kyverno)
      failurePolicy: Fail · timeoutSeconds: 10 · sideEffects: NoneOnDryRun
      """.trimIndent(),
      fail.lines,
    )
    // The webhook that fails open is skipped while its Service is down: a look, not broken.
    assertTrue(en.entries[1].look)
    assertEquals("No ready endpoint: writes go through unchecked", en.entries[1].detail)
  }

  @Test
  fun aConfigurationThatAnswersCountsItsEndpoints() {
    val read = AdmissionRead(backends = mapOf(kyvernoSvc to AdmissionBackend(2, 3)), namespaceLabels = null)
    val en = AdmissionPages.config(named("kyverno", "MutatingWebhookConfiguration"), read, kinds).en()
    assertNull(en.problem)
    assertEquals("2 of 3 endpoints ready · Writes fail while it is down", en.entries.single().detail)
    // The namespaces could not be read: none are named.
    assertEquals(emptyList<Pair<String, String>>(), en.entries.single().facts)
  }

  @Test
  fun whatAConfigurationCatchesOpensItsKindsInSearch() {
    val read = AdmissionRead(namespaceLabels = mapOf("shop" to mapOf("kubernetes.io/metadata.name" to "shop"), "kyverno" to mapOf("kubernetes.io/metadata.name" to "kyverno")))
    val en = AdmissionPages.config(named("kyverno", "ValidatingWebhookConfiguration"), read, kinds).en()
    val (title, catches) = en.lists.single()
    assertEquals("What it catches", title)
    assertEquals(listOf("Pod", "Pod", "Deployment", "Deployment", "ConfigMap"), catches.map { it.title })
    // Every webhook leaves out kyverno, so its kinds open in the one namespace left.
    assertEquals("kind:pod ns:shop ", catches[0].search)
    assertEquals("pods · CREATE, UPDATE, DELETE, CONNECT", catches[0].detail)
    assertEquals("deployments.apps/scale · CREATE, UPDATE, DELETE, CONNECT", catches[3].detail)
  }

  @Test
  fun aRuleOnEveryKindIsOneRow() {
    val en = AdmissionPages.config(named("gatekeeper", "ValidatingWebhookConfiguration"), null, kinds).en()
    assertEquals(Pair("*", "Every kind the cluster serves"), en.lists.single().second.first().let { it.title to it.detail })
    // Without endpoints read, a webhook's state is not known: no glyph of health.
    assertNull(en.entries[0].ok)
    assertEquals("Its endpoints were not read", en.entries[0].detail)
  }

  @Test
  fun aPolicyListsItsExpressionsTheApiServerFoundAFaultIn() {
    val policy = items("policies").first { (it["kind"] as JsonPrimitive).content == "ValidatingAdmissionPolicy" }
    val warning = "apps/v1, Kind=Deployment: ERROR: <input>:1:8: undefined field 'replica'"
    val status = """{"typeChecking":{"expressionWarnings":[{"fieldRef":"spec.validations[0].expression","warning":"$warning\n"}]}}"""
    val page = AdmissionPages.policy("ValidatingAdmissionPolicy", JsonObject(policy + ("status" to Json.parseToJsonElement(status))), null, null)
    val faults = page.lists.first()
    assertEquals("Expressions with a fault", faults.title.en())
    assertEquals(listOf(Triple("validations[0].expression", warning, true)), faults.entries.map { Triple(it.title, it.lines?.en(), it.look) })
  }

  @Test
  fun aPolicyTellsItsBindings() {
    val all = items("policies")
    fun of(kind: String) = all.filter { (it["kind"] as JsonPrimitive).content == kind }
    val checks = Admission.policies(AdmissionKind.VALIDATING_POLICY, of("ValidatingAdmissionPolicy"), of("ValidatingAdmissionPolicyBinding"))
    val read = AdmissionRead(checks = checks)
    val limit = AdmissionPages.policy("ValidatingAdmissionPolicy", of("ValidatingAdmissionPolicy").single { it.toString().contains("replica-limit") }, read, kinds).en()
    assertEquals("Bound once", limit.headline)
    assertEquals(listOf("If it cannot run" to "Fail", "Settings from" to "ConfigMap · v1", "Conditions" to "not-a-system-user", "Validations" to "1"), limit.rows)
    assertEquals(listOf(EntryEn("replica-limit-everywhere", "Warn, Audit", target = Ref("ValidatingAdmissionPolicyBinding", null, "replica-limit-everywhere", Admission.GROUP))), limit.entries)
    assertEquals(listOf("Deployment", "Deployment"), limit.lists.single().second.map { it.title })
    val unbound = AdmissionPages.policy("ValidatingAdmissionPolicy", of("ValidatingAdmissionPolicy").single { it.toString().contains("\"unbound\"") }, read, kinds).en()
    assertEquals("Not bound: it checks nothing", unbound.headline)
    assertEquals("No binding names this policy.", unbound.empty)
    // Bindings that could not be read, or no admission read at all: not known, never "Not bound".
    val policyObject = of("ValidatingAdmissionPolicy").single { it.toString().contains("replica-limit") }
    for (notRead in listOf(AdmissionRead(unread = listOf("ValidatingAdmissionPolicyBinding")), AdmissionRead(unread = listOf("ValidatingAdmissionPolicy")), null)) {
      val page = AdmissionPages.policy("ValidatingAdmissionPolicy", policyObject, notRead, kinds).en()
      assertEquals("Bindings not read", page.headline)
      assertEquals("Its bindings could not be read: whether any binding names this policy is not known.", page.empty)
    }
  }

  @Test
  fun aBindingLinksItsPolicy() {
    val b = items("policies").single { (it["kind"] as JsonPrimitive).content == "ValidatingAdmissionPolicyBinding" && it.toString().contains("debug") }
    val en = AdmissionPages.binding("ValidatingAdmissionPolicyBinding", b).en()
    assertEquals("Binds lookout-no-debug-containers", en.headline)
    assertEquals(listOf("Actions" to "Deny", "Namespaces" to "lookout.dev/debug-containers=refused"), en.rows)
    assertEquals(listOf("policy" to Ref("ValidatingAdmissionPolicy", null, "lookout-no-debug-containers", Admission.GROUP)), en.links)
  }

  @Test
  fun aCheckOnAnObjectSaysWhatItIsAndHowItStands() {
    val kyverno = items("kyverno").flatMap { Admission.webhooks(it) }
    val read = AdmissionRead(kyverno, mapOf(kyvernoSvc to AdmissionBackend(0, 1)), mapOf("shop" to mapOf("kubernetes.io/metadata.name" to "shop")))
    val pod = AdmissionTarget("", "v1", "pods", true, "shop", "web-0")
    val rows = read.view(pod).rows
    // What stops writes first.
    assertEquals(listOf("mutate.kyverno.svc-fail", "validate.kyverno.svc-fail"), rows.map { it.match.check.name })
    assertEquals(listOf(AdmissionState.BLOCKS, AdmissionState.BLOCKS), rows.map { it.state })
    assertEquals("Validating webhook · CREATE, UPDATE, DELETE · ephemeralcontainers: UPDATE", AdmissionPages.what(rows[1].match).en())
    assertEquals("No ready endpoint: the writes it catches fail", AdmissionPages.how(rows[1].match.check, rows[1].state)?.en())
    val cm = read.view(AdmissionTarget("", "v1", "configmaps", true, "shop", "settings")).rows.single()
    assertEquals(AdmissionState.SKIPPED, cm.state)
    assertEquals("May apply: depends on 1 condition", AdmissionPages.doubt(cm.match)?.en())
  }

  @Test
  fun aPolicyBoundTwiceHasARowForEachBindingNamingIt() {
    val policy = Json.parseToJsonElement("""{"metadata": {"name": "labels"}, "spec": {"matchConstraints": {"resourceRules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["configmaps"]}]}}}""").jsonObject
    val bindings = listOf("labels-shop", "labels-all").map { Json.parseToJsonElement("""{"metadata": {"name": "$it"}, "spec": {"policyName": "labels", "validationActions": ["Deny"]}}""").jsonObject }
    val read = AdmissionRead(Admission.policies(AdmissionKind.VALIDATING_POLICY, listOf(policy), bindings))
    val rows = read.view(AdmissionTarget("", "v1", "configmaps", true, "shop", "settings")).rows
    assertEquals(listOf("Validating policy · bound by labels-all · CREATE", "Validating policy · bound by labels-shop · CREATE"), rows.map { AdmissionPages.what(it.match).en() })
  }

  @Test
  fun theTabCountsTheWebhooksThatAreDownAndApplyForCertain() {
    val kyverno = items("kyverno").flatMap { Admission.webhooks(it) }
    val down = AdmissionRead(kyverno, mapOf(kyvernoSvc to AdmissionBackend(0, 2)), mapOf("shop" to mapOf("kubernetes.io/metadata.name" to "shop")))
    val pod = AdmissionTarget("", "v1", "pods", true, "shop", "web-0")
    val cm = AdmissionTarget("", "v1", "configmaps", true, "shop", "settings")
    // Both webhooks on a pod fail closed: two down, in red.
    assertEquals(2, down.view(pod).down)
    assertTrue(down.view(pod).blocking)
    // Fail open only: down, in amber.
    val open = kyverno.map { it.copy(failClosed = false) }
    assertEquals(2, down.copy(checks = open).view(pod).down)
    assertTrue(!down.copy(checks = open).view(pod).blocking)
    // The one on a ConfigMap only may apply (its matchConditions decide): not counted.
    assertEquals(0, down.view(cm).down)
    // Nor is a webhook on a pod whose namespace could not be read.
    val selecting = kyverno.map { c -> c.copy(scopes = c.scopes.map { it.copy(namespaceSelector = Json.parseToJsonElement("""{"matchLabels": {"team": "shop"}}""")) }) }
    assertEquals(0, AdmissionRead(selecting, down.backends, null).view(pod).down)
    // A ready endpoint: none down.
    assertEquals(0, down.copy(backends = mapOf(kyvernoSvc to AdmissionBackend(1, 2))).view(pod).down)
    // Endpoints not read are not known to be down.
    assertEquals(0, down.copy(backends = null).view(pod).down)
    // A policy runs in the API server and is never down.
    val policy = AdmissionCheck(AdmissionKind.VALIDATING_POLICY, "p", "p", listOf(AdmissionScope(listOf(AdmissionRule(listOf("*"), listOf(""), listOf("*"), listOf("pods"))))))
    assertEquals(0, AdmissionRead(listOf(policy), null).view(pod).down)
  }

  @Test
  fun endpointsAreReadyUnlessTheySayNot() {
    val slices =
      Json.parseToJsonElement(
          """
          [{"metadata":{"namespace":"kyverno","labels":{"kubernetes.io/service-name":"kyverno-svc"}},
            "endpoints":[{"conditions":{"ready":true}},{"conditions":{"ready":false}},{"conditions":{}}]},
           {"metadata":{"namespace":"other","labels":{"kubernetes.io/service-name":"kyverno-svc"}},"endpoints":[{"conditions":{"ready":true}}]}]
          """
        )
        .let { (it as JsonArray).map { o -> o as JsonObject } }
    val backends = admissionBackends(listOf(kyvernoSvc.copy(port = 443, path = "/validate"), AdmissionService("cnpg-system", "cnpg-webhook-service")), slices)
    assertEquals(AdmissionBackend(2, 3), backends[kyvernoSvc])
    assertEquals(AdmissionBackend(0, 0), backends[AdmissionService("cnpg-system", "cnpg-webhook-service")])
  }
}
