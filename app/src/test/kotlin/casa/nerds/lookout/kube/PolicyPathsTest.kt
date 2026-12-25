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
import org.junit.Assert.assertNull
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

  /** What is told of a connection of web to [to], the cluster's DNS answering from a pod labelled k8s-app=kube-dns. */
  private fun outside(to: String, vararg policies: Policy, machine: Boolean? = false): List<String> {
    val web = made("web")
    val dns = PathEnd.of(Json.parseToJsonElement("""{"metadata":{"namespace":"kube-system","name":"dns","labels":{"k8s-app":"kube-dns"}},"spec":{"containers":[{"ports":[{"containerPort":53,"protocol":"UDP"}]}]}}""").jsonObject, emptyMap())!!
    val address = Outside.of(to)!!.copy(machine = machine)
    return (PolicyPaths.rows(listOf(PolicyPaths.toOutside(web, address, policies.toList())), "web", address.host) + listOfNotNull(PolicyPaths.nameRow(web, "web", address, dns, policies.toList()))).map(::shown)
  }

  private fun cilium(name: String, egress: String) = policy("""{"endpointSelector":{},"egress":[$egress]}""", name, NetworkPolicies.CILIUM, "CiliumNetworkPolicy")

  @Test
  fun anAddressOutsideTheClusterIsHeldByTheRulesByAddress() {
    val lan = policy("""{"podSelector":{},"policyTypes":["Egress"],"egress":[{"to":[{"ipBlock":{"cidr":"0.0.0.0/0","except":["192.0.2.0/24"]}}],"ports":[{"port":443,"protocol":"TCP"}]}]}""", "lan")
    assertEquals(listOf("+ TCP 443: No policy holds it back"), outside("198.51.100.7"))
    assertEquals(listOf("+ TCP 443: Let out by lan"), outside("198.51.100.7", lan))
    assertEquals("an address left out", listOf("- TCP 443: Not let out: no rule for it in lan"), outside("192.0.2.7", lan))
    assertEquals("another port", listOf("- TCP 5432: Not let out: no rule for it in lan"), outside("198.51.100.7:5432", lan))
    val untold = "? TCP 443: Cannot be told: rules by address, by Service, by cluster or in an order in lan"
    assertEquals("a machine of the cluster", listOf(untold), outside("198.51.100.7", lan, machine = true))
    assertEquals("the address of a name is not known", untold, outside("api.example.com", lan).first())
    val pods = policy("""{"podSelector":{},"policyTypes":["Egress"],"egress":[{"to":[{"namespaceSelector":{}}]}]}""", "pods")
    assertEquals("it is no pod", listOf("- TCP 443: Not let out: no rule for it in pods"), outside("198.51.100.7", pods))
  }

  @Test
  fun aNameIsLetOutByItsRuleOnceCiliumReadsItsAddress() {
    val asks = cilium("dns", """{"toEndpoints":[{"matchLabels":{"k8s:io.kubernetes.pod.namespace":"kube-system"}}],"toPorts":[{"ports":[{"port":"53","protocol":"UDP"}],"rules":{"dns":[{"matchPattern":"*.example.com"}]}}]}""")
    val blind = cilium("dns", """{"toEndpoints":[{"matchLabels":{"k8s:io.kubernetes.pod.namespace":"kube-system"}}],"toPorts":[{"ports":[{"port":"53","protocol":"UDP"}]}]}""")
    val api = cilium("api", """{"toFQDNs":[{"matchName":"api.example.com"}]}""")
    val world = cilium("world", """{"toEntities":["world"]}""")
    assertEquals(listOf("+ TCP 443: Let out by api"), outside("https://api.example.com/v1?x=1", asks, api))
    assertEquals(listOf("+ TCP 443: Let out by api", "? DNS: api lets api.example.com out by its name, but no DNS rule has Cilium read its address: it works only once another pod of the machine asked for it through one"), outside("api.example.com", blind, api))
    assertEquals("any address will do", listOf("+ TCP 443: Let out by world"), outside("api.example.com", blind, world))
    assertEquals(listOf("+ TCP 443: Let out by world", "- DNS: Not let out to ask for example.org: only other names in dns"), outside("example.org", asks, world))
    assertEquals(listOf("- TCP 443: Not let out: no rule for it in api", "- DNS: Not let out: no rule for it in api"), outside("example.org", api))
    assertEquals("a machine is not of the world", listOf("- TCP 443: Not let out: no rule for it in world"), outside("192.0.2.1", world, machine = true))
    assertEquals("the API server is not outside by its name", listOf("- TCP 443: Not let out: no rule for it in kube"), outside("example.org", cilium("kube", """{"toEntities":["kube-apiserver"]}"""), machine = null).take(1))
  }

  @Test
  fun anAddressIsReadAsItIsPasted() {
    fun read(typed: String) = Outside.of(typed)?.let { "${it.host} ${it.port}" }
    assertEquals("api.example.com 443", read(" https://user@API.example.com/v1/items?q=a:b#c "))
    assertEquals("example.com 80", read("http://example.com."))
    assertEquals("192.0.2.7 5432", read("192.0.2.7:5432"))
    assertEquals("2001:db8::7 443", read("2001:db8::7"))
    assertEquals("2001:db8::7 8443", read("[2001:db8::7]:8443"))
    assertEquals("as a server of both IP versions logs it", "192.0.2.7 5432", read("[::ffff:192.0.2.7]:5432"))
    assertEquals("192.0.2.7 443", read("::ffff:192.0.2.7"))
    listOf("", "web", "shop/web", "db.shop.svc", "db.shop.svc.cluster.local", "1.2", "example.com:99999", "a..b", "-a.example.com").forEach { assertNull(it, read(it)) }
  }

  @Test
  fun aPatternCoversOneLabelByStar() {
    fun named(name: String, pattern: String) = Outside(name, 443).isNamed(pattern)
    assertEquals(true, named("api.example.com", "*.example.com"))
    assertEquals(false, named("example.com", "*.example.com"))
    assertEquals(false, named("a.api.example.com", "*.example.com"))
    assertEquals(true, named("api-eu-1.example.com", "api-*-1.Example.com."))
    assertEquals(false, named("api-1.example.com", "api-*-1.example.com"))
    assertEquals(true, named("api.example.com", "*"))
    assertEquals("older versions read two stars as one", null, named("a.api.example.com", "**.example.com"))
    assertEquals(false, named("a.api.example.org", "**.example.com"))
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
    val placed = pods.map { it.copy(ip = if (it.name == "db-1") "10.0.0.8" else "192.0.2.1") }
    assertEquals("db-1", PathApp.at(placed, "10.0.0.8")?.pod)
    assertNull("several share the address of their machine", PathApp.at(placed, "192.0.2.1"))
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
              path == "/api/v1/services" -> Json.parseToJsonElement("""{"items":[{"metadata":{"namespace":"netpol-shop","name":"api"},"spec":{"clusterIP":"10.96.0.12"}}]}""") as JsonObject
              path == "/api/v1/nodes" -> Json.parseToJsonElement("""{"items":[{"status":{"addresses":[{"type":"InternalIP","address":"192.0.2.1"}]}}]}""") as JsonObject
              path == "/apis/networking.k8s.io/v1/ingresses" -> Json.parseToJsonElement("""{"items":[{"metadata":{"namespace":"netpol-shop","name":"site"},"spec":{"rules":[{"host":"*.example.com"}]}}]}""") as JsonObject
              path.endsWith("/httproutes") -> Json.parseToJsonElement("""{"items":[{"metadata":{"namespace":"netpol-shop","name":"shop"},"spec":{"hostnames":["shop.example.com"]}}]}""") as JsonObject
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
    suspend fun out(to: String, vararg admins: ResourceType) = PathReads.read(client, listOf(type), admins.toList(), app("prometheus"), Outside.of(to)!!) { _, kind -> "v1".takeIf { kind == "HTTPRoute" } }
    val away = out("198.51.100.7", admin)
    assertEquals(listOf("TCP 443"), away.there.map { it.title })
    assertTrue(away.back.isEmpty() && away.admin)
    assertEquals(listOf(Ref("Service", "netpol-shop", "api")), out("10.96.0.12:8080").there.map { it.target })
    fun served(report: PathReport) = report.there.filter { it.title != "DNS" }.map { it.target?.kind to it.title }
    assertEquals("a name of the cluster itself", listOf("HTTPRoute" to "netpol-shop/shop"), served(out("shop.example.com")))
    assertEquals("under a wildcard, it may be elsewhere", listOf("Ingress" to "netpol-shop/site", null to "TCP 443"), served(out("www.example.com")).map { (kind, title) -> kind.takeIf { title != "TCP 443" } to title })
    assertEquals("a part of a name is another", listOf("TCP 443"), served(out("example.com")).map { it.second })
    refused.set(true)
    assertTrue(runCatching { PathReads.read(client, listOf(type), emptyList(), app("prometheus"), app("api")) }.exceptionOrNull() is KubeApiException)
  }
}
