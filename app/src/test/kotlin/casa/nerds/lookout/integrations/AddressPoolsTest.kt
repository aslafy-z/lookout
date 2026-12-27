package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import okhttp3.Headers.Companion.headersOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressPoolsTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private val samples = Json.parseToJsonElement(File("src/test/resources/address-pools/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun service(name: String = "web", address: String? = "192.0.2.10", created: String = "2026-12-01T00:00:00Z", spec: String = "", labels: String = "", annotations: String = ""): JsonObject {
    val given = address?.let { """{"ip":"$it"}""" }.orEmpty()
    return json(
      """{"metadata":{"namespace":"shop","name":"$name","creationTimestamp":"$created","labels":{$labels},"annotations":{$annotations}},"spec":{"type":"LoadBalancer"$spec},"status":{"loadBalancer":{"ingress":[$given]}}}"""
    )
  }

  /** A pool of Cilium, the ranges of [said] as the operator writes them once it finds it in conflict. */
  private fun pool(name: String, cidr: String, said: String? = null, spec: String = ""): JsonObject {
    val conflict = said?.let { """{"type":"cilium.io/PoolConflict","status":"True","reason":"cidr_overlap","message":"$it"}""" }.orEmpty()
    return json("""{"kind":"CiliumLoadBalancerIPPool","metadata":{"name":"$name","creationTimestamp":"2026-12-01T00:00:00Z"},"spec":{"blocks":[{"cidr":"$cidr"}]$spec},"status":{"conditions":[$conflict]}}""")
  }

  private fun policy(spec: String = "") = json("""{"metadata":{"name":"lan"},"spec":{"loadBalancerIPs":true$spec}}""")

  private fun lease(service: String, renewed: String = "2026-12-25T00:00:00.000000Z", node: String = "node-a", joint: String = ".") =
    json("""{"metadata":{"namespace":"kube-system","name":"cilium-l2announce-shop$joint$service"},"spec":{"holderIdentity":"$node","leaseDurationSeconds":15,"renewTime":"$renewed"}}""")

  private fun problems(services: List<JsonObject>, leases: List<JsonObject>?, policies: List<JsonObject> = listOf(policy()), pools: List<JsonObject> = emptyList(), on: Boolean = false, at: Instant = now): List<AttentionItem.OfModule> =
    AddressPoolsModule.problems(AddressLists(pools, policies, services, leases, on), at)

  /** The lease of another program of the cluster, which goes on. */
  private val scheduler = json("""{"metadata":{"namespace":"kube-system","name":"kube-scheduler"},"spec":{"holderIdentity":"cp-1","leaseDurationSeconds":15,"renewTime":"2026-12-25T00:00:00.000000Z"}}""")

  private fun KindPage.rows() = rows.associate { (label, value) -> label.en() to value.en() }

  private fun KindPage.stats() = stats.map { it.value.en() to it.label.en() }

  @Test
  fun anAddressThatNoMachineAnnouncesFails() {
    val leases = listOf(lease("web"), lease("dashed", joint = "-"), lease("gone", renewed = "2026-12-24T22:00:00.000000Z"), lease("released", renewed = "2026-12-24T22:00:00.000000Z", node = ""))
    val items = problems(listOf(service("web"), service("dashed"), service("gone"), service("never", "192.0.2.11"), service("released")), leases)
    assertEquals(
      listOf("gone" to "No machine announces 192.0.2.10: node-a did, last 2 h ago", "never" to "No machine announces 192.0.2.11", "released" to "No machine announces 192.0.2.10"),
      items.map { it.name to it.message.en() },
    )
    assertTrue(items.all { it.failing })
    assertEquals("Service|shop|gone|address-pool", items.first().id.key)
  }

  @Test
  fun anAddressIsAnnouncedOnlyWhereAPolicyAsksForIt() {
    val another = listOf(lease("another"))
    fun told(service: JsonObject, policy: JsonObject = policy(), leases: List<JsonObject>? = another) = problems(listOf(service), leases, listOf(policy)).map { it.name }
    assertEquals(listOf("web"), told(service()))
    val picks = policy(""","serviceSelector":{"matchLabels":{"reach":"lan"}}""")
    assertTrue(told(service(), picks).isEmpty())
    assertEquals(listOf("web"), told(service(labels = """"reach":"lan""""), picks))
    assertEquals("by its name", listOf("web"), told(service(), policy(""","serviceSelector":{"matchLabels":{"io.kubernetes.service.namespace":"shop","io.kubernetes.service.name":"web"}}""")))
    assertEquals(listOf("web"), told(service(spec = ""","loadBalancerClass":"io.cilium/l2-announcer"""")))
    assertTrue("of another load balancer", told(service(spec = ""","loadBalancerClass":"io.cilium/bgp-control-plane"""")).isEmpty())
    assertTrue("only a machine with one of its pods may announce it", told(service(spec = ""","externalTrafficPolicy":"Local"""")).isEmpty())
    assertTrue("made a minute ago", told(service(created = "2026-12-24T23:59:00Z")).isEmpty())
    assertTrue("no address yet", told(service(address = null)).isEmpty())
    assertTrue("not read", told(service(), leases = null).isEmpty())
    assertTrue("Cilium announces nothing at all", told(service(), leases = emptyList()).isEmpty())
  }

  @Test
  fun anAddressThatPassesFromOneMachineToAnotherIsLeftTheTime() {
    val given = lease("web", node = "")
    assertTrue("its machine stopped a moment ago", problems(listOf(service()), listOf(given)).isEmpty())
    val young = json("""{"metadata":{"name":"lan","creationTimestamp":"2026-12-24T23:58:00Z"},"spec":{"loadBalancerIPs":true}}""")
    assertTrue("its policy was made a moment ago", problems(listOf(service()), listOf(lease("another")), listOf(young)).isEmpty())
    val old = lease("web", renewed = "2026-12-24T22:00:00.000000Z", joint = "-")
    assertTrue("an upgrade changed the name of the lease", problems(listOf(service()), listOf(old, lease("web", node = "node-b"))).isEmpty())
    assertEquals(AddressPools.Announcer("node-b"), AddressPools.announcer(listOf(old, lease("web", node = "node-b")), now))
  }

  @Test
  fun aLeaseLeftBehindByAnAnnouncerThatWasTurnedOffSaysNothing() {
    val left = lease("web", renewed = "2026-12-20T22:00:00.000000Z")
    assertTrue(problems(listOf(service()), listOf(left, scheduler)).isEmpty())
    val status = json("""{"status":{"node":"node-b","serviceName":"web","serviceNamespace":"shop"}}""")
    fun told(vararg statuses: JsonObject, unreached: Txt? = null) = AddressPools.entries(service(), AddressPools.Around(leases = listOf(left), statuses = statuses.toList(), unreached = unreached), now).map { it.title to it.ok }
    assertEquals(listOf("node-b" to null), told(status))
    assertTrue(told().isEmpty())
    assertEquals("one is to announce it", listOf("node-a" to false), told(unreached = raw("No machine announces 192.0.2.10")))
  }

  @Test
  fun aPolicyThatNoMachineMatchesAnyMoreIsToldOnce() {
    val old = lease("web", renewed = "2026-12-24T22:00:00.000000Z", node = "")
    val local = service("local", spec = ""","externalTrafficPolicy":"Local"""")
    val items = problems(listOf(service("web"), service("api"), local, service("new", created = "2026-12-24T23:59:00Z")), listOf(old, scheduler), on = true)
    assertEquals(listOf("lan" to "No machine announces the addresses of its 2 Services"), items.map { it.name to it.message.en() })
    assertEquals("CiliumL2AnnouncementPolicy", items.single().kind)
    assertEquals("No machine announces the address of its 1 Service", problems(listOf(service()), listOf(scheduler), on = true).single().message.en())
    assertTrue("it picks no Service", problems(listOf(local), listOf(scheduler), on = true).isEmpty())
  }

  @Test
  fun theLeasesTellTheTimeWhateverTheDeviceSays() {
    val late = now.plusSeconds(3600)
    assertTrue("the read is an hour old, or the clock an hour ahead", problems(listOf(service()), listOf(lease("web"), scheduler), on = true, at = late).isEmpty())
    val ahead = json("""{"metadata":{"namespace":"shop","name":"left"},"spec":{"renewTime":"2027-06-01T00:00:00.000000Z"}}""")
    assertTrue("a lease dated later than now", problems(listOf(service()), listOf(lease("web"), ahead), on = true).isEmpty())
    val items = problems(listOf(service("gone")), listOf(lease("web"), lease("gone", renewed = "2026-12-24T22:00:00.000000Z")), at = late)
    assertEquals(listOf("No machine announces 192.0.2.10: node-a did, last 2 h ago"), items.map { it.message.en() })
  }

  @Test
  fun theSettingsOfCiliumAreReadOnlyWhenNoMachineAnnounces() {
    val leases = "/apis/coordination.k8s.io/v1/leases"
    val settings = "/api/v1/configmaps"
    served["/apis/cilium.io/v2alpha1/ciliuml2announcementpolicies"] = listOf(policy())
    served["/api/v1/services"] = listOf(service())
    served[settings] = listOf(json("""{"metadata":{"namespace":"kube-system","name":"cilium-config"},"data":{"enable-l2-announcements":"true"}}"""))
    fun read(): AddressLists {
      val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
      return runBlocking { withTimeout(10_000) { AddressPoolsModule.read(kube) { group, kind -> AddressPoolsModule.known.firstOrNull { it.group == group && it.kind == kind }?.versions?.first() } } }
    }
    served[leases] = listOf(lease("web", renewed = "${Instant.now()}"))
    assertEquals(false, read().on)
    assertTrue(asked.none { it == settings })
    served[leases] = listOf(scheduler)
    assertEquals(true, read().on)
    served.remove(settings)
    assertEquals(false, read().on)
  }

  @Test
  fun aPoolThatOverlapsAnotherGivesNothing() {
    val said = "Pool conflicts since range '192.0.2.64/26' overlaps range '192.0.2.0/24' from IP Pool 'first'"
    val item = problems(emptyList(), null, pools = listOf(pool("first", "192.0.2.0/24"), pool("second", "192.0.2.64/26", said))).single()
    assertEquals(Triple("second", "Overlaps first (192.0.2.0/24)", false), Triple(item.name, item.message.en(), item.failing))
    val page = AddressPools.page(pool("second", "192.0.2.64/26", said))
    assertEquals("Gives no new address", page.headline?.en())
    assertEquals(PageHealth.WARN, page.health)
    assertEquals("Overlaps first (192.0.2.0/24)", page.problem?.en())
    assertEquals("Its ranges overlap: 192.0.2.64/26 and 192.0.2.0/24", AddressPools.overlap(pool("first", "192.0.2.64/26", said))?.en())
    assertEquals("in other words", AddressPools.overlap(pool("second", "192.0.2.64/26", "in other words"))?.en())
    assertNull(AddressPools.overlap(pool("first", "192.0.2.0/24")))
  }

  @Test
  fun aPoolSaysWhatIsLeftAndWhoHasOne() {
    val pool = samples.getValue("CiliumLoadBalancerIPPool")
    val takers = AddressPools.Takers(listOf(service("web"), service("api", "198.51.100.12"), service("mail", "203.0.113.9"), service("waits", null)))
    val page = AddressPools.page(pool, takers)
    assertEquals(listOf("2" to "given", "23" to "free"), page.stats())
    assertEquals(
      mapOf("Addresses" to "192.0.2.0/28, 198.51.100.10-198.51.100.20", "For Services with" to "reach=lan, tier notin (test)", "Kept out" to "First and last address of each range"),
      page.rows(),
    )
    assertEquals(listOf(Triple("api", "shop · 198.51.100.12", Ref("Service", "shop", "api")), Triple("web", "shop · 192.0.2.10", Ref("Service", "shop", "web"))), page.entries.map { Triple(it.title, it.detail?.en(), it.target) })
    assertNull(page.health)
    assertNull("not asked for", AddressPools.page(pool).listTitle)
    assertEquals("Disabled, gives no new address", AddressPools.page(pool("off", "192.0.2.0/24", spec = ""","disabled":true""")).stopped?.en())
  }

  @Test
  fun aPoolOfMetalLbReadsTheSame() {
    val pool = samples.getValue("IPAddressPool")
    val named = """"metallb.io/ip-allocated-from-pool":"""
    val takers = AddressPools.Takers(listOf(service("mail", "203.0.113.9", annotations = """$named"office""""), service("ftp", "203.0.113.45"), service("vpn", "203.0.113.10", annotations = """$named"other"""")))
    val page = AddressPools.page(pool, takers)
    assertEquals(listOf("1" to "given", "33" to "free"), page.stats())
    assertEquals(
      mapOf(
        "Addresses" to "203.0.113.8/29, 203.0.113.40-203.0.113.49, 2001:db8::/124",
        "For Services with" to "reach=office / app=mail",
        "Namespaces" to "shop, team=web",
        "Given" to "Only when a Service asks for it",
        "Kept out" to ".0, .255",
      ),
      page.rows(),
    )
    assertEquals(listOf("ftp", "mail"), page.entries.map { it.title })
    assertEquals("a range of IPv6", "> 1M" to "free", AddressPools.page(json("""{"status":{"availableIPv4":0,"availableIPv6":18446744073709551615}}""")).stats().single())
  }

  private val asked = CopyOnWriteArrayList<String>()
  private val served = mutableMapOf<String, List<JsonObject>>()
  private var dated: Instant? = null
  private val server =
    FakeServer().apply {
      dispatcher = { request ->
        val path = request.url.encodedPath
        asked += path
        val name = request.url.queryParameter("fieldSelector")?.takeIf { path.endsWith("/leases") && it.startsWith("metadata.name=") }?.removePrefix("metadata.name=")
        val items = served[path].orEmpty().filter { name == null || it.text("metadata", "name") == name }
        MockResponse(headers = dated?.let { headersOf("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(it.atOffset(ZoneOffset.UTC))) } ?: headersOf(), body = JsonObject(mapOf("items" to JsonArray(items))).toString())
      }
    }

  private fun about(service: JsonObject, vararg found: IntegrationKind): EntryList? {
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject("", "Service", "shop", service.text("metadata", "name").orEmpty(), found.map { Integration(it, raw("")) }) { service }
    return runBlocking { withTimeout(10_000) { AddressPoolsModule.about(of, kube) { group, kind -> AddressPoolsModule.known.firstOrNull { it.group == group && it.kind == kind }?.versions?.first() } } }
  }

  private fun EntryList?.told() = this?.entries?.map { Triple(it.title, it.detail?.en(), it.target?.kind) }

  @Test
  fun aServiceNamesThePoolOfItsAddressAndTheMachineThatAnnouncesIt() {
    served["/apis/cilium.io/v2/ciliumloadbalancerippools"] = listOf(pool("other", "203.0.113.0/24"), samples.getValue("CiliumLoadBalancerIPPool"))
    served["/apis/cilium.io/v2alpha1/ciliuml2announcementpolicies"] = listOf(policy())
    val leases = "/apis/coordination.k8s.io/v1/leases"
    served[leases] = listOf(lease("web", renewed = "${Instant.now()}"), lease("other", node = "node-z"))
    val list = about(service(), IntegrationKind.CILIUM_LB_IPAM)
    assertEquals("Its address", list?.title?.en())
    assertEquals(listOf(Triple("lan", "Pool it is from · 23 free", "CiliumLoadBalancerIPPool"), Triple("node-a", "Announces it on the network", "Node")), list.told())
    assertNull(list?.problem)
    asked.clear()
    assertNull("neither is in the cluster", about(service()))
    assertNull("no address yet", about(service(address = null), IntegrationKind.CILIUM_LB_IPAM))
    assertTrue(asked.isEmpty())
  }

  @Test
  fun thePageOfAServiceSaysOfItsAddressWhatNowSays() {
    served["/apis/cilium.io/v2alpha1/ciliuml2announcementpolicies"] = listOf(policy())
    val leases = "/apis/coordination.k8s.io/v1/leases"
    val time = Instant.now()
    fun page(of: JsonObject = service()) = about(of, IntegrationKind.CILIUM_LB_IPAM)
    val another = lease("another", renewed = "$time")
    val old = lease("web", renewed = "${time.minusSeconds(7_300)}")
    served[leases] = listOf(another)
    assertEquals("No machine announces 192.0.2.10", page()?.problem?.en())
    assertEquals("the head of the page says it", emptyList<Any>(), page().told())
    assertNull("made a minute ago", page(service(created = "${time.minusSeconds(60)}")))
    served[leases] = listOf(another, old)
    assertEquals("No machine announces 192.0.2.10: node-a did, last 2 h ago", page()?.problem?.en())
    assertEquals(listOf(Triple("node-a", "Last to announce it", "Node")), page().told())
    assertNull("only a machine with one of its pods may announce it", page(service(spec = ""","externalTrafficPolicy":"Local"""")))
    // The leases of the other programs of the cluster tell its time.
    served[leases] = listOf(old, json(scheduler.toString().replace("2026-12-25T00:00:00.000000Z", "$time")))
    assertNull("no address of the cluster is announced", page())
    served["/api/v1/configmaps"] = listOf(json("""{"metadata":{"namespace":"kube-system","name":"cilium-config"},"data":{"enable-l2-announcements":"true"}}"""))
    asked.clear()
    assertEquals("one is to be", "No machine announces 192.0.2.10: node-a did, last 2 h ago", page()?.problem?.en())
    assertEquals("the settings tell it: only the leases of the Service are read, by the two names one may have", 2, asked.count { it == leases })
  }

  @Test
  fun aDeviceAheadOfTheClusterFindsNoLeaseLate() {
    served["/apis/cilium.io/v2alpha1/ciliuml2announcementpolicies"] = listOf(policy())
    val time = Instant.now().minusSeconds(3_600)
    served["/apis/coordination.k8s.io/v1/leases"] = listOf(lease("web", renewed = "$time"))
    dated = time
    val list = about(service(), IntegrationKind.CILIUM_LB_IPAM)
    assertNull(list?.problem)
    assertEquals(listOf(Triple("node-a", "Announces it on the network", "Node")), list.told())
  }

  @Test
  fun metalLbWritesWhichMachineAnswers() {
    served["/apis/metallb.io/v1beta1/ipaddresspools"] = listOf(samples.getValue("IPAddressPool"))
    served["/apis/metallb.io/v1beta1/servicel2statuses"] = listOf(samples.getValue("ServiceL2Status"))
    val mail = service("mail", "203.0.113.9")
    val list = about(mail, IntegrationKind.METALLB)
    assertEquals(listOf(Triple("office", "Pool it is from · 33 free", "IPAddressPool"), Triple("node-b", "Announces it on the network · eth0", "Node")), list.told())
    assertEquals("metallb-system", list?.entries?.first()?.target?.namespace)
    assertTrue("nobody asks for a lease of Cilium", asked.none { it.endsWith("/leases") })
    assertEquals(listOf("office"), about(service("ftp", "203.0.113.45"), IntegrationKind.METALLB).told()?.map { it.first })
  }

  @Test
  fun eachIsFoundByItsGroup() {
    assertEquals(listOf(IntegrationKind.CILIUM_LB_IPAM, IntegrationKind.METALLB), Discovery.fromGroups(setOf("cilium.io", "metallb.io", "apps")).map { it.kind })
  }
}
