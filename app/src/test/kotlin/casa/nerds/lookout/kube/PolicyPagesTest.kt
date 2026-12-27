package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pages of a HorizontalPodAutoscaler, a PodDisruptionBudget and a Namespace, from objects
 * captured on a kind cluster (`src/test/resources/policies/`): in `hp-lab`, a Deployment `web`
 * of two pods under an autoscaler with a metric of each type (kind serves no metrics, so none
 * is read) and a budget that keeps both, a Deployment `api` of three pods of which a quota of
 * four pods lets two run, under a budget of one unavailable, the quota and a LimitRange; and
 * `hp-term`, a namespace being deleted that a ConfigMap's finalizer holds.
 */
class PolicyPagesTest {

  private fun json(name: String) = Json.parseToJsonElement(javaClass.getResource("/policies/$name")!!.readText()).jsonObject

  private fun items(name: String) = (json(name)["items"] as JsonArray).map { it.jsonObject }

  private fun pods(name: String) = items(name).map { KubeClient.json.decodeFromJsonElement(KubePod.serializer(), it) }

  private val now = Instant.parse("2026-12-08T01:00:00Z")

  @Test
  fun anAutoscalerWithoutMetricsSaysSoAndKeepsWhatItWouldWant() {
    val hpa = json("hpa-unread.json")
    val page = Autoscalers.page(hpa, now).en()
    assertEquals("2 replicas, metrics not read", page.headline)
    assertTrue(page.problem!!.startsWith("FailedGetResourceMetric: the HPA was unable to compute the replica count"))
    assertEquals("No metrics-server in this cluster (metrics.k8s.io)", Autoscalers.page(hpa, now).found!!.en())
    assertEquals(listOf(Stat("2", "min"), Stat("4", "max")), page.stats)
    assertEquals(
      listOf(
        "Scale up" to "the most of 100 % per 15 s, 4 pods per 15 s",
        "Scale down" to "waits 5 min · 1 pod per 1 min",
      ),
      page.rows,
    )
    assertEquals(
      listOf(
        "cpu" to "not read of 70 %",
        "requests_per_second" to "not read of 100 · per pod",
        "requests_per_second" to "not read of 2k · Ingress web",
        "queue_messages_ready" to "not read of 30 · outside the cluster",
      ),
      page.entries.map { it.title to it.detail },
    )
    assertEquals(listOf("deployment" to Ref("Deployment", "hp-lab", "web")), page.links)
    assertNull(Autoscalers.page(hpa, now).health)
    // A metric of another object can ask for no pod at all.
    assertEquals(AutoscalerHold("web", 2, 4, floor = 0), Autoscalers.hold(hpa))
    assertTrue("set to 0 by hand, it waits for somebody", Autoscalers.hold(hpa).stopsAt(0))
    assertFalse(Autoscalers.hold(hpa).stopsAt(1))
  }

  /** The captured autoscaler as the controller leaves it once metrics are read and the load stays past its target at the maximum. */
  private fun atMax(): JsonObject {
    val status =
      """{"currentReplicas":4,"desiredReplicas":4,"lastScaleTime":"2026-12-08T00:57:00Z",
      "conditions":[{"type":"AbleToScale","status":"True","reason":"ReadyForNewScale"},
        {"type":"ScalingActive","status":"True","reason":"ValidMetricFound"},
        {"type":"ScalingLimited","status":"True","reason":"TooManyReplicas","message":"the desired replica count is more than the maximum replica count"}],
      "currentMetrics":[
        {"type":"Resource","resource":{"name":"cpu","current":{"averageUtilization":92,"averageValue":"184m"}}},
        {"type":"Pods","pods":{"metric":{"name":"requests_per_second"},"current":{"averageValue":"80"}}},
        {"type":"Object","object":{"describedObject":{"apiVersion":"networking.k8s.io/v1","kind":"Ingress","name":"web"},"metric":{"name":"requests_per_second"},"current":{"value":"1500"}}},
        {"type":"External","external":{"metric":{"name":"queue_messages_ready"},"current":{"averageValue":"12"}}}]}"""
    return JsonObject(json("hpa-unread.json") + ("status" to Json.parseToJsonElement(status)))
  }

  @Test
  fun anAutoscalerAtItsMaximumPastItsTargetNeedsALook() {
    val page = Autoscalers.page(atMax(), now)
    assertEquals(PageHealth.WARN, page.health)
    val en = page.en()
    assertEquals("At its maximum", en.headline)
    assertNull(en.problem)
    // Its maximum is its count.
    assertEquals(listOf(Stat("2", "min"), Stat("4", "max", warn = true)), en.stats)
    assertEquals("the metric that asks for more", listOf(true, false, false, false), page.entries.map { it.look })
    // The headline says that it is at its maximum.
    assertEquals(listOf("Last scale", "Scale up", "Scale down"), en.rows.map { it.first })
    assertEquals("3 min ago", en.rows.toMap()["Last scale"])
    assertEquals(listOf("92 % of 70 %", "80 of 100 · per pod", "1500 of 2k · Ingress web", "12 of 30 · outside the cluster"), en.entries.map { it.detail })
  }

  @Test
  fun anAutoscalerAtItsMaximumThatAsksForNoMoreIsFine() {
    // The controller lets a metric go a tenth past its target before it asks for a replica.
    val content = Json.parseToJsonElement(atMax().toString().replace("\"averageUtilization\":92", "\"averageUtilization\":72").replace("\"status\":\"True\",\"reason\":\"TooManyReplicas\"", "\"status\":\"False\",\"reason\":\"DesiredWithinRange\"")).jsonObject
    assertNull(Autoscalers.page(content, now).health)
    assertEquals("At its maximum", Autoscalers.page(content, now).en().headline)
    assertFalse(Autoscalers.page(content, now).stats.any { it.warn })
    assertFalse(Autoscalers.page(content, now).entries.any { it.look })
    assertFalse(Autoscalers.row(content).look)
  }

  @Test
  fun anAutoscalerThatGoesBackAndForthSaysHowOften() {
    fun scaled(size: Int, times: Int, first: String, last: String) =
      KubeEvent(ObjectMeta(name = "web.$size"), reason = "SuccessfulRescale", message = "New size: $size; reason: All metrics below target", count = times, firstTimestamp = "2026-12-08T${first}Z", lastTimestamp = "2026-12-08T${last}Z")
    fun moves(vararg events: KubeEvent, at: Instant = now) = Autoscalers.page(atMax(), at, events.toList()).en().rows.toMap()["Back and forth"]
    val flapping = arrayOf(scaled(9, 5, "00:12:00", "00:50:00"), scaled(3, 6, "00:10:00", "00:55:00"))
    assertEquals("11 times in 45 min, 3 to 9 pods", moves(*flapping))
    assertNull("a load that rises", moves(*(3..9).map { scaled(it, 1, "00:4$it:00", "00:4$it:00") }.toTypedArray()))
    assertNull("a load that rises, then falls", moves(*(3..9).map { scaled(it, 2, "00:4$it:00", "00:5${9 - it}:00") }.toTypedArray()))
    assertNull("a few times", moves(scaled(9, 2, "00:12:00", "00:50:00"), scaled(3, 3, "00:10:00", "00:55:00")))
    assertNull("a scale now and then", moves(scaled(9, 4, "00:00:00", "00:50:00").copy(firstTimestamp = "2026-12-06T00:00:00Z"), scaled(3, 4, "00:10:00", "00:55:00")))
    assertNull("over", moves(*flapping, at = now.plusSeconds(7_200)))
  }

  @Test
  fun aScaleDownSetToWaitForNothingSaysSo() {
    fun down(rules: String) =
      Autoscalers.page(Json.parseToJsonElement("""{"spec":{"minReplicas":2,"maxReplicas":9,"behavior":{"scaleUp":{"stabilizationWindowSeconds":0},"scaleDown":$rules}},"status":{"currentReplicas":3}}""").jsonObject, now).en().rows.toMap()
    assertEquals("at once", down("""{"stabilizationWindowSeconds":0}""")["Scale down"])
    assertNull("the default of a scale up", down("{}")["Scale up"])
    assertEquals("at once · 1 pod per 1 min", down("""{"stabilizationWindowSeconds":0,"policies":[{"type":"Pods","value":1,"periodSeconds":60}]}""")["Scale down"])
  }

  @Test
  fun metricsAreMatchedByNameWhenTheStatusListsThemInAnotherOrder() {
    val reordered = atMax().let { hpa ->
      val status = hpa["status"]!!.jsonObject
      val read = (status["currentMetrics"] as JsonArray).reversed()
      JsonObject(hpa + ("status" to JsonObject(status + ("currentMetrics" to JsonArray(read)))))
    }
    assertEquals(listOf("92 %", "80", "1500", "12"), Autoscalers.metrics(reordered).map { it.current })
    assertEquals(listOf(true, false, false, false), Autoscalers.metrics(reordered).map { it.over })
  }

  @Test
  fun anAutoscalerSaysItsCountInAnyState() {
    fun page(vararg changes: Pair<String, String>) =
      Autoscalers.page(Json.parseToJsonElement(changes.fold(atMax().toString()) { text, (from, to) -> text.replace(from, to).also { assertTrue(from, it != text) } }).jsonObject, now).en()
    val stuck = page("\"type\":\"AbleToScale\",\"status\":\"True\"" to "\"type\":\"AbleToScale\",\"status\":\"False\"")
    assertEquals("Cannot scale", stuck.headline)
    assertEquals(listOf(Stat("4", "current"), Stat("2", "min"), Stat("4", "max")), stuck.stats)
    assertEquals("Scaling 4 → 0", page("\"desiredReplicas\":4" to "\"desiredReplicas\":0", "\"minReplicas\":2" to "\"minReplicas\":0").headline)
  }

  @Test
  fun anAutoscalerBelowItsMaximumSaysItsCount() {
    val hpa = atMax().let { JsonObject(it + ("spec" to JsonObject(it["spec"]!!.jsonObject + ("maxReplicas" to Json.parseToJsonElement("10"))))) }
    assertEquals("Scaling 4 → 6", Autoscalers.page(JsonObject(hpa + ("status" to JsonObject(hpa["status"]!!.jsonObject + ("desiredReplicas" to Json.parseToJsonElement("6"))))), now).en().headline)
    val page = Autoscalers.page(hpa, now)
    assertEquals("4 replicas", page.en().headline)
    assertEquals("held at its maximum", page.en().rows.toMap()["Range"])
    assertNull(page.health)
    val new = JsonObject(hpa - "status")
    assertEquals("pending", Autoscalers.page(new, now).en().rows.toMap()["Metrics"])
  }

  @Test
  fun aWorkloadsRowOfItsAutoscalerSaysWhatItsPageSays() {
    // At its maximum past its target: the page's headline, amber.
    val held = Autoscalers.row(atMax())
    assertTrue(held.look)
    assertEquals("autoscaler · At max 4 of 4, CPU 92 % of 70 %", held.detail!!.en())
    assertEquals(Ref("HorizontalPodAutoscaler", "hp-lab", "web"), held.target)
    // Metrics not read: amber too, with the page's words.
    assertTrue(Autoscalers.row(json("hpa-unread.json")).look)
    assertEquals("autoscaler · 2 replicas, metrics not read · No metrics-server in this cluster (metrics.k8s.io)", Autoscalers.row(json("hpa-unread.json")).detail!!.en())
    // Its workload put at 0 by a person: off, and nothing to look at.
    val off = Json.parseToJsonElement(json("hpa-unread.json").toString().replace(Regex("\"reason\":\"FailedGet[A-Za-z]*\""), "\"reason\":\"ScalingDisabled\"")).jsonObject
    assertFalse(Autoscalers.row(off).look)
    assertEquals("autoscaler · Off while the workload is at 0", Autoscalers.row(off).detail!!.en())
    assertNull(Autoscalers.state(off).problem)
    // Room left: what it sets and its range, a gray dot.
    val roomy = atMax().let { JsonObject(it + ("spec" to JsonObject(it["spec"]!!.jsonObject + ("maxReplicas" to Json.parseToJsonElement("10"))))) }
    val fine = Autoscalers.row(roomy)
    assertFalse(fine.look)
    assertEquals(true, fine.ok)
    assertEquals("autoscaler · sets 4 replicas, 2 to 10", fine.detail!!.en())
  }

  @Test
  fun severalBudgetsOnAWorkloadSayThatNoEvictionPasses() {
    val rows = Budgets.rows(listOf(json("pdb-allowed.json"), json("pdb-blocked.json")))
    assertEquals(List(2) { "disruption budget · Several cover these pods: no eviction passes" }, rows.map { it.detail!!.en() })
    assertTrue(rows.all { it.look })
    assertEquals(Ref("PodDisruptionBudget", "hp-lab", "api"), rows.first().target)
    assertEquals("one alone says what its page says", listOf(Budgets.row(json("pdb-allowed.json"))), Budgets.rows(listOf(json("pdb-allowed.json"))))
  }

  @Test
  fun aWorkloadsRowOfABudgetSaysWhatItsPageSays() {
    val blocked = Budgets.row(json("pdb-blocked.json"))
    assertTrue(blocked.look)
    assertEquals("disruption budget · No disruption allowed: a drain waits", blocked.detail!!.en())
    val allowed = Budgets.row(json("pdb-allowed.json"))
    assertFalse(allowed.look)
    assertEquals("disruption budget · 1 disruption allowed", allowed.detail!!.en())
    assertEquals(Ref("PodDisruptionBudget", "hp-lab", "api"), allowed.target)
  }

  @Test
  fun theAutoscalerOfAWorkloadIsTheOneThatTargetsIt() {
    val hpa = json("hpa-unread.json")
    assertEquals(hpa, Autoscalers.targeting(listOf(hpa), "Deployment", "web"))
    assertNull(Autoscalers.targeting(listOf(hpa), "Deployment", "api"))
    assertNull(Autoscalers.targeting(listOf(hpa), "StatefulSet", "web"))
  }

  @Test
  fun aBudgetThatKeepsEveryPodBlocksEveryDrain() {
    val pdb = json("pdb-blocked.json")
    val page = Budgets.page(pdb, emptyList())
    assertEquals(PageHealth.WARN, page.health)
    val en = page.en()
    assertEquals("No disruption allowed: a drain waits", en.headline)
    assertEquals(listOf(Stat("2", "healthy"), Stat("2", "kept healthy"), Stat("2", "pods covered")), en.stats)
    assertEquals(listOf("Min available" to "2", "Evictions" to "it keeps every pod it covers, until there are more replicas or the budget is looser", "Selector" to "app=web"), en.rows)
  }

  @Test
  fun aBudgetThatKeepsThemAllSaysThatMoreWouldNotHelp() {
    fun why(spec: String, owners: String = "[]") =
      Budgets.page(Json.parseToJsonElement("""{"metadata":{"name":"db","ownerReferences":$owners},"spec":{$spec},"status":{"disruptionsAllowed":0,"currentHealthy":1,"desiredHealthy":1,"expectedPods":1}}""").jsonObject, emptyList())
        .en()
        .rows
        .single { it.first == "Evictions" }
        .second
    assertEquals("it keeps every pod it covers, however many there are, until the budget is looser", why(""""maxUnavailable":0"""))
    // What its operator will do of it is not known.
    assertEquals("it keeps every pod it covers, so no eviction passes", why(""""minAvailable":1""", """[{"kind":"Cluster","name":"db","controller":true}]"""))
  }

  @Test
  fun aBudgetShortOfHealthyPodsListsThemAndSaysWhatItWaitsFor() {
    val page = Budgets.page(json("pdb-api.json"), pods("pods-api.json")).en()
    assertEquals("No disruption allowed: a drain waits", page.headline)
    assertEquals(
      listOf(
        "Max unavailable" to "1",
        "Evictions" to "2 healthy, 2 kept: one waits until another pod is healthy",
        "Selector" to "app=api,tier in (backend)",
        "Unhealthy pods" to "AlwaysAllow",
      ),
      page.rows,
    )
    assertEquals("Pods covered", page.listTitle)
    assertEquals(2, page.entries.size)
    assertTrue(page.entries.all { it.ok == true && it.detail == "Running" && it.target?.kind == "Pod" && it.target.namespace == "hp-lab" })
  }

  @Test
  fun aBudgetThatLetsOneGoSaysSoQuietly() {
    val pdb = json("pdb-allowed.json")
    val page = Budgets.page(pdb, pods("pods-api.json"))
    assertNull(page.health)
    assertEquals("1 disruption allowed", page.en().headline)
    assertFalse(Budgets.blocks(pdb))
    assertTrue(Budgets.blocks(json("pdb-api.json")))
  }

  @Test
  fun theBudgetsOfAWorkloadAreThoseWhoseSelectorPicksItsPods() {
    val budgets = listOf(json("pdb-blocked.json"), json("pdb-api.json"))
    assertEquals(listOf("web"), Budgets.covering(budgets, mapOf("app" to "web")).map { it["metadata"]!!.jsonObject["name"].toString().trim('"') })
    assertEquals(listOf("api"), Budgets.covering(budgets, mapOf("app" to "api", "tier" to "backend")).map { it["metadata"]!!.jsonObject["name"].toString().trim('"') })
    // The expression of the api budget wants the tier too.
    assertEquals(emptyList<JsonObject>(), Budgets.covering(budgets, mapOf("app" to "api")))
    assertEquals(emptyList<JsonObject>(), Budgets.covering(budgets, emptyMap()))
  }

  @Test
  fun aNamespaceCountsItsPodsAndWhatItHoldsAndSumsItsLimits() {
    val held = mapOf("Deployment" to 2, "ReplicaSet" to 2, "ConfigMap" to 1, "HorizontalPodAutoscaler" to 1, "PodDisruptionBudget" to 2, "Service" to 0)
    val page = Namespaces.page(json("namespace-active.json"), pods("pods-lab.json"), HeldKinds(held, failing = mapOf("Deployment" to 1)), items("limitranges.json"))
    assertNull(page.health)
    val en = page.en()
    assertEquals("Active", en.headline)
    assertEquals(listOf(Stat("4/4", "pods ready"), Stat("12", "objects")), en.stats)
    assertEquals(
      listOf(
        "Container limits" to "default cpu 500m, memory 256Mi · default request cpu 100m, memory 128Mi · max cpu 1, memory 512Mi",
        "PersistentVolumeClaim limits" to "min storage 1Gi · max storage 10Gi",
      ),
      en.rows,
    )
    assertEquals(listOf("Pod", "Deployment", "PodDisruptionBudget", "ReplicaSet", "ConfigMap", "HorizontalPodAutoscaler"), page.holds.map { it.kind })
    assertEquals(listOf(HeldKind("Pod", 4, 0, "ns:hp-lab kind:pod "), HeldKind("Deployment", 2, 1, "ns:hp-lab kind:deploy ")), page.holds.take(2))
  }

  @Test
  fun aNamespaceWhosePodsAreRefusedCountsNone() {
    val held = mapOf("Deployment" to 2, "ConfigMap" to 1)
    val page = Namespaces.page(json("namespace-active.json"), null, HeldKinds(held), emptyList())
    // No "0/0 pods ready", no count of objects that leaves the pods out: the Pods section says why.
    assertEquals(emptyList<Stat>(), page.en().stats)
    assertEquals(listOf("Deployment", "ConfigMap"), page.holds.map { it.kind })
  }

  @Test
  fun aNamespaceBeingDeletedSaysWhatHoldsIt() {
    val page = Namespaces.page(json("namespace-terminating.json"), emptyList(), HeldKinds(), emptyList())
    assertEquals(PageHealth.WARN, page.health)
    assertEquals("Terminating", page.en().headline)
    assertEquals("Held by the finalizer example.com/hold", page.en().problem)
    assertEquals(listOf(HeldKind("ConfigMap", 1, 0, "ns:hp-term kind:${Search.short("ConfigMap")} ")), page.holds)
    assertEquals("1", page.en().stats.single { it.label == "object" }.value)
  }

  @Test
  fun quotasAreUsedAgainstTheirCapFullestFirst() {
    val quotas = Namespaces.quotas(items("quotas.json"))
    assertEquals(listOf("pods", "requests.cpu", "limits.memory", "requests.memory", "count/configmaps"), quotas.map { it.resource })
    val pods = quotas.first()
    assertEquals(QuotaUse("compute", "pods", "4", "4", 1f), pods)
    assertTrue(pods.full)
    assertEquals(0.6f, quotas.first { it.resource == "requests.cpu" }.fraction!!, 0.001f)
    assertEquals(0.375f, quotas.first { it.resource == "limits.memory" }.fraction!!, 0.001f)
    assertFalse(quotas.first { it.resource == "requests.cpu" }.full)
  }

  @Test
  fun aQuotaTellsItsUseInTheUnitOfItsCap() {
    fun used(resource: String, used: String, hard: String): String {
      val quota = Json.parseToJsonElement("""{"metadata":{"name":"q"},"status":{"hard":{"$resource":"$hard"},"used":{"$resource":"$used"}}}""").jsonObject
      return Namespaces.quotas(listOf(quota)).single().also { assertEquals("the cap as written", hard, it.hard) }.used
    }
    assertEquals("13.5Gi", used("requests.memory", "13824Mi", "14Gi"))
    assertEquals("2.8", used("limits.cpu", "2800m", "4"))
    assertEquals("1000m", used("limits.cpu", "1", "1500m"))
    assertEquals("in the same unit already", "768Mi", used("requests.memory", "768Mi", "2048Mi"))
    assertEquals("not at its cap before it is", "13.99Gi", used("requests.memory", "14335Mi", "14Gi"))
    assertEquals("too small for that unit", "5Mi", used("requests.memory", "5Mi", "14Gi"))
    assertEquals("a count", "337", used("pods", "337", "1k"))
    assertEquals("0", used("requests.memory", "0", "14Gi"))
  }

  @Test
  fun aSelectorMatchesLabelsAsTheApiServerDoes() {
    val selector = Json.parseToJsonElement("""{"matchLabels":{"app":"api"},"matchExpressions":[{"key":"tier","operator":"In","values":["backend"]},{"key":"canary","operator":"DoesNotExist"}]}""")
    assertTrue(LabelSelectors.matches(selector, mapOf("app" to "api", "tier" to "backend")))
    assertFalse(LabelSelectors.matches(selector, mapOf("app" to "api", "tier" to "backend", "canary" to "1")))
    assertFalse(LabelSelectors.matches(selector, mapOf("app" to "api", "tier" to "front")))
    assertTrue(LabelSelectors.matches(Json.parseToJsonElement("{}"), mapOf("any" to "pod")))
    assertFalse(LabelSelectors.matches(null, mapOf("any" to "pod")))
  }

  @Test
  fun anAutoscalerOnAQueueMayGoDownToZero() {
    fun hold(type: String, owner: String = "") =
      Autoscalers.hold(Json.parseToJsonElement("""{"metadata":{"name":"mailer"$owner},"spec":{"minReplicas":0,"maxReplicas":5,"metrics":[{"type":"$type"}]}}""").jsonObject)
    assertEquals(AutoscalerHold("mailer", 0, 5, floor = 0), hold("External"))
    assertEquals("its own pods tell nothing at 0", 1, hold("Resource").floor)
    val keda = hold("External", ""","ownerReferences":[{"apiVersion":"keda.sh/v1alpha1","kind":"ScaledObject","name":"mailer","controller":true}]""")
    assertFalse("KEDA wakes it by itself", keda.stopsAt(0))
  }
}
