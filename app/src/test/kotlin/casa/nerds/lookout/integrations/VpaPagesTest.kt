package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PodList
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The VerticalPodAutoscaler page, row and Now item, on objects read from a kind cluster with the
 * upstream VPA CRDs of vertical-pod-autoscaler-1.8.1 installed. No recommender ran there: the
 * statuses were written by hand after the upstream examples, with `kubectl patch --subresource=status`.
 */
class VpaPagesTest {

  private fun text(name: String) = javaClass.getResource("/vpa/$name")!!.readText()

  private fun json(name: String) = Json.parseToJsonElement(text(name)).jsonObject

  private fun items(name: String) = (json(name)["items"] as JsonArray).map { it.jsonObject }

  private val pods = KubeClient.json.decodeFromString(PodList.serializer(), text("pods.json")).items

  private fun podsOf(kind: String, name: String) = pods.filter { it.workload.kind == kind && it.workload.name == name }

  private val hpas = items("hpas.json")

  /** The last OOM kill of the worker happened at 00:59:21. */
  private val now = Instant.parse("2026-12-08T01:10:00Z")

  @Test
  fun aVpaThatFightsAnHpa() {
    val page = Vpas.page(json("vpa-api.json"), podsOf("Deployment", "api"), hpas)!!
    val en = page.en()
    assertEquals("Fights an autoscaler", en.headline)
    assertEquals("api scales on CPU too: they fight", en.problem)
    assertEquals(PageHealth.WARN, page.health)
    assertEquals(
      listOf(
        "Updates" to "Recreate: evicts pods to give them new requests",
      ),
      en.rows,
    )
    assertEquals(listOf("deployment" to Ref("Deployment", "vpa-lab", "api")), en.links)
    val api = en.entries.first { it.title == "api" }
    assertEquals("memory request below its target", api.detail)
    assertEquals(listOf("CPU" to "target 143m, from 25m to 612m · requests 50m", "Memory" to "target 410 MiB, from 250 MiB to 1.0 GiB · requests 64 MiB"), api.facts)
    assertEquals(listOf("Allowed" to "CPU 25m to 1 core · memory 64 MiB to 1.0 GiB", "Controls" to "cpu, memory · requests and limits"), api.more)
    val proxy = en.entries.first { it.title == "proxy" }
    assertEquals("Off for this container", proxy.detail)
    assertTrue(proxy.facts.isEmpty())
  }

  @Test
  fun theRowOfAWorkloadSaysTheModeTheBiggestGapAndTheFight() {
    val row = Vpas.row(json("vpa-api.json"), podsOf("Deployment", "api"), hpas)
    assertTrue(row.look)
    assertEquals(Ref(Vpas.KIND, "vpa-lab", "api", Vpas.GROUP), row.target)
    val en = row.en()
    assertEquals("vertical autoscaler · Recreate · memory requests 64 MiB, VPA targets 410 MiB", en.detail)
    assertEquals(listOf("HPA" to "api scales on CPU too: they fight"), en.facts)
  }

  @Test
  fun aVpaThatOnlyRecommendsFightsNothing() {
    val cache = json("vpa-cache.json")
    assertTrue(Vpas.fights(cache, hpas).isEmpty())
    val page = Vpas.page(cache, podsOf("StatefulSet", "cache"), hpas)!!.en()
    assertEquals("Recommends only", page.headline)
    assertTrue(page.rows.contains("Confidence" to "low, too little history yet"))
    assertEquals("Off: recommends only, changes no pod", page.rows.first { it.first == "Updates" }.second)
    // CPU is 9 times over its target, memory 4 times: CPU is told first.
    assertEquals("CPU request above its target", page.entries.single().detail)
    val row = Vpas.row(cache, podsOf("StatefulSet", "cache"), hpas)
    assertFalse(row.look)
    assertEquals("nothing is waited for", true, row.ok)
    assertEquals("vertical autoscaler · Off · CPU requests 100m, VPA targets 11m", row.en().detail)
  }

  @Test
  fun aVpaWhoseTargetIsGoneCannotWork() {
    val page = Vpas.page(json("vpa-orphan.json"), emptyList(), hpas)!!.en()
    assertEquals("Cannot work", page.headline)
    assertEquals("FailedGetScale: Cannot read targetRef. Reason: deployments.apps \"gone\" not found", page.problem)
    assertEquals(
      listOf(
        "Updates" to "Auto: evicts pods to give them new requests, as Recreate",
        "Recommendation" to "not yet",
        "Pods matched" to "none",
        "Config" to "not supported",
      ),
      page.rows,
    )
    assertTrue(page.entries.isEmpty())
    // The generic list of conditions reads the recommender's troubles as troubles.
    assertEquals(mapOf("NoPodsMatched" to false, "RecommendationProvided" to false, "ConfigUnsupported" to false), ObjectFacts.conditions(json("vpa-orphan.json")).associate { it.type to it.healthy })
    assertFalse(ObjectFacts.conditions(json("vpa-cache.json")).first { it.type == "LowConfidence" }.healthy)
    val row = Vpas.row(json("vpa-orphan.json"), emptyList(), hpas)
    assertEquals("vertical autoscaler · Auto · no recommendation yet", row.en().detail)
    assertNull(row.ok)
  }

  @Test
  fun aContainerKilledForMemoryBelowItsTargetIsAnItem() {
    val vpas = items("vpa-list.json")
    val items = Vpas.oomKilled(vpas, pods, now)
    assertEquals(listOf(OomKill("vpa-lab", "Deployment", "worker", "worker", "worker", "250 MiB", "48 MiB", limit = true, killedAt = "2026-12-08T00:59:21Z")), items)
    // An hour on, the kill says nothing of the pod as it runs now.
    assertTrue(Vpas.oomKilled(vpas, pods, Instant.parse("2026-12-08T02:00:00Z")).isEmpty())
    // Without a VPA for its workload, a kill is no item of this kind.
    assertTrue(Vpas.oomKilled(vpas.filter { Vpas.target(it)?.name != "worker" }, pods, now).isEmpty())
  }

  @Test
  fun aKillAboveTheTargetIsNoItem() {
    // Under its limit (48 Mi) but over its request (32 Mi): the request is told.
    val between = Vpas.oomKilled(listOf(withTarget(json("vpa-worker.json"), "worker", "memory", "40Mi")), pods, now).single()
    assertEquals(false to "32 MiB", between.limit to between.below)
    assertTrue(Vpas.oomKilled(listOf(withTarget(json("vpa-worker.json"), "worker", "memory", "30Mi")), pods, now).isEmpty())
  }

  @Test
  fun fieldsANewVersionAddsChangeNothing() {
    val api = json("vpa-api.json")
    val extra =
      api.with("spec", JsonObject(api.obj("spec") + ("startupBoost" to Json.parseToJsonElement("""{"cpu":{"type":"Factor","factor":2}}""")) + ("futureKnob" to JsonPrimitive("on"))))
        .let { o -> o.with("status", JsonObject(o.obj("status") + ("somethingNew" to JsonPrimitive(3)))) }
    assertEquals(Vpas.page(api, podsOf("Deployment", "api"), hpas)!!.en(), Vpas.page(extra, podsOf("Deployment", "api"), hpas)!!.en())
  }

  @Test
  fun anUpdateModeThisCodeDoesNotKnowIsShownAsWritten() {
    val api = json("vpa-api.json")
    val future = api.with("spec", JsonObject(api.obj("spec") + ("updatePolicy" to Json.parseToJsonElement("""{"updateMode":"Gradual"}"""))))
    val page = Vpas.page(future, podsOf("Deployment", "api"), hpas)!!.en()
    assertEquals("Gradual", page.headline)
    assertEquals("Gradual", page.rows.first { it.first == "Updates" }.second)
    // A mode not known to apply to running pods is not said to fight.
    assertNull(Vpas.page(future, podsOf("Deployment", "api"), hpas)!!.health)
  }

  @Test
  fun aVersionThePageDoesNotKnowOpensOnTheGenericPage() {
    val api = json("vpa-api.json")
    val v2 = api.with("apiVersion", JsonPrimitive("autoscaling.k8s.io/v2"))
    assertNull(Vpas.page(v2, podsOf("Deployment", "api"), hpas))
    assertNull(Vpas.targeting(listOf(v2), "Deployment", "api"))
    assertNotNull(Vpas.targeting(listOf(api), "Deployment", "api"))
    assertEquals("v1", KnownVersions.pick(Vpas.GROUP, Vpas.KIND, listOf("v2", "v1")))
    assertNull(KnownVersions.pick(Vpas.GROUP, Vpas.KIND, listOf("v2")))
  }

  private fun JsonObject.obj(key: String) = this[key] as JsonObject

  private fun JsonObject.with(key: String, value: kotlinx.serialization.json.JsonElement) = JsonObject(this + (key to value))

  private fun withTarget(vpa: JsonObject, container: String, resource: String, q: String): JsonObject {
    val status = vpa.obj("status")
    val recommendation = status.obj("recommendation")
    val list =
      (recommendation["containerRecommendations"] as JsonArray).map { c ->
        val o = c.jsonObject
        if ((o["containerName"] as JsonPrimitive).content != container) o else JsonObject(o + ("target" to JsonObject(o.obj("target") + (resource to JsonPrimitive(q)))))
      }
    return vpa.with("status", JsonObject(status + ("recommendation" to JsonObject(recommendation + ("containerRecommendations" to JsonArray(list))))))
  }
}
