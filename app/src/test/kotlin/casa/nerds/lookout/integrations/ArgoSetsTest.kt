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
}
