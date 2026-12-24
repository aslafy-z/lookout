package casa.nerds.lookout.kube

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Admission configurations as their charts install them (cert-manager v1.16, Kyverno 1.13,
 * Gatekeeper 3.17, Istio 1.24, CloudNativePG 1.24), trimmed to the fields the API server matches
 * on, and the ValidatingAdmissionPolicy of dev/fixtures/shell.yaml with a few more policies.
 */
class AdmissionTest {

  private fun items(name: String) = (Json.parseToJsonElement(javaClass.getResource("/admission/$name.json")!!.readText()).jsonObject["items"] as JsonArray).map { it as JsonObject }

  private fun webhooks(name: String) = items(name).flatMap { Admission.webhooks(it) }

  private fun kind(o: JsonObject) = (o["kind"] as JsonPrimitive).content

  private val policies: List<AdmissionCheck> by lazy {
    val all = items("policies")
    Admission.policies(AdmissionKind.VALIDATING_POLICY, all.filter { kind(it) == "ValidatingAdmissionPolicy" }, all.filter { kind(it) == "ValidatingAdmissionPolicyBinding" }) +
      Admission.policies(AdmissionKind.MUTATING_POLICY, all.filter { kind(it) == "MutatingAdmissionPolicy" }, all.filter { kind(it) == "MutatingAdmissionPolicyBinding" })
  }

  private fun pod(namespace: String = "shop", labels: Map<String, String> = emptyMap(), nsLabels: Map<String, String>? = mapOf("kubernetes.io/metadata.name" to namespace)) =
    AdmissionTarget("", "v1", "pods", true, namespace, "web-0", labels, nsLabels)

  private fun deployment(namespace: String = "shop", name: String = "web", nsLabels: Map<String, String>? = mapOf("kubernetes.io/metadata.name" to namespace)) =
    AdmissionTarget("apps", "v1", "deployments", true, namespace, name, emptyMap(), nsLabels)

  private fun names(matches: List<AdmissionMatch>) = matches.map { it.check.name }

  private fun ops(m: AdmissionMatch) = m.ops.map { if (it.subresource.isEmpty()) it.operation else "${it.subresource}:${it.operation}" }

  @Test
  fun readsEveryWebhookOfAConfigurationWithItsDefaults() {
    val cnpg = webhooks("cnpg")
    assertEquals(listOf("mbackup.cnpg.io", "mcluster.cnpg.io", "vcluster.cnpg.io", "vpooler.cnpg.io"), cnpg.map { it.name })
    val cluster = cnpg[1]
    assertEquals(AdmissionKind.MUTATING_WEBHOOK, cluster.kind)
    assertEquals("cnpg-mutating-webhook-configuration", cluster.config)
    // No failurePolicy nor matchPolicy written: Fail and Equivalent, as admissionregistration/v1 defaults them.
    assertTrue(cluster.failClosed)
    assertTrue(cluster.scopes.single().equivalent)
    assertEquals(AdmissionService("cnpg-system", "cnpg-webhook-service", 443, "/mutate-postgresql-cnpg-io-v1-cluster"), cluster.service)
    assertTrue(!webhooks("gatekeeper")[0].failClosed)
  }

  @Test
  fun aSidecarInjectorPicksPodsByTheLabelsOfTheirNamespaceAndTheirOwn() {
    val istio = webhooks("istio")
    // A namespace labelled for injection: the namespace webhook, unless the pod opts out.
    val injected = mapOf("kubernetes.io/metadata.name" to "shop", "istio-injection" to "enabled")
    assertEquals(listOf("namespace.sidecar-injector.istio.io"), names(Admission.matching(istio, pod(nsLabels = injected))))
    assertEquals(emptyList<String>(), names(Admission.matching(istio, pod(labels = mapOf("sidecar.istio.io/inject" to "false"), nsLabels = injected))))
    // A namespace without the label: only a pod that asks for it.
    assertEquals(emptyList<String>(), names(Admission.matching(istio, pod())))
    assertEquals(listOf("object.sidecar-injector.istio.io"), names(Admission.matching(istio, pod(labels = mapOf("sidecar.istio.io/inject" to "true")))))
    // A revision label on the namespace.
    assertEquals(listOf("rev.namespace.sidecar-injector.istio.io"), names(Admission.matching(istio, pod(nsLabels = mapOf("istio.io/rev" to "default")))))
    // The injector acts when pods are made, never on an update or a delete.
    assertEquals(listOf("CREATE"), ops(Admission.matching(istio, pod(nsLabels = injected)).single()))
  }

  @Test
  fun aNamespaceThatCouldNotBeReadLeavesASelectorOfNamespacesInDoubt() {
    val m = Admission.matching(webhooks("istio"), pod(labels = mapOf("sidecar.istio.io/inject" to "true"), nsLabels = null))
    // Each webhook that picks namespaces by label may apply; the pod's own labels still rule one out.
    assertEquals(listOf("rev.namespace.sidecar-injector.istio.io", "namespace.sidecar-injector.istio.io", "object.sidecar-injector.istio.io"), names(m))
    assertTrue(m.all { AdmissionDoubt.NAMESPACE_UNREAD in it.doubts })
  }

  @Test
  fun kyvernoCatchesPodsTheirDebugContainersAndDeploymentScalesOutsideItsOwnNamespace() {
    val kyverno = webhooks("kyverno")
    val onPod = Admission.matching(kyverno, pod())
    assertEquals(listOf("mutate.kyverno.svc-fail", "validate.kyverno.svc-fail"), names(onPod))
    assertEquals(listOf("CREATE", "UPDATE"), ops(onPod[0]))
    // The validating webhook names pods and their ephemeral containers, which take UPDATE only: CONNECT on a pod itself does not exist.
    assertEquals(listOf("CREATE", "UPDATE", "DELETE", "ephemeralcontainers:UPDATE"), ops(onPod[1]))
    val onDeployment = Admission.matching(kyverno, deployment()).single()
    assertEquals("validate.kyverno.svc-fail", onDeployment.check.name)
    assertTrue("scale:UPDATE" in ops(onDeployment))
    // Kyverno's own namespace is left out.
    assertEquals(emptyList<String>(), names(Admission.matching(kyverno, pod(namespace = "kyverno"))))
  }

  @Test
  fun aMatchConditionOnlyMayApply() {
    val cm = AdmissionTarget("", "v1", "configmaps", true, "shop", "settings", emptyMap(), mapOf("kubernetes.io/metadata.name" to "shop"))
    val m = Admission.matching(webhooks("kyverno"), cm).single()
    assertEquals("validate.kyverno.svc-ignore", m.check.name)
    assertEquals(listOf("not-kube-system-controllers"), m.check.conditions)
    assertEquals(setOf(AdmissionDoubt.CONDITION), m.doubts)
  }

  @Test
  fun gatekeeperCatchesEveryKindAtTheVersionItWasWritten() {
    val gatekeeper = webhooks("gatekeeper")
    val crd = AdmissionTarget("postgresql.cnpg.io", "v1", "clusters", true, "db", "main", emptyMap(), mapOf("kubernetes.io/metadata.name" to "db"))
    val m = Admission.matching(gatekeeper, crd).single()
    assertEquals("validation.gatekeeper.sh", m.check.name)
    assertEquals(listOf("CREATE", "UPDATE"), ops(m))
    // A namespace labelled to be ignored, and Gatekeeper's own.
    assertEquals(emptyList<String>(), names(Admission.matching(gatekeeper, crd.copy(namespaceLabels = mapOf("admission.gatekeeper.sh/ignore" to "yes")))))
    // On a pod: its writes and the subresources its rule names, each with the operation it takes.
    val onPod = Admission.matching(gatekeeper, pod()).single()
    assertEquals(listOf("CREATE", "UPDATE", "ephemeralcontainers:UPDATE", "eviction:CREATE", "binding:CREATE"), ops(onPod))
    // A shell, a forward and a proxy are CONNECT, which the rule does not name, and a log is never admitted: none is listed.
    assertTrue(ops(onPod).none { it.startsWith("exec:") || it.startsWith("attach:") || it.startsWith("portforward:") || it.startsWith("proxy:") || it.startsWith("log:") })
  }

  @Test
  fun aNamespaceIsMatchedOnItsOwnLabelsAndOtherClusterObjectsAlways() {
    val gatekeeper = webhooks("gatekeeper")
    val ns = AdmissionTarget("", "v1", "namespaces", false, null, "shop", mapOf("kubernetes.io/metadata.name" to "shop"), null)
    assertEquals(listOf("validation.gatekeeper.sh", "check-ignore-label.gatekeeper.sh"), names(Admission.matching(gatekeeper, ns)))
    assertEquals(emptyList<String>(), names(Admission.matching(gatekeeper, ns.copy(name = "gatekeeper-system", labels = mapOf("kubernetes.io/metadata.name" to "gatekeeper-system")))))
    // A Node has no namespace: a namespaceSelector does not leave it out.
    val node = AdmissionTarget("", "v1", "nodes", false, null, "worker-1", emptyMap(), null)
    assertEquals(listOf("validation.gatekeeper.sh"), names(Admission.matching(gatekeeper, node)))
  }

  @Test
  fun certManagerValidatesItsKindsAndTheirSubresourcesAndMutatesRequestsOnly() {
    val cm = webhooks("cert-manager")
    val cert = AdmissionTarget("cert-manager.io", "v1", "certificates", true, "shop", "web-tls", emptyMap(), mapOf("kubernetes.io/metadata.name" to "shop"))
    assertEquals(listOf("webhook.cert-manager.io"), names(Admission.matching(cm, cert)))
    assertEquals(AdmissionKind.VALIDATING_WEBHOOK, Admission.matching(cm, cert).single().check.kind)
    val request = cert.copy(resource = "certificaterequests", name = "web-tls-1")
    assertEquals(listOf(AdmissionKind.MUTATING_WEBHOOK, AdmissionKind.VALIDATING_WEBHOOK), Admission.matching(cm, request).map { it.check.kind })
    // A namespace that turns validation off.
    assertEquals(listOf(AdmissionKind.MUTATING_WEBHOOK), Admission.matching(cm, request.copy(namespaceLabels = mapOf("cert-manager.io/disable-validation" to "true"))).map { it.check.kind })
    // A Secret of the same namespace is no business of cert-manager's webhook.
    assertEquals(emptyList<String>(), names(Admission.matching(cm, cert.copy(group = "", resource = "secrets"))))
  }

  @Test
  fun anExactMatchPolicyHoldsToTheVersionsItNames() {
    val rule = AdmissionRule(listOf("CREATE"), listOf("apps"), listOf("v1beta1"), listOf("deployments"))
    val target = deployment()
    assertTrue(Admission.catches(rule, equivalent = true, target, AdmissionOp("CREATE")))
    assertTrue(!Admission.catches(rule, equivalent = false, target, AdmissionOp("CREATE")))
  }

  @Test
  fun anEquivalentMatchPolicyStillNeedsAVersionTheGroupServes() {
    val rule = AdmissionRule(listOf("CREATE"), listOf("apps"), listOf("v1beta1"), listOf("deployments"))
    // The group no longer serves v1beta1: nothing to convert the request to, so the rule catches nothing.
    assertTrue(!Admission.catches(rule, equivalent = true, deployment().copy(served = listOf("v1")), AdmissionOp("CREATE")))
    // Served at both: caught through the conversion.
    assertTrue(Admission.catches(rule, equivalent = true, deployment().copy(served = listOf("v1", "v1beta1")), AdmissionOp("CREATE")))
    // A star always catches.
    assertTrue(Admission.catches(rule.copy(versions = listOf("*")), equivalent = true, deployment().copy(served = listOf("v1")), AdmissionOp("CREATE")))
  }

  @Test
  fun resourcesWithStarsNameResourcesAndSubresources() {
    assertTrue(Admission.resourceCatches("*", "pods", ""))
    assertTrue(!Admission.resourceCatches("*", "pods", "exec"))
    assertTrue(Admission.resourceCatches("*/*", "pods", ""))
    assertTrue(Admission.resourceCatches("*/*", "pods", "exec"))
    // A star after the resource catches the resource itself too, as the API server matches it.
    assertTrue(Admission.resourceCatches("pods/*", "pods", ""))
    assertTrue(Admission.resourceCatches("pods/*", "pods", "exec"))
    assertTrue(Admission.resourceCatches("*/scale", "deployments", "scale"))
    assertTrue(!Admission.resourceCatches("*/scale", "deployments", ""))
    assertTrue(!Admission.resourceCatches("pods", "pods", "exec"))
  }

  @Test
  fun aPolicyAppliesThroughItsBindingNarrowedByIt() {
    // The debug container policy is bound to namespaces that refuse them only.
    val refused = pod(namespace = "shell-locked", nsLabels = mapOf("lookout.dev/debug-containers" to "refused"))
    val m = Admission.matching(policies, refused).single()
    assertEquals(AdmissionKind.VALIDATING_POLICY, m.check.kind)
    assertEquals("lookout-no-debug-containers", m.check.binding)
    assertEquals(listOf("Deny"), m.check.actions)
    assertEquals(listOf("ephemeralcontainers:UPDATE"), ops(m))
    assertEquals(emptyList<String>(), names(Admission.matching(policies, pod())))
    // A policy no binding names checks nothing.
    assertTrue(policies.none { it.name == "unbound" })
  }

  @Test
  fun aPolicyLeavesOutWhatItExcludesAndWaitsOnItsConditions() {
    val m = Admission.matching(policies, deployment()).filter { it.check.kind == AdmissionKind.VALIDATING_POLICY }.single()
    assertEquals("replica-limit", m.check.name)
    assertEquals("ConfigMap", m.check.params)
    assertEquals(listOf("Warn", "Audit"), m.check.actions)
    assertEquals(setOf(AdmissionDoubt.CONDITION), m.doubts)
    assertEquals(listOf("CREATE", "UPDATE", "scale:UPDATE"), ops(m))
    // coredns is excluded by name, on the Deployment, not on its scale.
    val coredns = Admission.matching(policies, deployment(namespace = "kube-system", name = "coredns")).single { it.check.name == "replica-limit" }
    assertEquals(listOf("scale:UPDATE"), ops(coredns))
  }

  @Test
  fun aMutatingPolicyIsBoundToTheNamespacesOfATeam() {
    val shop = deployment(nsLabels = mapOf("team" to "shop"))
    val m = Admission.matching(policies, shop).single { it.check.kind == AdmissionKind.MUTATING_POLICY }
    assertEquals("team-label", m.check.name)
    assertTrue(!m.check.failClosed)
    assertEquals(listOf("CREATE"), ops(m))
    assertTrue(Admission.matching(policies, deployment()).none { it.check.kind == AdmissionKind.MUTATING_POLICY })
  }

  @Test
  fun admissionConfigurationsAreNeverSentThroughAdmission() {
    val vwc = AdmissionTarget(Admission.GROUP, "v1", "validatingwebhookconfigurations", false, null, "gatekeeper-validating-webhook-configuration", emptyMap(), null)
    assertEquals(emptyList<String>(), names(Admission.matching(webhooks("gatekeeper"), vwc)))
  }

  @Test
  fun aWebhookWhoseServiceHasNoReadyEndpointBlocksWhenItFailsClosed() {
    val kyverno = webhooks("kyverno")
    val svc = AdmissionService("kyverno", "kyverno-svc")
    assertEquals(AdmissionState.ANSWERS, Admission.state(kyverno[0], mapOf(svc to AdmissionBackend(1, 3))))
    assertEquals(AdmissionState.BLOCKS, Admission.state(kyverno[0], mapOf(svc to AdmissionBackend(0, 3))))
    assertEquals(AdmissionState.SKIPPED, Admission.state(kyverno[2], mapOf(svc to AdmissionBackend(0, 0))))
    assertEquals(AdmissionState.UNKNOWN, Admission.state(kyverno[0], null))
    assertEquals(AdmissionState.UNKNOWN, Admission.state(kyverno[0], emptyMap()))
    // A policy runs in the API server: nothing to be down.
    assertEquals(AdmissionState.ANSWERS, Admission.state(policies.first(), null))
  }

  /** One validating webhook on [rule], with [extra] fields (selectors, policies) as JSON. */
  private fun webhook(rule: String, extra: String = "") =
    Admission.webhooks(Json.parseToJsonElement("""{"kind": "ValidatingWebhookConfiguration", "metadata": {"name": "guard"}, "webhooks": [{"name": "guard.lookout.dev", "rules": [$rule]$extra}]}""").jsonObject)

  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** A `caBundle` of CA certificates that end so many days after [now]. */
  private fun bundle(vararg days: Long): String {
    val pem = days.joinToString("") { HeldCertificate.Builder().certificateAuthority(0).validityInterval(now.minus(Duration.ofDays(400)).toEpochMilli(), now.plus(Duration.ofDays(it)).toEpochMilli()).build().certificatePem() }
    return Base64.getEncoder().encodeToString(pem.toByteArray())
  }

  /** A webhook of `guard/guard-svc` that trusts [ca], with [extra] fields as JSON, read at [now]. */
  private fun trusting(ca: String, extra: String = "") =
    Admission.webhooks(
      Json.parseToJsonElement(
        """{"kind": "ValidatingWebhookConfiguration", "metadata": {"name": "guard"}, "webhooks": [{"name": "guard.lookout.dev", "clientConfig": {"service": {"namespace": "guard", "name": "guard-svc"}, "caBundle": "$ca"}, "rules": []$extra}]}"""
      ).jsonObject,
      now,
    )

  @Test
  fun aWebhookWhoseCaHasEndedIsDownWhateverItsEndpoints() {
    val up = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(2, 2))
    fun state(ca: String, extra: String = "") = Admission.state(trusting(ca, extra).single(), up)
    assertEquals(AdmissionState.BLOCKS, state(bundle(-1)))
    assertEquals(AdmissionState.SKIPPED, state(bundle(-1), """, "failurePolicy": "Ignore""""))
    assertEquals(now.minus(Duration.ofDays(1)), trusting(bundle(-30, -1)).single().caEnded)
    assertEquals("endpoints that could not be read", AdmissionState.BLOCKS, Admission.state(trusting(bundle(-1)).single(), null))
  }

  @Test
  fun aBundleWithOneCaThatLastsIsTrusted() {
    val up = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(2, 2))
    for (ca in listOf(bundle(30), bundle(-1, 30), "", "bm90IGEgY2VydGlmaWNhdGU=", "?")) assertEquals(ca.take(12), AdmissionState.ANSWERS, Admission.state(trusting(ca).single(), up))
  }

  @Test
  fun nowTellsAWebhookWhoseCaHasEnded() {
    val up = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(2, 2))
    val item = Admission.attention(AdmissionRead(trusting(bundle(-1)), up)).singleOrNull()
    assertEquals(AttentionItem.Webhook("ValidatingWebhookConfiguration", "guard", listOf("guard.lookout.dev"), listOf("guard/guard-svc"), failClosed = true, expired = listOf("guard/guard-svc")), item)
  }

  @Test
  fun aWorkloadTellsTheWebhooksDownThatTurnItsPodsAway() {
    val service = """, "clientConfig": {"service": {"namespace": "guard", "name": "guard-svc"}}"""
    val hook = webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods"]}""", service + """, "objectSelector": {"matchLabels": {"app": "web"}}""")
    val down = AdmissionRead(hook, mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(0, 2)), mapOf("shop" to mapOf("kubernetes.io/metadata.name" to "shop")))
    val web = deployment()
    // The Deployment's own writes do not go through it: its pods do, and none can be created.
    val view = down.view(web, podLabels = mapOf("app" to "web"))
    assertEquals(emptyList<AdmissionRow>(), view.rows)
    assertEquals(listOf("guard.lookout.dev"), view.pods.map { it.match.check.name })
    assertTrue(view.shows)
    assertTrue(view.blocking)
    assertEquals(1, view.down)
    assertEquals(1, view.count)
    // Pods it does not pick, a webhook that answers, or a page that is no workload: nothing to tell.
    assertEquals(emptyList<AdmissionRow>(), down.view(web, podLabels = mapOf("app" to "api")).pods)
    assertEquals(emptyList<AdmissionRow>(), down.copy(backends = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(1, 2))).view(web, mapOf("app" to "web")).pods)
    assertFalse(down.view(web).shows)
  }

  @Test
  fun aRefusalNamesTheConfigurationOfItsWebhook() {
    val read = AdmissionRead(webhooks("kyverno") + webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods"]}"""))
    val guard = listOf(Ref("ValidatingWebhookConfiguration", null, "guard", Admission.GROUP))
    assertEquals(guard, Admission.refusers("admission webhook \"guard.lookout.dev\" denied the request: no memory limit", read))
    assertEquals(guard, Admission.refusers("Internal error occurred: failed calling webhook \"guard.lookout.dev\": failed to call webhook: Post \"https://guard-svc.guard.svc:443/?timeout=10s\": context deadline exceeded", read))
    assertEquals("a webhook that is gone since", emptyList<Ref>(), Admission.refusers("admission webhook \"old.lookout.dev\" denied the request: no", read))
    assertEquals("not read yet", emptyList<Ref>(), Admission.refusers("admission webhook \"guard.lookout.dev\" denied the request: no", null))
  }

  @Test
  fun aRefusalNamesItsPolicy() {
    val policy = listOf(Ref("ValidatingAdmissionPolicy", null, "limits", Admission.GROUP))
    assertEquals(policy, Admission.refusers("pods \"web-1\" is forbidden: ValidatingAdmissionPolicy 'limits' with binding 'limits-shop' denied request: no memory limit", null))
    assertEquals("a quota is none", emptyList<Ref>(), Admission.refusers("pods \"web-1\" is forbidden: exceeded quota: small, requested: pods=1, used: pods=4, limited: pods=4", AdmissionRead()))
  }

  @Test
  fun nowTellsEachConfigurationWithWebhooksDown() {
    fun config(kind: String, name: String, hooks: String) = Admission.webhooks(Json.parseToJsonElement("""{"kind": "$kind", "metadata": {"name": "$name"}, "webhooks": [$hooks]}""").jsonObject)
    fun hook(name: String, service: String, extra: String = "") = """{"name": "$name", "clientConfig": {"service": {"namespace": "guard", "name": "$service"}}, "rules": []$extra}"""
    val checks =
      config("ValidatingWebhookConfiguration", "volume-guard", hook("volumes.guard.dev", "guard-svc") + "," + hook("pods.guard.dev", "guard-svc")) +
        config("MutatingWebhookConfiguration", "image-mirror", hook("mirror.guard.dev", "mirror-svc", """, "failurePolicy": "Ignore"""")) +
        config("ValidatingWebhookConfiguration", "answers", hook("ok.guard.dev", "ok-svc")) +
        config("ValidatingWebhookConfiguration", "by-url", """{"name": "url.guard.dev", "clientConfig": {"url": "https://guard.example"}, "rules": []}""")
    val backends = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(0, 2), AdmissionService("guard", "mirror-svc") to AdmissionBackend(0, 1), AdmissionService("guard", "ok-svc") to AdmissionBackend(1, 1))
    val items = Admission.attention(AdmissionRead(checks, backends))
    assertEquals(
      listOf(
        AttentionItem.Webhook("MutatingWebhookConfiguration", "image-mirror", listOf("mirror.guard.dev"), listOf("guard/mirror-svc"), failClosed = false),
        AttentionItem.Webhook("ValidatingWebhookConfiguration", "volume-guard", listOf("volumes.guard.dev", "pods.guard.dev"), listOf("guard/guard-svc"), failClosed = true),
      ),
      items,
    )
    assertEquals(listOf(Severity.WARN, Severity.FAIL), items.map { it.severity })
    // Endpoint slices that could not be read tell nothing down.
    assertEquals(emptyList<AttentionItem>(), Admission.attention(AdmissionRead(checks, backends = null)))
    // One down that fails closed and one that fails open: the open one's Service is told apart.
    val mixed = config("ValidatingWebhookConfiguration", "mixed", hook("a.guard.dev", "guard-svc") + "," + hook("b.guard.dev", "mirror-svc", """, "failurePolicy": "Ignore""""))
    val item = Admission.attention(AdmissionRead(mixed, backends)).single()
    assertTrue(item.failClosed)
    assertEquals(listOf("guard/guard-svc"), item.services)
    assertEquals(listOf("guard/mirror-svc"), item.skipped)
  }

  @Test
  fun aWebhookDownIsListedOnceItStaysDownPastItsGrace() {
    val guard = AttentionItem.Webhook("ValidatingWebhookConfiguration", "volume-guard", listOf("pods.guard.dev"), listOf("guard/guard-svc"), failClosed = true)
    val minute = 60_000L
    // First read down: it waits.
    val first = Admission.lasting(listOf(guard), emptyMap(), null, 10 * minute)
    assertEquals(emptyList<AttentionItem>(), first.items)
    assertEquals(mapOf("ValidatingWebhookConfiguration|volume-guard" to 10 * minute), first.since)
    // Still down 2 minutes on: still waiting; 5 minutes on: listed.
    assertEquals(emptyList<AttentionItem>(), Admission.lasting(listOf(guard), first.since, 10 * minute, 12 * minute).items)
    assertEquals(listOf(guard), Admission.lasting(listOf(guard), first.since, 12 * minute, 15 * minute).items)
    // Back up: forgotten, and a new fall waits again.
    val up = Admission.lasting(emptyList(), first.since, 15 * minute, 17 * minute)
    assertEquals(emptyMap<String, Long>(), up.since)
    assertEquals(emptyList<AttentionItem>(), Admission.lasting(listOf(guard), up.since, 17 * minute, 19 * minute).items)
    // A read long before says nothing of what came between: the wait starts again.
    assertEquals(emptyList<AttentionItem>(), Admission.lasting(listOf(guard), first.since, 10 * minute, 10 * minute + 4 * 60 * minute).items)
  }

  @Test
  fun aRequestNamesTheWriteItMakesOnTheObject() {
    val web = deployment()
    assertEquals(AdmissionOp("UPDATE"), Admission.opOf("PATCH", "/apis/apps/v1/namespaces/shop/deployments/web?dryRun=All", web))
    assertEquals(AdmissionOp("UPDATE", "scale"), Admission.opOf("PATCH", "/apis/apps/v1/namespaces/shop/deployments/web/scale", web))
    assertEquals(AdmissionOp("DELETE"), Admission.opOf("DELETE", "/apis/apps/v1/namespaces/shop/deployments/web", web))
    val pod = AdmissionTarget("", "v1", "pods", true, "shop", "web-1")
    assertEquals(AdmissionOp("CREATE", "eviction"), Admission.opOf("POST", "/api/v1/namespaces/shop/pods/web-1/eviction", pod))
    assertEquals(AdmissionOp("CONNECT", "exec"), Admission.opOf("POST", "/api/v1/namespaces/shop/pods/web-1/exec", pod))
    // Another object (a Job a CronJob starts), another name, a read: nothing the page's checks tell.
    assertEquals(null, Admission.opOf("POST", "/apis/batch/v1/namespaces/shop/jobs", web))
    assertEquals(null, Admission.opOf("PATCH", "/apis/apps/v1/namespaces/shop/deployments/api", web))
    assertEquals(null, Admission.opOf("GET", "/apis/apps/v1/namespaces/shop/deployments/web", web))
  }

  @Test
  fun aWriteSheetTellsTheChecksItsWriteGoesThrough() {
    val service = """, "clientConfig": {"service": {"namespace": "guard", "name": "guard-svc"}}"""
    val updates = webhook("""{"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["UPDATE"], "resources": ["deployments"]}""", service)
    val podsGuard = webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods"]}""", service).map { it.copy(name = "pods.lookout.dev") }
    val down = AdmissionRead(updates + podsGuard, mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(0, 1)), mapOf("shop" to mapOf("kubernetes.io/metadata.name" to "shop")))
    val view = down.view(deployment(), podLabels = emptyMap())
    // An update goes through the webhook down: a row of its own; a delete through none.
    val update = view.through(AdmissionOp("UPDATE"), makesPods = false)!!
    assertEquals(listOf("guard.lookout.dev"), update.down.map { it.match.check.name })
    assertEquals(emptyList<AdmissionRow>(), update.answering + update.unsure)
    assertEquals(emptyList<AdmissionRow>(), update.pods)
    assertEquals(null, view.through(AdmissionOp("DELETE"), makesPods = false))
    // A restart also makes pods, which the pods' webhook turns away.
    assertEquals(listOf("pods.lookout.dev"), view.through(AdmissionOp("UPDATE"), makesPods = true)!!.pods.map { it.match.check.name })
    // A write on another object: only its new pods, if any.
    assertEquals(null, view.through(null, makesPods = false))
    // Answering, the webhook is named on the line of the others.
    val answers = down.copy(backends = mapOf(AdmissionService("guard", "guard-svc") to AdmissionBackend(1, 1))).view(deployment()).through(AdmissionOp("UPDATE"), makesPods = false)!!
    assertEquals(emptyList<AdmissionRow>(), answers.down)
    assertEquals(listOf("guard.lookout.dev"), answers.answering.map { it.match.check.name })
    // Scaled to 0, the pods' webhook is not on the tab, yet a scale up runs into it.
    val idle = down.view(deployment(), podLabels = emptyMap(), creates = false)
    assertEquals(emptyList<AdmissionRow>(), idle.pods)
    assertEquals(listOf("pods.lookout.dev"), idle.through(AdmissionOp("UPDATE", "scale"), makesPods = true)!!.pods.map { it.match.check.name })
    // A rule on every subresource catches a status write the tab does not list.
    val any = webhook("""{"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["UPDATE"], "resources": ["deployments", "deployments/*"]}""", service)
    val status = AdmissionRead(any, down.backends, down.namespaceLabels).view(deployment()).through(AdmissionOp("UPDATE", "status"), makesPods = false)!!
    assertEquals(listOf("guard.lookout.dev"), status.down.map { it.match.check.name })
  }

  @Test
  fun aNamespacesOwnPathsKeepTheirName() {
    val ns = AdmissionTarget("", "v1", "namespaces", false, null, "shop")
    assertEquals(AdmissionOp("UPDATE", "finalize"), Admission.opOf("PUT", "/api/v1/namespaces/shop/finalize", ns))
    assertEquals(AdmissionOp("DELETE"), Admission.opOf("DELETE", "/api/v1/namespaces/shop", ns))
  }

  @Test
  fun anObjectSelectorPicksObjectsByTheirOwnLabels() {
    val hook = webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["*"], "resources": ["configmaps"]}""", """, "objectSelector": {"matchLabels": {"guarded": "yes"}}""")
    val cm = AdmissionTarget("", "v1", "configmaps", true, "shop", "settings", mapOf("guarded" to "yes"), mapOf("kubernetes.io/metadata.name" to "shop"))
    assertEquals(listOf("guard.lookout.dev"), names(Admission.matching(hook, cm)))
    assertEquals(emptyList<String>(), names(Admission.matching(hook, cm.copy(labels = mapOf("guarded" to "no")))))
    assertEquals(emptyList<String>(), names(Admission.matching(hook, cm.copy(labels = emptyMap()))))
  }

  @Test
  fun aNamespaceSelectorPicksByTheLabelsOfTheNamespace() {
    val hook = webhook("""{"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["UPDATE"], "resources": ["deployments"]}""", """, "namespaceSelector": {"matchExpressions": [{"key": "kubernetes.io/metadata.name", "operator": "In", "values": ["media"]}]}""")
    assertEquals(listOf("guard.lookout.dev"), names(Admission.matching(hook, deployment(namespace = "media"))))
    assertEquals(emptyList<String>(), names(Admission.matching(hook, deployment(namespace = "shop"))))
  }

  @Test
  fun aRuleCatchesItsGroupResourceAndOperationsOnly() {
    val hook = webhook("""{"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["DELETE"], "resources": ["statefulsets"], "scope": "Namespaced"}""")
    val sts = AdmissionTarget("apps", "v1", "statefulsets", true, "shop", "db", emptyMap(), mapOf("kubernetes.io/metadata.name" to "shop"))
    assertEquals(listOf("DELETE"), ops(Admission.matching(hook, sts).single()))
    // Another resource of the group, the same resource in another group, a cluster-scoped object.
    assertEquals(emptyList<String>(), names(Admission.matching(hook, deployment())))
    assertEquals(emptyList<String>(), names(Admission.matching(hook, sts.copy(group = "example.com"))))
    assertEquals(emptyList<String>(), names(Admission.matching(hook, sts.copy(namespaced = false, namespace = null))))
  }

  @Test
  fun aRuleThatOverlapsOnlyOnAWriteThatCannotHappenCatchesNothing() {
    // CREATE on exec: a shell is CONNECT.
    assertEquals(emptyList<String>(), names(Admission.matching(webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods/exec"]}"""), pod())))
    // CONNECT on every resource: no object itself takes it.
    val cm = AdmissionTarget("", "v1", "configmaps", true, "shop", "settings", emptyMap(), mapOf("kubernetes.io/metadata.name" to "shop"))
    assertEquals(emptyList<String>(), names(Admission.matching(webhook("""{"apiGroups": ["*"], "apiVersions": ["*"], "operations": ["CONNECT"], "resources": ["*"]}"""), cm)))
    // A log is never admitted, whatever the rule names.
    assertEquals(emptyList<String>(), names(Admission.matching(webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["*"], "resources": ["pods/log"]}"""), pod())))
    // CONNECT on exec is a shell.
    assertEquals(listOf("exec:CONNECT"), ops(Admission.matching(webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CONNECT"], "resources": ["pods/exec"]}"""), pod()).single()))
    // A subresource Lookout does not know may take any operation the rule names.
    assertEquals(listOf("custom:CREATE"), ops(Admission.matching(webhook("""{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods/custom"]}"""), pod()).single()))
  }
}
