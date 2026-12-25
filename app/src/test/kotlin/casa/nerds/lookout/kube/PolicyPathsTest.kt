package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the policies of dev/fixtures/netpol.yaml, as the kind cluster served them, let through between its pods, and cases of their own. */
class PolicyPathsTest {
  private fun file(name: String) = Json.parseToJsonElement(javaClass.getResource("/netpol/$name.json")!!.readText()).jsonObject

  private fun items(name: String) = (file(name)["items"] as JsonArray).map { it as JsonObject }

  private val namespaces = NetworkPolicyPages.namespaceLabels(file("namespaces"))

  private fun end(pod: JsonObject): PathEnd = PathEnd.of(pod, namespaces[pod.text("metadata", "namespace")])!!

  private fun pod(app: String) = end(items("pods").first { it.text("metadata", "name")!!.startsWith("$app-") })

  private val kubernetes = items("kubernetes").map { NetworkPolicies.read(NetworkPolicies.KUBERNETES, "NetworkPolicy", it)!! }.sortedBy { it.name }
  private val cilium = items("cilium").map { NetworkPolicies.read(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", it)!! }

  private fun policy(spec: String, name: String = "p", group: String = NetworkPolicies.KUBERNETES, kind: String = "NetworkPolicy") =
    NetworkPolicies.read(group, kind, Json.parseToJsonElement("""{"metadata":{"namespace":"shop","name":"$name"},"spec":$spec}""").jsonObject)!!

  private fun made(name: String, spec: String = "{}", ns: String = "shop", labels: Map<String, String>? = emptyMap(), ip: String = "10.0.0.7") =
    PathEnd.of(Json.parseToJsonElement("""{"metadata":{"namespace":"$ns","name":"$name","labels":{"app":"$name"}},"spec":$spec,"status":{"podIP":"$ip"}}""").jsonObject, labels)!!

  /** The rows from [from] to [to], as "title: detail", with "+" for what goes through, "-" for what is stopped, "?" for what cannot be told. */
  private fun rows(from: PathEnd, to: PathEnd, policies: List<Policy>) = PolicyPaths.rows(PolicyPaths.between(from, to, policies), from.pod.labels.getValue("app"), to.pod.labels.getValue("app")).map(::shown)

  private fun shown(e: Entry) = (if (e.ok == null) "?" else if (e.ok == true) "+" else "-") + " ${e.title}: ${e.detail?.en()}"

  @Test
  fun eachPortSaysWhatLetsItInOrStopsIt() {
    assertEquals(listOf("+ TCP 8080 (http): Let in by api", "- TCP 9090 (metrics): Not let in: no rule for it in api, default-deny-ingress"), rows(pod("web"), pod("api"), kubernetes))
    // What stops it is enough: that its own policy lets it out is left out.
    assertEquals(listOf("- TCP 5432 (postgres): Not let in: no rule for it in default-deny-ingress"), rows(pod("api"), pod("db"), kubernetes))
    assertEquals(
      listOf("- TCP 8080 (http): Not let out: no rule for it in default-deny-all\nNot let in: no rule for it in api, default-deny-ingress", "- TCP 9090 (metrics): Not let out: no rule for it in default-deny-all"),
      rows(pod("prometheus"), pod("api"), kubernetes),
    )
    assertEquals("one answer, one row", listOf("+ TCP 8080 (http), TCP 9090 (metrics): No policy holds it back"), rows(pod("web"), pod("api"), emptyList()))
  }

  @Test
  fun theOnlyPolicyOfARowOpensFromIt() {
    val (http, metrics) = PolicyPaths.rows(PolicyPaths.between(pod("web"), pod("api"), kubernetes), "web", "api")
    assertEquals(Ref("NetworkPolicy", "netpol-shop", "api", NetworkPolicies.KUBERNETES), http.target)
    assertEquals(null, metrics.target)
  }

  @Test
  fun ciliumAddsItsRulesAndSaysWhenSomeRequestsPass() {
    assertEquals(listOf("- TCP 8080 (http), TCP 9090 (metrics): Not let out: no rule for it in web-edge"), rows(pod("web"), pod("api"), cilium.filter { it.name == "web-edge" }))
    assertEquals(listOf("+ TCP 8080 (http): Let in by api-l7, for some requests only", "- TCP 9090 (metrics): Not let in: no rule for it in api-l7"), rows(pod("web"), pod("api"), cilium.filter { it.name == "api-l7" }))
    // Every pod of the cluster, whatever the range its deny rule names.
    assertEquals(listOf("+ TCP 80 (http): Let in by web-edge"), rows(pod("api"), pod("web"), cilium))
    val deny = policy("""{"endpointSelector":{},"ingressDeny":[{"fromEndpoints":[{"matchLabels":{"app":"web"}}]}]}""", "no-web", NetworkPolicies.CILIUM, "CiliumNetworkPolicy")
    val allow = policy("""{"podSelector":{},"ingress":[{}]}""", "open")
    val db = made("db", """{"containers":[{"ports":[{"containerPort":5432}]}]}""")
    assertEquals("a denial wins", listOf("- TCP 5432: Denied on its way in by no-web"), rows(made("web"), db, listOf(allow, deny)))
    assertEquals(listOf("+ TCP 5432: Let in by open"), rows(made("api"), db, listOf(allow, deny)))
  }

  @Test
  fun aPodThatCannotAskForNamesIsToldSo() {
    val dns = pod("coredns")
    assertEquals("- DNS: Not let out: no rule for it in api", PolicyPaths.dnsRow(pod("api"), "api", dns, kubernetes)?.let(::shown))
    assertEquals("nothing holds its way out", null, PolicyPaths.dnsRow(pod("web"), "web", dns, kubernetes))
    assertEquals("its rule lets every name through", null, PolicyPaths.dnsRow(pod("web"), "web", dns, cilium))
  }

  @Test
  fun whatDependsOnMoreIsNotTold() {
    val db = made("db", """{"containers":[{"ports":[{"containerPort":5432}]}]}""")
    val byAddress = policy("""{"podSelector":{},"policyTypes":["Egress"],"egress":[{"to":[{"ipBlock":{"cidr":"10.0.0.0/8"}}]}]}""", "lan")
    assertEquals(listOf("? TCP 5432: Cannot be told: rules by address, by Service, by cluster or in an order in lan"), rows(made("web"), db, listOf(byAddress)))
    assertEquals("not its address", listOf("- TCP 5432: Not let out: no rule for it in lan"), rows(made("web"), db.copy(ips = listOf("192.0.2.7")), listOf(byAddress)))
    val calico = policy("""{"selector":"app == 'db'","order":10,"ingress":[{"action":"Allow"}]}""", "tiered", NetworkPolicies.CALICO, "NetworkPolicy")
    assertEquals(listOf("? TCP 5432: Cannot be told: rules by address, by Service, by cluster or in an order in tiered"), rows(made("web"), db, listOf(calico)))
    assertEquals("it does not hold the way out of web", listOf("+ TCP 5432: No policy holds it back"), rows(made("db"), made("web", """{"containers":[{"ports":[{"containerPort":5432}]}]}"""), listOf(calico)))
    val agent = made("agent", """{"hostNetwork":true,"containers":[]}""")
    assertEquals("nothing picks it", listOf("+ TCP 5432: No policy holds it back"), rows(agent, db, emptyList()))
    val closed = policy("""{"podSelector":{"matchLabels":{"app":"agent"}},"policyTypes":["Egress"]}""", "closed")
    assertEquals(listOf("? TCP 5432: agent is on the network of its machine: policies might not apply to it"), rows(agent, db, listOf(closed)))
    val misread = policy("""{"podSelector":{},"policyTypes":["Egress"],"egress":[{"to":[{"ipBlock":{"cidr":"10.0.0/8"}}]}]}""", "lan")
    assertEquals("a range it cannot read", null, PolicyPaths.between(made("web"), db, listOf(misread)).single().through)
  }

  @Test
  fun whatCiliumKnowsAloneIsNotGuessed() {
    val db = made("db", """{"containers":[{"ports":[{"containerPort":80},{"containerPort":9090}]}]}""")
    fun told(spec: String, from: String = "web") = rows(made(from), db, listOf(policy(spec, "p", NetworkPolicies.CILIUM, "CiliumNetworkPolicy")))
    val untold = listOf("? TCP 80, TCP 9090: Cannot be told: rules by address, by Service, by cluster or in an order in p")
    val mesh = """{"endpointSelector":{},"ingress":[{"fromEndpoints":[{"matchLabels":{"app":"web","io.cilium.k8s.policy.cluster":"north"}}]}]}"""
    assertEquals(untold, told(mesh))
    assertEquals("its own labels are enough", listOf("- TCP 80, TCP 9090: Not let in: no rule for it in p"), told(mesh, from = "api"))
    assertEquals(untold, told("""{"endpointSelector":{},"ingress":[{"fromCIDRSet":[{"cidrGroupSelector":{"matchLabels":{"site":"lan"}}}],"toPorts":[{"ports":[{"port":"80"},{"port":"9090"}]}]}]}"""))
    assertEquals(
      "it isolates nothing",
      listOf("+ TCP 80, TCP 9090: No policy holds it back"),
      told("""{"endpointSelector":{},"enableDefaultDeny":{"ingress":false},"ingress":[{"fromCIDRSet":[{"cidrGroupRef":"lan"}]}]}"""),
    )
  }

  @Test
  fun aPolicyCiliumRefusedTellsNothingSure() {
    val db = made("db", """{"containers":[{"ports":[{"containerPort":80}]}]}""")
    fun cilium(spec: String, name: String, valid: String) =
      policy("""$spec,"status":{"conditions":[{"type":"Valid","status":"$valid"}]}""", name, NetworkPolicies.CILIUM, "CiliumNetworkPolicy")
    val closed = """{"endpointSelector":{},"ingress":[{}]}"""
    val denies = """{"endpointSelector":{},"ingressDeny":[{"fromEndpoints":[{}]}]}"""
    assertEquals(listOf("- TCP 80: Not let in: no rule for it in closed"), rows(made("web"), db, listOf(cilium(closed, "closed", "True"))))
    assertEquals(listOf("? TCP 80: Cannot be told: Cilium refused closed"), rows(made("web"), db, listOf(cilium(closed, "closed", "False"))))
    assertEquals("one that holds denies it anyway", listOf("- TCP 80: Denied on its way in by denies"), rows(made("web"), db, listOf(cilium(closed, "closed", "False"), cilium(denies, "denies", "True"))))
    val other = """{"endpointSelector":{"matchLabels":{"app":"api"}},"ingress":[{}]}"""
    assertEquals("it picks neither", listOf("+ TCP 80: No policy holds it back"), rows(made("web"), db, listOf(cilium(other, "other", "False"))))
  }

  @Test
  fun requestsNarrowTheirOwnPortsOnly() {
    val db = made("db", """{"containers":[{"ports":[{"containerPort":80},{"containerPort":9090}]}]}""")
    val some = policy("""{"endpointSelector":{},"ingress":[{"toPorts":[{"ports":[{"port":"80","protocol":"TCP"}],"rules":{"http":[{"path":"/public"}]}},{"ports":[{"port":"9090","protocol":"TCP"}]}]}]}""", "some", NetworkPolicies.CILIUM, "CiliumNetworkPolicy")
    assertEquals(listOf("+ TCP 80: Let in by some, for some requests only", "+ TCP 9090: Let in by some"), rows(made("web"), db, listOf(some)))
  }

  @Test
  fun aNamespacePickedByALabelNeedsItsLabels() {
    val ops = policy("""{"podSelector":{},"ingress":[{"from":[{"namespaceSelector":{"matchLabels":{"team":"ops"}}}]}]}""", "ops")
    val db = made("db", """{"containers":[{"ports":[{"containerPort":5432}]}]}""")
    fun from(labels: Map<String, String>?) = PolicyPaths.between(made("web", ns = "tools", labels = labels), db, listOf(ops)).single().through
    assertEquals(true, from(mapOf("team" to "ops")))
    assertEquals(false, from(emptyMap()))
    assertEquals("they could not be read", null, from(null))
  }

  @Test
  fun aPodThatDeclaresNoPortIsToldForThoseOfTheRules() {
    val db = made("db", """{"containers":[{"name":"db"}]}""")
    val some = policy("""{"podSelector":{"matchLabels":{"app":"db"}},"ingress":[{"from":[{"podSelector":{"matchLabels":{"app":"web"}}}],"ports":[{"port":5432}]},{"from":[{"podSelector":{"matchLabels":{"app":"ops"}}}],"ports":[{"port":9187}]}]}""", "db")
    assertEquals(listOf("+ TCP 5432: Let in by db", "- TCP 9187: Not let in: no rule for it in db"), rows(made("web"), db, listOf(some)))
    assertEquals(listOf("+ *: No policy holds it back"), rows(made("web"), db, emptyList()))
    assertEquals(listOf("- *: Not let in: no rule for it in none"), rows(made("web"), db, listOf(policy("""{"podSelector":{}}""", "none"))))
  }

  @Test
  fun anAppHasOneOfItsPodsAndThoseNearComeFirst() {
    fun line(ns: String, name: String, owner: String?, status: String = "Running", ready: Int = 1) =
      PodSummary(ns, name, "n1", status, ready, 1, 0, meta = PodMeta(name = name, namespace = ns, ownerReferences = listOfNotNull(owner?.let { OwnerReference(kind = it.substringBefore('/'), name = it.substringAfter('/'), controller = true) })))
    val pods =
      listOf(
        line("ops", "grafana-0", "StatefulSet/grafana"),
        line("shop", "db-1", "StatefulSet/db", ready = 0),
        line("shop", "db-0", "StatefulSet/db"),
        line("shop", "web-0", "StatefulSet/web"),
        line("shop", "sync-1", "Job/sync", status = "Completed", ready = 0),
        line("kube-system", "etcd-n1", "Node/n1"),
      )
    val apps = PathApp.of(pods, near = "shop", but = WorkloadRef("StatefulSet", "shop", "web"))
    assertEquals(listOf("shop/db" to "db-0", "ops/grafana" to "grafana-0"), apps.map { "${it.workload.namespace}/${it.workload.name}" to it.pod })
    assertEquals(listOf("grafana"), PathApp.matching(apps, "Ops/graf").map { it.workload.name })
    assertEquals(2, PathApp.matching(apps, " ").size)
  }

  @Test
  fun theTwoAppsAreReadWithThePoliciesOfTheirNamespaces() = runTest {
    val asked = java.util.concurrent.ConcurrentLinkedQueue<String>()
    val refused = java.util.concurrent.atomic.AtomicBoolean(false)
    val server =
      FakeServer().apply {
        dispatcher = { request ->
          val path = request.url.encodedPath
          asked += path
          val pod = items("pods").firstOrNull { path.endsWith("/pods/" + it.text("metadata", "name")) }
          val body =
            when {
              pod != null -> pod
              path.endsWith("/networkpolicies") -> JsonObject(mapOf("items" to JsonArray(items("kubernetes").filter { it.text("metadata", "namespace") == path.split('/')[5] })))
              path == "/api/v1/namespaces/kube-system/pods" -> JsonObject(mapOf("items" to JsonArray(items("pods").filter { it.text("metadata", "labels", "k8s-app") == "kube-dns" })))
              path.startsWith("/api/v1/namespaces/") -> items("namespaces").firstOrNull { it.text("metadata", "name") == path.substringAfterLast('/') }
              path.endsWith("/clusternetworkpolicies") -> JsonObject(mapOf("items" to JsonArray(listOf(JsonPrimitive("one")))))
              else -> null
            }
          if (body == null || (refused.get() && path.endsWith("/networkpolicies"))) MockResponse(code = 403) else MockResponse(body = body.toString())
        }
      }
    val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val type = ResourceType("NetworkPolicy", NetworkPolicies.KUBERNETES, "v1", "networkpolicies", namespaced = true)
    val admin = ResourceType("ClusterNetworkPolicy", NetworkPolicies.ADMIN, "v1alpha2", "clusternetworkpolicies", namespaced = false)
    fun app(name: String) = items("pods").first { it.text("metadata", "name")!!.startsWith("$name-") }.let { PathApp(WorkloadRef("Deployment", it.text("metadata", "namespace")!!, name), it.text("metadata", "name")!!) }
    val report = PathReads.read(client, listOf(type), listOf(admin), app("prometheus"), app("api"))
    assertEquals(listOf("TCP 8080 (http)", "TCP 9090 (metrics)", "DNS"), report.there.map { it.title })
    assertEquals(listOf("TCP 9090 (web)", "DNS"), report.back.map { it.title })
    assertTrue(report.admin)
    assertEquals(emptyList<String>(), report.portless)
    assertEquals(setOf("netpol-ops", "netpol-shop"), asked.filter { it.endsWith("/networkpolicies") }.map { it.split('/')[5] }.toSet())
    refused.set(true)
    assertTrue(runCatching { PathReads.read(client, listOf(type), emptyList(), app("prometheus"), app("api")) }.exceptionOrNull() is KubeApiException)
  }
}
