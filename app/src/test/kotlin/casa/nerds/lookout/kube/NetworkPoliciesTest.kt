package casa.nerds.lookout.kube

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailedException
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The policies of dev/fixtures/netpol.yaml as the kind cluster served them (Kubernetes
 * networking.k8s.io/v1, Cilium cilium.io/v2 from the v1.20.5 CRDs, Calico
 * crd.projectcalico.org/v1 from the v3.33.1 CRDs), with the pods and namespaces it ran.
 */
class NetworkPoliciesTest {

  private fun json(name: String) = Json.parseToJsonElement(javaClass.getResource("/netpol/$name.json")!!.readText()).jsonObject

  private fun items(name: String) = (json(name)["items"] as JsonArray).map { it as JsonObject }

  private val pods = PodInfo.of(json("pods"))
  private val namespaces = NetworkPolicyPages.namespaceLabels(json("namespaces"))

  private fun obj(file: String, name: String) = items(file).single { (it["metadata"] as JsonObject)["name"] == JsonPrimitive(name) }

  private fun policy(file: String, group: String, kind: String, name: String) = NetworkPolicies.read(group, kind, obj(file, name))!!

  private fun page(p: Policy) = NetworkPolicyPages.page(p, Result.success(pods), namespaces).en()

  private fun k8s(name: String) = policy("kubernetes", NetworkPolicies.KUBERNETES, "NetworkPolicy", name)

  private fun cilium(name: String) = policy("cilium", NetworkPolicies.CILIUM, "CiliumNetworkPolicy", name)

  private fun calico(name: String) = policy("calico", NetworkPolicies.CALICO_CRD, "NetworkPolicy", name)

  private fun calicoGlobal(name: String) = policy("calico-global", NetworkPolicies.CALICO_CRD, "GlobalNetworkPolicy", name)

  private val api = Ref("Pod", "netpol-shop", "api-85fbcf8479-vrsp5")
  private val db = Ref("Pod", "netpol-shop", "db-54688f695f-wxmj9")
  private val prometheus = Ref("Pod", "netpol-ops", "prometheus-bdc84f79f-6ghr8")

  private fun KindPageEn.list(title: String) = lists.single { it.first == title }.second

  @Test
  fun aDefaultDenyOfIncomingTrafficSelectsTheWholeNamespace() {
    val page = page(k8s("default-deny-ingress"))
    assertEquals("All incoming denied", page.headline)
    assertEquals(listOf(Stat("4", "pods selected"), Stat("0", "incoming rules"), Stat("0", "outgoing rules")), page.stats)
    assertEquals(listOf("Selects" to "every pod"), page.rows)
    assertEquals(4, page.entries.size)
    assertEquals("kind:pod ns:netpol-shop ", page.search)
    assertEquals(listOf("Incoming" to emptyList<EntryEn>()), page.lists)
  }

  @Test
  fun aKubernetesPolicyInWords() {
    val page = page(k8s("api"))
    assertEquals("Incoming restricted · Outgoing restricted", page.headline)
    assertEquals(listOf(api), page.entries.map { it.target })
    assertEquals("kind:pod ns:netpol-shop app=api ", page.search)
    assertEquals(
      listOf(
        // A named port of an incoming rule is read on the pods the policy picks.
        EntryEn("TCP http (8080)", "From pods app=web in namespace netpol-shop", facts = listOf("Matches" to "web-74fc5cf7f8-blspx, web-74fc5cf7f8-xh8tc")),
        EntryEn("TCP 9090", "From pods app=prometheus in namespaces team=ops", target = prometheus),
      ),
      page.list("Incoming"),
    )
    assertEquals(
      listOf(
        EntryEn("TCP 5432", "To pods app=db in namespace netpol-shop", target = db),
        EntryEn("TCP 32000-32768", "To 10.0.0.0/8 except 10.1.0.0/16"),
      ),
      page.list("Outgoing"),
    )
  }

  @Test
  fun everythingDeniedBothWays() {
    val page = page(k8s("default-deny-all"))
    assertEquals("All incoming denied · All outgoing denied", page.headline)
    assertEquals(listOf(prometheus), page.entries.map { it.target })
  }

  @Test
  fun aCiliumLayer7Rule() {
    val page = page(cilium("api-l7"))
    assertEquals("Incoming restricted", page.headline)
    assertEquals(listOf("Selects" to "app=api", "Description" to "Only GET /public from the web"), page.rows)
    val line = page.list("Incoming").single()
    assertEquals("TCP 8080", line.title)
    assertEquals("From pods app=web in namespace netpol-shop", line.detail)
    assertEquals(listOf("HTTP" to "GET /public", "Matches" to "web-74fc5cf7f8-blspx, web-74fc5cf7f8-xh8tc"), line.facts)
    assertTrue(page.lists.none { it.first == "Outgoing" })
  }

  /** The conditions Cilium's operator writes on a policy of version 1.20. */
  @Test
  fun aPolicyCiliumRefusedIsToldAsNotApplied() {
    fun with(status: String, message: String) =
      NetworkPolicies.read(
        NetworkPolicies.CILIUM,
        "CiliumNetworkPolicy",
        JsonObject(obj("cilium", "api-l7") + ("status" to Json.parseToJsonElement("""{"conditions":[{"type":"Valid","status":"$status","message":"$message"}]}"""))),
      )!!
    val why = "CiliumNetworkPolicy rule cannot have NodeSelector, use CiliumClusterwideNetworkPolicy instead"
    val refused = with("False", why)
    val page = page(refused)
    assertEquals("Refused by Cilium: not applied as written", page.headline)
    assertEquals(why, page.problem)
    assertEquals(PageHealth.WARN, NetworkPolicyPages.page(refused, Result.success(pods), namespaces).health)
    assertEquals("CiliumNetworkPolicy · Refused by Cilium: not applied as written", NetworkPolicyPages.namespaceList(listOf(refused))!!.entries.single().detail?.en())

    val fine = with("True", "Policy validation succeeded")
    assertNull(fine.refused)
    assertEquals(page(cilium("api-l7")).headline, page(fine).headline)
    val pod = NetworkPolicyPages.selected(fine, pods, namespaces).first()
    fun summary(vararg policies: Policy) = NetworkPolicyPages.podRows(NetworkPolicyPages.forPod(policies.toList(), pod, namespaces.getValue(pod.namespace))).first.map { (label, value) -> label.en() to value.en() }
    val every = PolicySpec(PolicySelector.Match(emptyList()), PolicyNamespaces.Own(pod.namespace), setOf(TrafficDirection.INGRESS, TrafficDirection.EGRESS), emptyList())
    val closed = Policy(PolicyFamily.KUBERNETES, "NetworkPolicy", NetworkPolicies.KUBERNETES, pod.namespace, "default-deny", listOf(every))
    val untold = listOf("Incoming and outgoing" to "Cannot be told: Cilium refused api-l7")
    assertEquals("its line says it", emptyList<Pair<String, String>>(), summary(refused))
    assertEquals(untold, summary(refused, closed))
    assertEquals("beside one that isolates nothing", untold, summary(refused, closed.copy(specs = listOf(every.copy(governs = emptySet())))))
    assertTrue(summary(fine, closed).none { it in untold })
  }

  @Test
  fun ciliumEntitiesDenyRulesDnsAndNames() {
    val page = page(cilium("web-edge"))
    assertEquals(
      listOf(
        "From anywhere outside the cluster (world)",
        "From anything in the cluster (cluster)",
        "Denied from 192.0.2.0/24, on any port",
      ),
      page.list("Incoming").map { it.detail },
    )
    // A deny is said in words, with no health glyph: it is no fault.
    assertEquals(null, page.list("Incoming").last().ok)
    val (dns, name) = page.list("Outgoing")
    assertEquals("53", dns.title)
    assertEquals("To pods k8s-app=kube-dns in namespace kube-system", dns.detail)
    assertEquals(listOf("DNS" to "*", "Matches" to "kube-system/coredns-559f6c778d-kcfcc, kube-system/coredns-559f6c778d-m6j4w"), dns.facts)
    assertEquals("To api.example.com", name.detail)
    assertEquals(listOf("ns" to Ref("Namespace", null, "kube-system")), page.links)
  }

  @Test
  fun aClusterwideCiliumPolicySelectsAcrossNamespaces() {
    val p = policy("cilium-clusterwide", NetworkPolicies.CILIUM, "CiliumClusterwideNetworkPolicy", "lockdown")
    val page = page(p)
    // Its empty rule allows nothing: it turns the default deny on.
    assertEquals("All incoming denied", page.headline)
    assertEquals(listOf("Incoming" to emptyList<EntryEn>()), page.lists)
    assertEquals(listOf("netpol-ops", "netpol-shop", "netpol-shop", "netpol-shop", "netpol-shop"), page.entries.map { it.detail })
    assertNull(page.search)
  }

  @Test
  fun aCalicoPolicyWithANamedPort() {
    val page = page(calico("db"))
    assertEquals(listOf(db), page.entries.map { it.target })
    assertEquals(listOf(EntryEn("TCP postgres (5432)", "From pods app=api in namespace netpol-shop", target = api)), page.list("Incoming"))
    assertEquals(listOf(EntryEn("*", "To anywhere, on any port")), page.list("Outgoing"))
    // The default tier is no news.
    assertTrue(page.rows.none { it.first == "Tier" })
  }

  @Test
  fun calicoActionsAndOrder() {
    val page = page(calico("deny-ops"))
    assertEquals(Stat("100", "order"), page.stats.last())
    assertEquals("Incoming restricted", page.headline)
    assertEquals(
      listOf(
        "Logged from all pods in namespaces team=ops, on any port",
        "Denied from all pods in namespaces team=ops, on any port",
        "Left to the next tier, from anywhere, on any port",
      ),
      page.list("Incoming").map { it.detail },
    )
  }

  @Test
  fun aCalicoGlobalPolicyPicksNamespacesByItsExpression() {
    val page = page(calicoGlobal("default-app-policy"))
    assertEquals("All incoming denied · Outgoing restricted", page.headline)
    assertTrue(page.entries.none { it.detail == "kube-system" })
    assertEquals(5, page.entries.size)
    assertEquals(listOf("Selects" to "every pod", "Namespaces" to "projectcalico.org/name,projectcalico.org/name notin (kube-system,calico-system)"), page.rows)
    assertEquals(listOf("To pods k8s-app=kube-dns in any namespace"), page.list("Outgoing").map { it.detail })
  }

  @Test
  fun aCalicoSelectorLookoutCannotReadIsShownAsWritten() {
    val page = page(calicoGlobal("monitoring-scrape"))
    assertEquals(listOf("Selects" to "app == 'prometheus' || role == 'monitoring'", "Namespaces" to "every namespace"), page.rows)
    assertEquals(emptyList<EntryEn>(), page.entries)
    assertEquals("No pod matches its selector.", page.empty)
    assertEquals(listOf(EntryEn("TCP 9000-9100", "To 10.96.0.0/12")), page.list("Outgoing"))
  }

  @Test
  fun podsThatCannotBeReadAreAFailedReadNotAnEmptyList() {
    val refused = KubeApiException(403, "pods is forbidden: User \"jo\" cannot list resource \"pods\" in the namespace \"shop\"")
    val page = NetworkPolicyPages.page(k8s("api"), Result.failure(refused), namespaces)
    // Told as the read that failed, never as a list that holds no pod; refused, in the words other pages give their pods (it reaches other namespaces: the pods of the cluster are read).
    assertEquals(FailureKind.FORBIDDEN, page.failed?.kind)
    assertEquals("These credentials may not list the pods of the cluster.", page.failed?.sentence?.en())
    assertNull(page.empty)
    assertTrue(page.en().stats.none { it.label == "pods selected" })
    // A policy that looks at its namespace alone read the pods of that namespace.
    val own = all.first { it.namespace != null && !NetworkPolicyPages.needsAllPods(it) }
    assertEquals("These credentials may not list the pods in ${own.namespace}.", NetworkPolicyPages.page(own, Result.failure(refused), namespaces).failed?.sentence?.en())
    // A failure the view model already put in its kind is kept as it is.
    val timedOut = ReadFailure.of(java.net.SocketTimeoutException("timeout"))
    assertSame(timedOut, NetworkPolicyPages.page(k8s("api"), Result.failure(ReadFailedException(timedOut)), namespaces).failed)
    // Read, a list with no pod is empty.
    assertNull(NetworkPolicyPages.page(k8s("api"), Result.success(emptyList()), namespaces).failed)
  }

  private val all by lazy {
    items("kubernetes").map { NetworkPolicies.read(NetworkPolicies.KUBERNETES, "NetworkPolicy", it)!! } +
      items("cilium").map { NetworkPolicies.read(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", it)!! } +
      items("cilium-clusterwide").map { NetworkPolicies.read(NetworkPolicies.CILIUM, "CiliumClusterwideNetworkPolicy", it)!! } +
      items("calico").map { NetworkPolicies.read(NetworkPolicies.CALICO_CRD, "NetworkPolicy", it)!! } +
      items("calico-global").map { NetworkPolicies.read(NetworkPolicies.CALICO_CRD, "GlobalNetworkPolicy", it)!! }
  }

  private fun pod(ref: Ref) = pods.single { it.name == ref.name }

  @Test
  fun thePoliciesOfAPodAndWhatTheyMakeOfItsTraffic() {
    val p = NetworkPolicyPages.forPod(all, pod(api), namespaces["netpol-shop"].orEmpty())
    assertEquals(listOf("api", "default-deny-ingress", "api-l7", "lockdown", "deny-ops", "default-app-policy"), p.policies.map { it.policy.name })
    val (rows, entries) = NetworkPolicyPages.podRows(p)
    assertEquals(listOf("Incoming and outgoing" to "Denied unless one of these policies allows it"), rows.en())
    assertEquals(EntryEn("netpol-shop/api", "NetworkPolicy · Incoming restricted · Outgoing restricted", target = Ref("NetworkPolicy", "netpol-shop", "api", "networking.k8s.io")), entries.first().en())
    assertEquals(Ref("CiliumClusterwideNetworkPolicy", null, "lockdown", "cilium.io"), entries[3].target)
  }

  @Test
  fun theNetworkPoliciesOfANamespace() {
    val list = NetworkPolicyPages.namespaceList(all.filter { it.namespace == "netpol-shop" })!!
    assertEquals("Network policies", list.title.en())
    assertEquals(listOf(NetworkPolicies.KUBERNETES, NetworkPolicies.CILIUM, NetworkPolicies.CALICO_CRD), list.entries.map { it.target!!.group }.distinct())
    assertEquals(EntryEn("api", "NetworkPolicy · Incoming restricted · Outgoing restricted", target = Ref("NetworkPolicy", "netpol-shop", "api", "networking.k8s.io")), list.entries.first().en())
    assertNull(NetworkPolicyPages.namespaceList(emptyList()))
  }

  @Test
  fun aPodNoPolicyLetsAnythingIn() {
    val p = NetworkPolicyPages.forPod(all, pod(prometheus), namespaces["netpol-ops"].orEmpty())
    assertEquals(Stance.CLOSED, p.stance(TrafficDirection.INGRESS))
    // The global Calico policy allows DNS out, the Kubernetes one nothing: together, DNS passes.
    assertEquals(Stance.RESTRICTED, p.stance(TrafficDirection.EGRESS))
    assertEquals(listOf("Incoming" to "All denied", "Outgoing" to "Denied unless one of these policies allows it"), NetworkPolicyPages.podRows(p).first.en())
  }

  @Test
  fun aPodOnTheNetworkOfItsMachineIsNotSaidToBeHeldByThem() {
    val p = NetworkPolicyPages.forPod(all.filter { it.name == "default-deny-ingress" }, pod(api), namespaces["netpol-shop"].orEmpty()).copy(onHost = true)
    assertEquals(listOf("Incoming and outgoing" to "Often not applied: the pod is on the network of its machine"), NetworkPolicyPages.podRows(p).first.en())
  }

  @Test
  fun theLineOfTheOnlyPolicySaysWhatItMakesOfTheTraffic() {
    val p = NetworkPolicyPages.forPod(all.filter { it.name == "default-deny-ingress" }, pod(api), namespaces["netpol-shop"].orEmpty())
    val (rows, entries) = NetworkPolicyPages.podRows(p)
    assertEquals(emptyList<Pair<String, String>>(), rows.en())
    assertEquals("NetworkPolicy · All incoming denied", entries.single().en().detail)
  }

  @Test
  fun aPodNoPolicyPicksHasNoRow() {
    val p = NetworkPolicyPages.forPod(all, pod(Ref("Pod", "kube-system", "coredns-559f6c778d-kcfcc")), namespaces["kube-system"].orEmpty())
    assertEquals(emptyList<PodPolicy>(), p.policies)
    assertEquals(Stance.OPEN, p.stance(TrafficDirection.INGRESS))
    assertEquals(emptyList<Pair<String, String>>(), NetworkPolicyPages.podRows(p).first.en())
  }

  /** [obj] with a field no version of the reader knows added to its spec and to each of its rules. */
  private fun withUnknownFields(obj: JsonObject): JsonObject {
    val spec = obj["spec"] as JsonObject
    val rules = listOf("ingress", "egress", "ingressDeny", "egressDeny").filter { spec[it] is JsonArray }
    val newSpec = spec + ("futureField" to JsonPrimitive("x")) + rules.associateWith { k -> JsonArray((spec[k] as JsonArray).map { JsonObject((it as JsonObject) + ("fromTheFuture" to JsonObject(mapOf("a" to JsonPrimitive(1))))) }) }
    return JsonObject(obj + ("spec" to JsonObject(newSpec)))
  }

  @Test
  fun fieldsTheReaderDoesNotKnowChangeNothing() {
    listOf(
      Triple("kubernetes", NetworkPolicies.KUBERNETES, "NetworkPolicy") to "api",
      Triple("cilium", NetworkPolicies.CILIUM, "CiliumNetworkPolicy") to "web-edge",
      Triple("calico", NetworkPolicies.CALICO_CRD, "NetworkPolicy") to "deny-ops",
    ).forEach { (where, name) ->
      val (file, group, kind) = where
      val plain = NetworkPolicies.read(group, kind, obj(file, name))!!
      val extended = NetworkPolicies.read(group, kind, withUnknownFields(obj(file, name)))!!
      assertEquals(page(plain), page(extended))
    }
  }

  /** The policy of [kind] in the namespace `shop` with [spec], as its family's reader takes it. */
  private fun written(group: String, kind: String, spec: String) = NetworkPolicies.read(group, kind, Json.parseToJsonElement("""{"metadata":{"name":"x","namespace":"shop"},"spec":$spec}""").jsonObject)!!.specs.single()

  @Test
  fun aCiliumRuleReachesTheNamespacesItsSelectorAsksFor() {
    fun from(selector: String) =
      (written(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", """{"endpointSelector":{},"ingress":[{"fromEndpoints":[$selector]}]}""").rules.single().peers.single() as PolicyPeer.Pods).let { it.pods to it.namespaces }
    val everyPod = PolicySelector.Match(emptyList())
    fun expression(operator: String, vararg values: String) =
      """{"matchExpressions":[{"key":"k8s:io.kubernetes.pod.namespace","operator":"$operator","values":[${values.joinToString { "\"$it\"" }}]}]}"""
    // Nothing asked of the namespace: the policy's own.
    assertEquals(everyPod to PolicyNamespaces.Own("shop"), from("{}"))
    // The usual way to write "from every namespace".
    assertEquals(everyPod to PolicyNamespaces.Any, from(expression("Exists")))
    assertEquals(everyPod to PolicyNamespaces.Named("ops"), from(expression("In", "ops")))
    val names = SelectorRequirement(NetworkPolicies.NAMESPACE_NAME, SelectorOp.IN, listOf("ops", "web"))
    assertEquals(everyPod to PolicyNamespaces.Matching(PolicySelector.Match(listOf(names))), from(expression("In", "ops", "web")))
    val team = SelectorRequirement("team", SelectorOp.IN, listOf("a"))
    assertEquals(PolicySelector.Match(listOf(SelectorRequirement("app", SelectorOp.IN, listOf("api")))) to PolicyNamespaces.Matching(PolicySelector.Match(listOf(team))), from("""{"matchLabels":{"k8s:io.cilium.k8s.namespace.labels.team":"a","app":"api"}}"""))
  }

  @Test
  fun aDirectionIsClosedOnlyByRulesThatCloseIt() {
    // Cilium turns its default deny on for a list with a rule in it, an empty one included.
    assertEquals(setOf(TrafficDirection.EGRESS), written(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", """{"endpointSelector":{},"ingress":[],"egress":[{}]}""").governs)
    // Calico, without types, governs the directions that have rules, and ingress when none has.
    assertEquals(setOf(TrafficDirection.EGRESS), written(NetworkPolicies.CALICO, "NetworkPolicy", """{"selector":"all()","egress":[{"action":"Allow"}]}""").governs)
    assertEquals(setOf(TrafficDirection.INGRESS, TrafficDirection.EGRESS), written(NetworkPolicies.CALICO, "NetworkPolicy", """{"selector":"all()","ingress":[{"action":"Allow"}],"egress":[{"action":"Allow"}]}""").governs)
    assertEquals(setOf(TrafficDirection.INGRESS), written(NetworkPolicies.CALICO, "NetworkPolicy", """{"selector":"all()"}""").governs)
    // Kubernetes keeps ingress in either case.
    assertEquals(setOf(TrafficDirection.INGRESS, TrafficDirection.EGRESS), written(NetworkPolicies.KUBERNETES, "NetworkPolicy", """{"podSelector":{},"egress":[{}]}""").governs)
  }

  @Test
  fun aPolicyWithoutItsOptionalFieldsReads() {
    val bare = Json.parseToJsonElement("""{"metadata":{"name":"x","namespace":"netpol-shop"}}""").jsonObject
    assertEquals("All incoming denied", page(NetworkPolicies.read(NetworkPolicies.KUBERNETES, "NetworkPolicy", bare)!!).headline)
    assertEquals("Isolates no traffic", page(NetworkPolicies.read(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", bare)!!).headline)
    assertEquals("All incoming denied", page(NetworkPolicies.read(NetworkPolicies.CALICO, "NetworkPolicy", bare)!!).headline)
  }

  @Test
  fun aPolicyIsReadInAVersionItsPageKnows() {
    // A newer version served next to a known one: the known one is read.
    assertEquals("v2", KnownVersions.pick(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", listOf("v3", "v2")))
    assertEquals("v1", KnownVersions.pick(NetworkPolicies.CALICO_CRD, "GlobalNetworkPolicy", listOf("v1")))
    assertEquals("v1", KnownVersions.pick(NetworkPolicies.KUBERNETES, "NetworkPolicy", listOf("v1")))
    assertNull(NetworkPolicies.read(NetworkPolicies.CILIUM, "CiliumEgressGatewayPolicy", obj("cilium", "api-l7")))
  }

  @Test
  fun aPolicyServedOnlyInAnUnknownVersionGetsTheGenericPage() = kotlinx.coroutines.runBlocking {
    val served = ResourceType("CiliumNetworkPolicy", NetworkPolicies.CILIUM, "v3", "ciliumnetworkpolicies", namespaced = true)
    val versions = mapOf(NetworkPolicies.CILIUM to listOf("v3"), NetworkPolicies.CALICO to listOf("v4"))
    val versionOf: VersionOf = { g, k -> KnownVersions.pick(g, k, versions[g].orEmpty()) }
    val read = KnownVersions.pageRead(served, versionOf)
    assertEquals(false, read.designed)
    assertEquals("Lookout's page for CiliumNetworkPolicy does not know version v3 yet; showing the object as it is.", read.note?.en())
    assertEquals(false, KnownVersions.pageRead(served.copy(kind = "GlobalNetworkPolicy", group = NetworkPolicies.CALICO, version = "v4"), versionOf).designed)
  }

  @Test
  fun calicoSelectors() {
    assertEquals(PolicySelector.Match(emptyList()), CalicoSelectors.parse("all()"))
    assertEquals(PolicySelector.Match(listOf(SelectorRequirement("app", SelectorOp.IN, listOf("db")), SelectorRequirement("tier", SelectorOp.NOT_IN, listOf("x")))), CalicoSelectors.parse("app == 'db' && tier != \"x\""))
    assertEquals(PolicySelector.Match(listOf(SelectorRequirement("a", SelectorOp.EXISTS), SelectorRequirement("b", SelectorOp.NOT_EXISTS))), CalicoSelectors.parse("has(a) && !has(b)"))
    assertEquals(PolicySelector.Match(listOf(SelectorRequirement("env", SelectorOp.IN, listOf("prod", "staging")))), CalicoSelectors.parse("env in {'prod', 'staging'}"))
    assertEquals(PolicySelector.Written("(a == 'x')"), CalicoSelectors.parse("(a == 'x')"))
    assertEquals(PolicySelector.Written("a contains 'x'"), CalicoSelectors.parse("a contains 'x'"))
  }
}
