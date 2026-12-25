package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PodPlacementTest {
  private fun template(spec: String): JsonObject = Json.parseToJsonElement("""{"metadata": {"labels": {"app": "web", "tier": "front"}}, "spec": {$spec}}""").jsonObject

  private fun term(selector: String?, key: String = "kubernetes.io/hostname", more: String = "") = """{"topologyKey": "$key"${selector?.let { ", \"labelSelector\": $it" }.orEmpty()}$more}"""

  private fun affinity(kind: String, vararg terms: String) = """"affinity": {"$kind": {"requiredDuringSchedulingIgnoredDuringExecution": [${terms.joinToString()}]}}"""

  private fun told(spec: String) = PodPlacement.rules(template(spec)).map { it.en() }

  @Test
  fun aPodThatKeepsFromItsOwnCopiesTakesANodeEach() {
    assertEquals(listOf("One per node (app=web)"), told(affinity("podAntiAffinity", term("""{"matchLabels": {"app": "web"}}"""))))
    assertEquals(listOf("One per zone (app in (web, api))"), told(affinity("podAntiAffinity", term("""{"matchExpressions": [{"key": "app", "operator": "In", "values": ["web", "api"]}]}""", key = "topology.kubernetes.io/zone"))))
    assertEquals(listOf("One per rack (any pod)"), told(affinity("podAntiAffinity", term("{}", key = "rack"))))
  }

  @Test
  fun theOtherPodsItKeepsFromOrStaysByAreNamed() {
    val db = """{"matchLabels": {"app": "db"}}"""
    assertEquals(listOf("No node shared with app=db", "No zone shared with app=db"), told(affinity("podAntiAffinity", term(db), term(db), term(db, key = "topology.kubernetes.io/zone"))))
    assertEquals("of another namespace", listOf("No node shared with app=web"), told(affinity("podAntiAffinity", term("""{"matchLabels": {"app": "web"}}""", more = """, "namespaces": ["staging"]"""))))
    val web = """{"matchLabels": {"app": "web"}}"""
    assertEquals("maybe of others only", listOf("No node shared with app=web"), told(affinity("podAntiAffinity", term(web, more = """, "namespaceSelector": {"matchLabels": {"team": "a"}}"""))))
    assertEquals("of every namespace, its own too", listOf("One per node (app=web)"), told(affinity("podAntiAffinity", term(web, more = """, "namespaceSelector": {}"""))))
    assertEquals(listOf("Same node as app=db"), told(affinity("podAffinity", term(db))))
  }

  @Test
  fun whatTheSchedulerOnlyPrefersIsNoRule() {
    val preferred = """"affinity": {"podAntiAffinity": {"preferredDuringSchedulingIgnoredDuringExecution": [{"weight": 100, "podAffinityTerm": ${term("""{"matchLabels": {"app": "web"}}""")}}]}}"""
    assertEquals(emptyList<String>(), told(preferred))
    assertEquals("a term without a selector picks no pod", emptyList<String>(), told(affinity("podAntiAffinity", term(null))))
    val constraints = """"topologySpreadConstraints": [{"maxSkew": 1, "topologyKey": "topology.kubernetes.io/zone", "whenUnsatisfiable": "DoNotSchedule"}, {"maxSkew": 2, "topologyKey": "kubernetes.io/hostname", "whenUnsatisfiable": "ScheduleAnyway"}]"""
    assertEquals(listOf("Spread by zone, max skew 1"), told(constraints))
    assertEquals(listOf("Spread by zone, max skew 1, min domains 3"), told(constraints.replaceFirst("\"maxSkew\": 1", "\"maxSkew\": 1, \"minDomains\": 3")))
    assertEquals(emptyList<String>(), told(""""nodeName": "worker-1""""))
  }
}
