package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a Service without a pod says of the workload that is to make them. */
class ServiceMakersTest {
  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  private val service = json("""{"metadata":{"name":"web","namespace":"shop"},"spec":{"selector":{"app":"web","tier":"front"}}}""")

  private fun workload(name: String, replicas: Int, vararg labels: Pair<String, String>) =
    json("""{"metadata":{"name":"$name","namespace":"shop"},"spec":{"replicas":$replicas,"template":{"metadata":{"labels":{${labels.joinToString(",") { (k, v) -> "\"$k\":\"$v\"" }}}}}}}""")

  private fun said(vararg workloads: Pair<String, JsonObject>) = ServiceMakers.of(service, workloads.toList())?.let { Triple(it.workload.name, it.said.en(), it.off) }

  @Test
  fun aWorkloadScaledToZeroIsTheWhy() {
    val off = "Deployment" to workload("front", 0, "app" to "web", "tier" to "front", "version" to "2")
    assertEquals(Triple("front", "Deployment front is scaled to 0: connections to this Service fail.", true), said(off, "Deployment" to workload("api", 1, "app" to "api", "tier" to "back")))
    assertEquals(Triple("db", "StatefulSet db has its labels and no pod.", false), said("StatefulSet" to workload("db", 1, "app" to "web", "tier" to "front")))
  }

  @Test
  fun aLabelWrittenOtherwiseIsNamed() {
    assertEquals(Triple("web", "Deployment web gives its pods tier=frontend.", false), said("Deployment" to workload("web", 2, "app" to "web", "tier" to "frontend")))
    assertEquals(Triple("web", "Deployment web gives its pods no label tier.", false), said("Deployment" to workload("web", 2, "app" to "web")))
    // None of its labels fits: its name tells it.
    assertEquals(Triple("web", "Deployment web gives its pods app=web2.", false), said("Deployment" to workload("web", 2, "app" to "web2"), "Deployment" to workload("api", 2, "app" to "api")))
  }

  @Test
  fun aLabelTheWholeReleaseSharesDoesNotTellAWorkload() {
    val chart = json("""{"metadata":{"name":"shop-web","namespace":"shop"},"spec":{"selector":{"app.kubernetes.io/name":"web","app.kubernetes.io/instance":"shop"}}}""")
    val redis = "StatefulSet" to workload("shop-redis", 1, "app.kubernetes.io/name" to "redis", "app.kubernetes.io/instance" to "shop")
    assertNull(ServiceMakers.of(chart, listOf(redis)))
    val web = "Deployment" to workload("front", 1, "app.kubernetes.io/name" to "web", "app.kubernetes.io/instance" to "shop-2")
    assertEquals("front", ServiceMakers.of(chart, listOf(redis, web))?.workload?.name)
    // It asks for nothing else: the one that has it is the one.
    val all = json("""{"metadata":{"name":"any","namespace":"shop"},"spec":{"selector":{"app.kubernetes.io/instance":"shop"}}}""")
    assertEquals("shop-redis", ServiceMakers.of(all, listOf(redis))?.workload?.name)
  }

  @Test
  fun workloadsAsCloseAsEachOtherAreNotPickedFrom() {
    val a = "Deployment" to workload("a", 1, "tier" to "front")
    val b = "Deployment" to workload("b", 1, "tier" to "front")
    assertNull(said(a, b))
    assertEquals("web", said(a, b, "Deployment" to workload("web", 1, "tier" to "front"))?.first)
    assertNull(said("Deployment" to workload("api", 1, "app" to "api")))
    assertNull(said())
    assertNull(ServiceMakers.of(json("""{"spec":{}}"""), listOf(a)))
  }
}
