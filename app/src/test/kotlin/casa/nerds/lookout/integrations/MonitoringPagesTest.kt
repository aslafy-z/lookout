package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.EntryEn
import casa.nerds.lookout.kube.KindPageEn
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.YamlView
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The monitoring pages against objects and targets read from a kind cluster running the
 * Prometheus operator v0.95.1 and the VictoriaMetrics operator v0.75.2 (dev/fixtures/monitoring.sh).
 */
class MonitoringPagesTest {

  private fun json(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource("/monitoring/$name.json")!!.readText()).jsonObject

  private fun items(name: String): List<JsonObject> = (json(name)["items"] as JsonArray).map { it.jsonObject }

  private val now = Instant.parse("2026-12-08T02:30:00Z")

  private val prometheus = Scraper("Prometheus main", "/api/v1/namespaces/mon-demo/pods/prometheus-main-0:9090/proxy", vm = false)
  private val vmagent = Scraper("vmagent main", "/api/v1/namespaces/mon-demo/services/vmagent-main:8429/proxy", vm = true)

  private val report =
    ScrapeReport(
      listOf(prometheus, vmagent),
      Monitoring.parseTargets(json("targets-prometheus"), prometheus.name, vm = false) + Monitoring.parseTargets(json("targets-vmagent"), vmagent.name, vm = true),
    )

  private fun kindOf(o: JsonObject) = (o["kind"] as JsonPrimitive).contentOrNull!!

  private fun context(monitor: JsonObject): MonitoringContext {
    val kind = kindOf(monitor)
    val candidates =
      when (Monitoring.selects(kind)) {
        "Service" -> items("services")
        "Pod" -> items("pods")
        "Node" -> items("nodes")
        else -> emptyList()
      }
    return MonitoringContext(picked = if (Monitoring.selects(kind) == null) null else MonitoringPages.picked(monitor, kind, candidates), report = report)
  }

  private fun page(name: String, group: String = Monitoring.PROMETHEUS): KindPageEn {
    val o = json(name)
    return MonitoringPages.of(group, kindOf(o), o, context(o), now)!!.en()
  }

  private fun KindPageEn.section(title: String) = sections.single { it.title == title }

  @Test
  fun aServiceMonitorShowsWhatItSelectsItsEndpointsAndItsTargets() {
    val page = page("servicemonitor-web")
    assertEquals("mon-demo", page.rows.first { it.first == "Namespaces" }.second)
    assertEquals("team=web", page.rows.first { it.first == "Selector" }.second)
    val services = page.section("Services it selects")
    assertEquals(listOf("cart", "shop"), services.entries.map { it.title }.sorted())
    assertEquals("kind:svc team=web ns:mon-demo ", services.search)
    assertEquals(listOf("metrics", "http"), page.section("Endpoints").entries.map { it.title })
    assertEquals("/metrics · http · every 15s · 1 relabeling", page.section("Endpoints").entries.first().detail)
    val targets = page.section("Targets").entries
    // Prometheus scrapes it as serviceMonitor/mon-demo/web; vmagent has no conversion of it any more.
    assertTrue(targets.isNotEmpty())
    val cart = targets.first()
    assertEquals(false, cart.ok)
    assertEquals("Nothing serves metrics at that path (404).", cart.detail)
    assertEquals(listOf("Error" to "server returned HTTP status 404 Not Found"), cart.facts)
    assertEquals(Ref("Pod", "mon-demo", cart.target!!.name), cart.target)
    assertTrue(page.headline!!.endsWith("targets up"))
    assertTrue(page.problem!!.endsWith(": Nothing serves metrics at that path (404)."))
  }

  @Test
  fun aMonitorThatSelectsNothingSaysItShortAndItsSelectorOnce() {
    val page = page("servicemonitor-billing")
    assertEquals("Scrapes nothing", page.headline)
    // A short line under the headline; the selector and the namespaces are told once, in their rows.
    assertEquals("Selects no Service", page.problem)
    assertEquals("app=billing", page.rows.first { it.first == "Selector" }.second)
    assertEquals("any namespace", page.rows.first { it.first == "Namespaces" }.second)
    assertEquals(Stat("0", "selected", warn = true), page.stats.first())
    val services = page.section("Services it selects")
    assertEquals("None.", services.empty)
    assertEquals("kind:svc app=billing ", services.search)
    assertTrue(listOf(page.headline, page.problem, services.empty).none { it.orEmpty().contains("app=billing") })
  }

  @Test
  fun aPodMonitorSelectsPodsByExpression() {
    val page = page("podmonitor-shop-pods")
    val pods = page.section("Pods it selects")
    assertTrue(pods.entries.isNotEmpty())
    assertTrue(pods.entries.all { it.title.startsWith("shop-") && it.target?.kind == "Pod" })
    // Search cannot say an expression.
    assertNull(pods.search)
    assertEquals("app in (shop)", page.rows.first { it.first == "Selector" }.second)
  }

  @Test
  fun aProbeListsItsAddressesAndTheirTargets() {
    val page = page("probe-homepage")
    assertEquals(listOf("https://example.org", "https://shop.example.org"), page.section("Addresses").entries.map { it.title })
    assertEquals("blackbox-exporter.mon-demo.svc:9115/probe", page.rows.first { it.first == "Prober" }.second)
    assertEquals("http_2xx", page.rows.first { it.first == "Module" }.second)
    assertEquals("0 of 2 targets up", page.headline)
    assertTrue(page.section("Targets").entries.all { it.ok == false })
  }

  @Test
  fun aScrapeConfigOfV1alpha1ListsItsStaticTargets() {
    val page = page("scrapeconfig-static-nodes")
    assertEquals(listOf("shop.mon-demo.svc:9100", "10.0.0.250:9100"), page.section("Addresses").entries.map { it.title })
    assertEquals("30s", page.rows.first { it.first == "Interval" }.second)
    // Prometheus scrapes it, and vmagent the VMScrapeConfig the VictoriaMetrics operator made of it.
    val targets = page.section("Targets").entries
    assertEquals(listOf("No answer in time.", "No answer in time."), targets.filter { it.ok == false }.map { it.detail })
    assertEquals("2 of 4 targets up", page.headline)
  }

  @Test
  fun aVmScrapeIsScrapedByVmagentOnly() {
    val page = page("vmservicescrape-vm-web", Monitoring.VM)
    val targets = page.section("Targets").entries
    assertTrue(targets.isNotEmpty())
    assertTrue(targets.none { it.detail?.contains("Prometheus") == true })
    assertEquals(listOf("cart", "shop"), page.section("Services it selects").entries.map { it.title }.sorted())
  }

  @Test
  fun aNodeScrapeTakesItsEndpointFromItsSpec() {
    val page = page("vmnodescrape-kubelet", Monitoring.VM)
    assertEquals(listOf(EntryEn("10250", "/metrics/cadvisor · https · every 30s")), page.section("Endpoints").entries)
    assertEquals("1 of 1 targets up", page.headline)
    assertEquals(listOf("lk-mon-control-plane"), page.section("Nodes it selects").entries.map { it.title })
  }

  @Test
  fun withoutAScraperTheTargetsSayWhy() {
    val o = json("servicemonitor-web")
    val page = MonitoringPages.of(Monitoring.PROMETHEUS, "ServiceMonitor", o, MonitoringContext(picked = emptyList(), report = ScrapeReport(emptyList(), emptyList())), now)!!.en()
    assertEquals("No Prometheus or vmagent found to ask for its targets.", page.section("Targets").empty)
  }

  @Test
  fun unknownFieldsChangeNothing() {
    val o = json("servicemonitor-web")
    val spec = o["spec"]!!.jsonObject
    val endpoint = (spec["endpoints"] as JsonArray)[0].jsonObject
    val extra =
      JsonObject(
        o + ("futureField" to JsonPrimitive("x")) +
          ("spec" to JsonObject(spec + ("shards" to JsonPrimitive(3)) + ("endpoints" to JsonArray(listOf(JsonObject(endpoint + ("newKnob" to JsonPrimitive(true)))) + (spec["endpoints"] as JsonArray).drop(1)))))
      )
    assertEquals(MonitoringPages.of(Monitoring.PROMETHEUS, "ServiceMonitor", o, context(o), now)!!.en(), MonitoringPages.of(Monitoring.PROMETHEUS, "ServiceMonitor", extra, context(extra), now)!!.en())
  }

  @Test
  fun missingOptionalFieldsDoNotBreakAPage() {
    for ((group, kinds) in Monitoring.SCRAPE_KINDS + (Monitoring.PROMETHEUS to listOf("Prometheus", "PrometheusAgent", "Alertmanager", "ThanosRuler", "AlertmanagerConfig")) + (Monitoring.VM to listOf("VMAlertmanagerConfig", "VMAuth", "VMUser"))) {
      for (kind in kinds) {
        val bare = Json.parseToJsonElement("""{"kind":"$kind","metadata":{"name":"x","namespace":"y"}}""").jsonObject
        MonitoringPages.of(group, kind, bare, MonitoringContext(picked = emptyList(), report = ScrapeReport(emptyList(), emptyList())), now)!!.en()
      }
    }
  }

  @Test
  fun aPrometheusTellsReplicasStorageAndWhatItSelects() {
    val o = json("prometheus-main")
    val candidates = items("selectable").groupBy(::kindOf)
    val namespaces = items("namespaces").associate { n -> n["metadata"]!!.jsonObject["name"]!!.let { (it as JsonPrimitive).content } to (n["metadata"]!!.jsonObject["labels"] as? JsonObject).orEmpty().mapValues { (it.value as JsonPrimitive).content } }
    val selections = MonitoringPages.selections("Prometheus", o, candidates, namespaces)
    val page = MonitoringPages.server(o, "Prometheus", MonitoringContext(selections = selections, claims = listOf("prometheus-main-db-prometheus-main-0"))).en()
    assertEquals("1 of 1 ready", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("v3.16.0", "version"), Stat("7d", "retention"), Stat("1Gi", "storage")), page.stats)
    assertEquals("7d · at most 900MB", page.rows.first { it.first == "Retention" }.second)
    assertEquals(mapOf("https://prometheus.example.org" to "https://prometheus.example.org"), page.urls)
    assertEquals(
      listOf(
        EntryEn("ServiceMonitor", "2 selected", more = listOf("Objects" to "mon-demo/billing\nmon-demo/web")),
        EntryEn("PodMonitor", "1 selected", search = "kind:podmonitor release=main "),
        EntryEn("Probe", "1 selected", search = "kind:probe release=main ns:mon-demo "),
        EntryEn("ScrapeConfig", "1 selected", search = "kind:scrapeconfig release=main ns:mon-demo "),
        EntryEn("PrometheusRule", "none"),
      ),
      page.entries,
    )
    assertTrue("claim" to Ref("PersistentVolumeClaim", "mon-demo", "prometheus-main-db-prometheus-main-0") in page.links)
    assertTrue("svc" to Ref("Service", "mon-demo", "prometheus-operated") in page.links)
  }

  @Test
  fun whatCouldNotBeReadIsNotTakenForNoneSelected() {
    val o = json("prometheus-main")
    val candidates = items("selectable").groupBy(::kindOf) + ("Probe" to null)
    val page = MonitoringPages.server(o, "Prometheus", MonitoringContext(selections = MonitoringPages.selections("Prometheus", o, candidates, null))).en()
    val told = page.entries.associate { it.title to it.detail }
    assertEquals("its namespaces are picked by their labels, which were not read", "not read", told["ServiceMonitor"])
    assertEquals("1 selected", told["PodMonitor"])
    assertEquals("not read", told["Probe"])
    assertEquals("none", told["PrometheusRule"])
    val auth = json("vmauth-main")
    val users = MonitoringPages.vmAuth(auth, MonitoringContext(selections = listOf(MonitoringPages.vmAuthSelection(auth, null, null)))).en()
    assertEquals(listOf(EntryEn("VMUser", "not read")), users.entries)
    assertTrue(users.stats.isEmpty())
  }

  @Test
  fun anAgentThatSelectsNothingAndAServerWithoutStorage() {
    val o = json("prometheusagent-edge")
    val selections = MonitoringPages.selections("PrometheusAgent", o, items("selectable").groupBy(::kindOf), null)
    val page = MonitoringPages.server(o, "PrometheusAgent", MonitoringContext(selections = selections, runningVersion = "v3.14.0")).en()
    assertEquals("1 of 1 ready", page.headline)
    assertEquals(Stat("none", "storage", warn = true), page.stats.single { it.label == "storage" })
    assertEquals("none", page.entries.first().detail)
    assertEquals(Stat("v3.14.0", "version"), page.stats.first())
    assertEquals("none: lost when a pod restarts", page.rows.first { it.first == "Storage" }.second)
    assertTrue(page.rows.none { it.first == "Version" })
    assertEquals("http://vmsingle-main.mon-demo.svc:8429/api/v1/write", page.rows.first { it.first == "Remote write" }.second)
  }

  @Test
  fun anAlertmanagerAndAThanosRuler() {
    val am = MonitoringPages.server(json("alertmanager-main"), "Alertmanager", MonitoringContext(selections = MonitoringPages.selections("Alertmanager", json("alertmanager-main"), mapOf("AlertmanagerConfig" to listOf(json("alertmanagerconfig-team-web"))), null))).en()
    assertEquals("1 of 1 ready", am.headline)
    assertEquals(listOf(EntryEn("AlertmanagerConfig", "1 selected", search = "kind:alertmanagerconfig alertmanagerConfig=main ns:mon-demo ")), am.entries)
    assertEquals(Stat("5 d", "retention"), am.stats.single { it.label == "retention" })
    val ruler = MonitoringPages.server(json("thanosruler-main"), "ThanosRuler", MonitoringContext()).en()
    assertEquals("dnssrv+_http._tcp.prometheus-operated.mon-demo.svc", ruler.rows.first { it.first == "Query endpoints" }.second)
    assertTrue("statefulset" to Ref("StatefulSet", "mon-demo", "thanos-ruler-main") in ruler.links)
  }

  @Test
  fun aServerNotAvailableSaysWhy() {
    val o = json("prometheus-main")
    val status = o["status"]!!.jsonObject
    val down =
      JsonObject(
        o + ("status" to JsonObject(status + ("availableReplicas" to JsonPrimitive(0)) + ("conditions" to Json.parseToJsonElement("""[{"type":"Available","status":"False","reason":"NoPodReady","message":"shard 0: pod prometheus-main-0: containers with incomplete status: [init-config-reloader]"}]"""))))
      )
    val page = MonitoringPages.server(down, "Prometheus", MonitoringContext()).en()
    assertEquals("0 of 1 ready", page.headline)
    assertEquals("NoPodReady: shard 0: pod prometheus-main-0: containers with incomplete status: [init-config-reloader]", page.problem)
  }

  @Test
  fun alertmanagerConfigsTellReceiversByTypeNeverTheirSettings() {
    val page = MonitoringPages.alertmanagerConfig(json("alertmanagerconfig-team-web"), vm = false).en()
    assertEquals("Routes to slack-web", page.headline)
    assertEquals(listOf(EntryEn("slack-web", "slack"), EntryEn("pager", "email, webhook")), page.entries)
    assertEquals("team=web", page.rows.first { it.first == "Matchers" }.second)
    assertEquals("wait 30s · repeat 4h", page.rows.first { it.first == "Timing" }.second)
    assertEquals("pager · severity=critical", page.rows.first { it.first == "Routes" }.second)
    assertFalse(page.toString().contains("hooks.slack"))
    val vm = MonitoringPages.alertmanagerConfig(json("vmalertmanagerconfig-vm-team-web"), vm = true).en()
    assertEquals(listOf(EntryEn("slack-web", "slack"), EntryEn("blackhole", "sends nowhere")), vm.entries)
    assertEquals("blackhole · severity=none", vm.rows.first { it.first == "Routes" }.second)
  }

  @Test
  fun aVmAuthAndItsUsers() {
    val auth = json("vmauth-main")
    val users = items("vmusers")
    val page = MonitoringPages.vmAuth(auth, MonitoringContext(selections = listOf(MonitoringPages.vmAuthSelection(auth, users, null)))).en()
    assertEquals("Operational", page.headline)
    assertEquals(mapOf("vm.example.org" to "http://vm.example.org"), page.urls)
    assertEquals("v1.155.0", page.rows.first { it.first == "Version" }.second)
    assertEquals("refused", page.rows.first { it.first == "Without credentials" }.second)
    assertEquals(listOf(EntryEn("VMUser", "2 selected", search = "kind:vmuser ")), page.entries)
  }

  @Test
  fun aVmAlertmanagerHasItsOwnPage() {
    val am = json("vmalertmanager-main")
    val selection = MonitoringPages.vmAlertmanagerSelection(am, listOf(json("vmalertmanagerconfig-vm-team-web")), null)
    val page = MonitoringPages.of(Monitoring.VM, "VMAlertmanager", am, MonitoringContext(selections = listOf(selection)), now)!!.en()
    assertEquals(listOf(Stat("1", "replica"), Stat("v0.34.1", "version"), Stat("5 d", "retention"), Stat("none", "storage")), page.stats)
    assertEquals("none: lost when a pod restarts", page.rows.first { it.first == "Storage" }.second)
    // selectAllByDefault with no selector takes every VMAlertmanagerConfig of its namespace.
    assertEquals(listOf(EntryEn("VMAlertmanagerConfig", "1 selected", search = "kind:vmalertmanagerconfig ")), page.entries)
    assertTrue("svc" to Ref("Service", "mon-demo", "vmalertmanager-main") in page.links)
    assertTrue("statefulset" to Ref("StatefulSet", "mon-demo", "vmalertmanager-main") in page.links)
    assertEquals("app.kubernetes.io/name=vmalertmanager,app.kubernetes.io/instance=main", MonitoringPages.vmAlertmanagerPods(am))
  }

  @Test
  fun aVmUserNeverShowsItsPasswordOrToken() {
    val grafana = MonitoringPages.vmUser(json("vmuser-grafana")).en()
    assertEquals("set, from Secret grafana-reader (key password)", grafana.rows.first { it.first == "Password" }.second)
    assertEquals(listOf(EntryEn("VMSingle/main", "/api/v1/query.*, /api/v1/series", target = Ref("VMSingle", "mon-demo", "main", Monitoring.VM))), grafana.entries)
    val ingest = MonitoringPages.vmUser(json("vmuser-ingest")).en()
    assertEquals("set in the object", ingest.rows.first { it.first == "Bearer token" }.second)
    assertFalse(ingest.toString().contains("not-a-real"))
    val yaml = YamlView.render(json("vmuser-ingest"))
    assertFalse(yaml.contains("not-a-real"))
    assertTrue(Regex("bearerToken: \"?<hidden>\"?").containsMatchIn(yaml))
  }

  @Test
  fun aServiceAndAPodSayWhatScrapesThem() {
    val monitors = listOf("ServiceMonitor" to json("servicemonitor-web"), "ServiceMonitor" to json("servicemonitor-billing"), "VMServiceScrape" to json("vmservicescrape-vm-web"), "PodMonitor" to json("podmonitor-shop-pods"))
    val shop = items("services").single { it["metadata"]!!.jsonObject["name"]!!.let { n -> (n as JsonPrimitive).content } == "shop" }
    assertEquals(
      listOf(EntryEn("vm-web", "VMServiceScrape", target = Ref("VMServiceScrape", "mon-demo", "vm-web", Monitoring.VM)), EntryEn("web", "ServiceMonitor", target = Ref("ServiceMonitor", "mon-demo", "web", Monitoring.PROMETHEUS))),
      MonitoringPages.scrapedBy(shop, "Service", monitors).map { it.en() },
    )
    val pod = items("pods").first { it["metadata"]!!.jsonObject["name"]!!.let { n -> (n as JsonPrimitive).content }.startsWith("shop-") }
    assertEquals(listOf("shop-pods"), MonitoringPages.scrapedBy(pod, "Pod", monitors).map { it.title })
  }

  @Test
  fun nowListsTargetsDownAndMonitorsThatSelectNothing() {
    val web = json("servicemonitor-web")
    val targets = Monitoring.targetsOf(report, Monitoring.PROMETHEUS, "ServiceMonitor", "mon-demo", "web")
    val down = MonitoringPages.scrapeTrouble(web, Monitoring.PROMETHEUS, "ServiceMonitor", 2, targets, now)!!
    assertFalse(down.failing)
    assertTrue(down.message.en().contains("targets down: Nothing serves metrics at that path (404)."))
    assertTrue(Subject("Service", "mon-demo", "cart") in down.subjects)
    val billing = json("servicemonitor-billing")
    assertEquals("No Service in any namespace has app=billing.", MonitoringPages.scrapeTrouble(billing, Monitoring.PROMETHEUS, "ServiceMonitor", 0, emptyList(), now)!!.message.en())
    // Just created: it may be waiting for what it selects.
    assertNull(MonitoringPages.scrapeTrouble(billing, Monitoring.PROMETHEUS, "ServiceMonitor", 0, emptyList(), Instant.parse("2026-12-08T01:00:30Z")))
    assertNull(MonitoringPages.scrapeTrouble(billing, Monitoring.PROMETHEUS, "ServiceMonitor", null, emptyList(), now))
  }

  @Test
  fun aKindInAVersionThePageDoesNotKnowGetsTheGenericPage() {
    assertEquals("v1", KnownVersions.pick(Monitoring.PROMETHEUS, "ServiceMonitor", listOf("v2", "v1")))
    assertNull(KnownVersions.pick(Monitoring.PROMETHEUS, "ServiceMonitor", listOf("v2")))
    assertEquals("v1alpha1", KnownVersions.pick(Monitoring.PROMETHEUS, "ScrapeConfig", listOf("v1alpha1")))
    assertNull(KnownVersions.pick(Monitoring.PROMETHEUS, "AlertmanagerConfig", listOf("v1beta1")))
    assertEquals("v1beta1", KnownVersions.pick(Monitoring.VM, "VMUser", listOf("v1", "v1beta1")))
    // A ServiceMonitor served only at v2 opens on the generic page, read as served, with the line that says why.
    val served = ResourceType("ServiceMonitor", Monitoring.PROMETHEUS, "v2", "servicemonitors", namespaced = true)
    val read = kotlinx.coroutines.runBlocking { KnownVersions.pageRead(served) { g, k -> KnownVersions.pick(g, k, listOf("v2")) } }
    assertFalse(read.designed)
    assertEquals(served, read.type)
    assertEquals("Lookout's page for ServiceMonitor does not know version v2 yet; showing the object as it is.", read.note!!.en())
  }

  @Test
  fun scrapeErrorsInPlainWords() {
    assertEquals("Nothing listens on that port.", Monitoring.errorText("dial tcp 10.96.106.220:9100: connect: connection refused").en())
    assertEquals("Its certificate is not trusted.", Monitoring.errorText("x509: certificate signed by unknown authority").en())
    assertEquals("It refuses the scrape: credentials missing or wrong.", Monitoring.errorText("server returned HTTP status 401 Unauthorized").en())
    assertEquals("something new", Monitoring.errorText("something new").en())
  }

  @Test
  fun selectorsMatchAsTheApiServerDoes() {
    val selector = Json.parseToJsonElement("""{"matchLabels":{"a":"1"},"matchExpressions":[{"key":"b","operator":"NotIn","values":["x"]},{"key":"c","operator":"Exists"}]}""")
    assertTrue(Monitoring.matches(selector, mapOf("a" to "1", "c" to "")))
    assertFalse(Monitoring.matches(selector, mapOf("a" to "1", "b" to "x", "c" to "")))
    assertFalse(Monitoring.matches(selector, mapOf("a" to "1")))
    assertTrue(Monitoring.matches(null, emptyMap()))
  }
}
