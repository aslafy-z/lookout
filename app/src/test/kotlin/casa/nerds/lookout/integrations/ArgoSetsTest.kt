package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The conditions are worded as the ApplicationSet controller of Argo CD writes them. */
class ArgoSetsTest {

  private fun set(status: String, spec: String = "{}") = Json.parseToJsonElement("""{"metadata":{"name":"tenants","namespace":"argocd"},"spec":$spec,"status":$status}""").jsonObject

  @Test
  fun anErrorIsTheTroubleAndTheHeadline() {
    val obj = set("""{"conditions":[{"type":"ErrorOccurred","status":"True","reason":"RenderTemplateParamsError","message":"failed to execute template"},{"type":"ResourcesUpToDate","status":"False"}]}""")
    val trouble = ArgoSets.trouble(obj)!!
    assertEquals("RenderTemplateParamsError: failed to execute template" to false, trouble.message.en() to trouble.failing)
    val page = ArgoSets.page(obj)
    assertEquals("RenderTemplateParamsError" to "failed to execute template", page.headline?.en() to page.problem?.en())
    assertEquals(PageHealth.WARN, page.health)
  }

  @Test
  fun aSetThatIsUpToDateOrSaysNothingHasNoTrouble() {
    val good = set("""{"conditions":[{"type":"ErrorOccurred","status":"False"},{"type":"ResourcesUpToDate","status":"True"}]}""")
    assertNull(ArgoSets.trouble(good))
    assertEquals("Apps up to date", ArgoSets.page(good).headline?.en())
    assertNull(ArgoSets.page(good).health)
    assertNull(ArgoSets.trouble(set("{}")))
    assertNull(ArgoSets.page(set("{}")).headline)
  }

  @Test
  fun thePageTellsWhatGeneratesItsAppsAndHowEachIs() {
    val page =
      ArgoSets.page(
        set(
          """{"resourcesCount":9,"resources":[{"kind":"Application","name":"a","status":"Synced","health":{"status":"Healthy"}},
          {"kind":"Application","name":"b","namespace":"teams","status":"OutOfSync","health":{"status":"Degraded"}},{"kind":"Application","name":"c","status":"OutOfSync","health":{"status":"Healthy"}},
          {"kind":"Application","name":"d"}]}""",
          """{"generators":[{"matrix":{"generators":[{"git":{}},{"clusters":{}}]}},{"list":{"elements":[]}}],"strategy":{"type":"RollingSync"},"template":{"spec":{"project":"default"}}}""",
        )
      )
    assertEquals(listOf("Generators" to "matrix (git, clusters)\nlist", "Project" to "default", "Strategy" to "RollingSync"), page.rows.map { (k, v) -> k.en() to v.en() })
    assertEquals("Apps 9", page.listTitle?.en())
    assertEquals(listOf(null, "Degraded · OutOfSync", "OutOfSync", null), page.entries.map { it.detail?.en() })
    assertEquals(listOf(true, false, false, null), page.entries.map { it.ok })
    assertEquals(listOf(false, false, true, false), page.entries.map { it.look })
    assertEquals(listOf("argocd", "teams"), page.entries.take(2).map { it.target?.namespace })
    assertEquals(Ref("Application", "argocd", "a", "argoproj.io"), page.entries.first().target)
  }

  /** A set of three steps: [apps] as name, step, state and health of each, out of sync until their step has passed. */
  private fun stepped(vararg apps: List<String>, conditions: String = "") =
    set(
      """{"conditions":[{"type":"ResourcesUpToDate","status":"True"}$conditions],
        "applicationStatus":[${apps.joinToString(",") { (name, step, state) -> """{"application":"$name","step":"$step","status":"$state"}""" }}],
        "resources":[${apps.joinToString(",") { (name, _, state, health) -> """{"kind":"Application","name":"$name","status":"${if (state == "Healthy") "Synced" else "OutOfSync"}","health":{"status":"$health"}}""" }}]}""",
      """{"strategy":{"type":"RollingSync","rollingSync":{"steps":[{},{},{}]}}}""",
    )

  @Test
  fun aSetThatSyncsByStepsTellsTheOneItIsAtAndWhatTheNextWaitsFor() {
    val page = ArgoSets.page(stepped(listOf("prod", "3", "Waiting", "Healthy"), listOf("dev", "1", "Healthy", "Healthy"), listOf("qa", "2", "Progressing", "Progressing"), listOf("own", "-1", "Waiting", "Healthy")))
    assertEquals("Step 2 of 3" to PageHealth.PENDING, page.headline?.en() to page.health)
    assertEquals(listOf("Strategy" to "RollingSync", "Next step waits for" to "qa"), page.rows.map { (k, v) -> k.en() to v.en() })
    assertEquals(listOf("dev" to "Step 1", "qa" to "Step 2 · Progressing · OutOfSync", "prod" to "Step 3 · waits", "own" to "In no step, synced by hand · OutOfSync"), page.entries.map { it.title to it.detail?.en() })
    assertEquals(listOf(true, false, null, false), page.entries.map { it.ok })
    assertEquals(listOf(false, true, false, true), page.entries.map { it.look })
  }

  @Test
  fun aBrokenAppThatHoldsTheNextStepAsksForALook() {
    assertEquals(PageHealth.WARN, ArgoSets.page(stepped(listOf("qa", "1", "Progressing", "Degraded"), listOf("prod", "2", "Waiting", "Healthy"))).health)
    // One of a later step was broken before, and its turn has not come.
    assertEquals(PageHealth.PENDING, ArgoSets.page(stepped(listOf("qa", "1", "Progressing", "Healthy"), listOf("prod", "2", "Waiting", "Degraded"))).health)
  }

  @Test
  fun aSetPastItsLastStepIsUpToDate() {
    val invalid = """,{"type":"InvalidRolloutConfig","status":"True","message":"Steps [3] have no applications matching their criteria"}"""
    val page = ArgoSets.page(stepped(listOf("dev", "1", "Healthy", "Healthy"), listOf("prod", "2", "Healthy", "Healthy"), conditions = invalid))
    assertEquals("Apps up to date" to null, page.headline?.en() to page.health)
    assertEquals(listOf("Strategy" to "RollingSync", "Steps" to "Steps [3] have no applications matching their criteria"), page.rows.map { (k, v) -> k.en() to v.en() })
    assertNull(page.problem)
  }
}
