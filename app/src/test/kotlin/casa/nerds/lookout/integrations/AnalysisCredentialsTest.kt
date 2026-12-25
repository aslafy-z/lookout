package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.InlineCredentials
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.kube.YamlRead
import casa.nerds.lookout.kube.YamlView
import casa.nerds.lookout.kube.YamlWrite
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.text
import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an analysis may hold in clear is hidden, and an edit puts each value back in the item it came from. */
class AnalysisCredentialsTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun hidden(obj: JsonObject) = InlineCredentials.paths(obj).map { InlineCredentials.text(it) }

  private fun analysis(metrics: String, args: String = "", kind: String = "AnalysisTemplate") =
    json("""{"apiVersion":"argoproj.io/v1alpha1","kind":"$kind","metadata":{"name":"smoke","namespace":"shop","resourceVersion":"7"},"spec":{"args":[$args],"metrics":[$metrics]}}""")

  /** The fields hidden in a metric that asks [provider], from the provider on. */
  private fun of(provider: String) = hidden(analysis("""{"name":"a","provider":{$provider}}""")).map { it.removePrefix("spec.metrics[0].provider.") }

  @Test
  fun whatAMetricSendsMayBeACredential() {
    val samples = Json.parseToJsonElement(File("src/test/resources/argo-rollouts/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }
    assertEquals(listOf("spec.metrics[1].provider.web.url", "spec.metrics[1].provider.web.headers[0].value"), hidden(samples.getValue("AnalysisRun")))
    for (kind in listOf("Rollout", "AnalysisTemplate", "ClusterAnalysisTemplate")) assertEquals(kind, emptyList<String>(), hidden(samples.getValue(kind)))
    for (kind in listOf("AnalysisRun", "AnalysisTemplate", "ClusterAnalysisTemplate", "Rollout", "Experiment")) assertTrue(kind, InlineCredentials.named("kind: $kind"))
    val signs = """"authentication":{"oauth2":{"tokenUrl":"https://id.example.com/token","clientId":"shop","clientSecret":"example"},"basicAuth":{"username":"shop","password":"example"}}"""
    for (provider in listOf("web", "prometheus"))
      assertEquals(listOf("$provider.authentication.oauth2.clientSecret", "$provider.authentication.basicAuth.password"), of(""""$provider":{$signs}"""))
  }

  @Test
  fun aHeaderIsHiddenUnlessItIsKnownToHoldNone() {
    fun header(name: String, value: String = "example") = of(""""prometheus":{"headers":[{"key":"$name","value":"$value"}]}""")
    for (name in listOf("Authorization", "X-Team", "Cookie")) assertEquals(name, listOf("prometheus.headers[0].value"), header(name))
    for (name in listOf("Content-Type", "accept", "X-Scope-OrgID")) assertEquals(name, emptyList<String>(), header(name))
    for (value in listOf("{{args.token}}", "Bearer {{ args.token }}", "")) assertEquals(value, emptyList<String>(), header("Authorization", value))
    for (value in listOf("token", "Bearer example", "{{args.token}}example")) assertEquals(value, listOf("prometheus.headers[0].value"), header("Authorization", value))
  }

  @Test
  fun anAddressIsHiddenWithAUserOrAKeyInIt() {
    fun url(value: String) = of(""""web":{"url":"$value"}""")
    for (value in listOf("https://shop:example@ci/check", "https://ci/check?a=1&api_key=example", "https://{{args.user}}:example@ci")) assertEquals(value, listOf("web.url"), url(value))
    for (value in listOf("https://ci/check", "https://ci/check?service={{args.service}}", "https://ci/check?token={{ args.token }}", "https://{{args.user}}:{{args.password}}@ci")) assertEquals(value, emptyList<String>(), url(value))
  }

  @Test
  fun aBodyIsHiddenWhenItNamesACredential() {
    fun body(value: String) = of(""""web":{"body":${JsonPrimitive(value)}}""")
    for (value in listOf("""{"password": "example"}""", "user=shop&password=example", "<token>example</token>", """{ me(token: "example") { id } }""", """{"auth":"Bearer example"}""", """{"query":"{ me(token: \"example\") { id } }"}"""))
      assertEquals(value, listOf("web.body"), body(value))
    for (value in listOf("""{"service": "shop"}""", """{"password": "{{args.password}}"}""", """{"auth":"Bearer {{args.grant}}"}""", """{"password":""}""", "user=shop")) assertEquals(value, emptyList<String>(), body(value))
    assertEquals(listOf("web.jsonBody.sign.password"), of(""""web":{"jsonBody":{"service":"shop","sign":{"user":"shop","password":"example"}}}"""))
  }

  @Test
  fun aPluginIsReadByTheNamesOfItsKeys() {
    assertEquals(
      listOf("plugin.example/metrics.apiKey", "plugin.example/metrics.targets[1].password", "plugin.example/metrics.headers.X-Team"),
      of(""""plugin":{"example/metrics":{"address":"http://metrics:9090","apiKey":"example","targets":[{"name":"a"},{"password":"example"}],"secretKeyRef":{"name":"metrics","key":"token"},"headers":{"X-Team":"example","Accept":"text/plain"}}}"""),
    )
    assertEquals("a Job is a pod template", listOf("job.spec.template.spec.containers[0].env[1].value"), of(""""job":{"spec":{"template":{"spec":{"containers":[{"name":"k6","env":[{"name":"password","valueFrom":{"secretKeyRef":{"name":"a","key":"password"}}},{"name":"TOKEN","value":"example"}]}]}}}}"""))
  }

  @Test
  fun anArgumentIsHiddenByItsNameOrByItsUse() {
    val header = """{"name":"a","provider":{"web":{"url":"https://ci/{{args.service}}","headers":[{"key":"Authorization","value":"Bearer {{args.grant}}"}]}}}"""
    val args = """{"name":"service","value":"shop"},{"name":"grant","value":"example"},{"name":"api-token","value":"example"},{"name":"password","valueFrom":{"secretKeyRef":{"name":"a","key":"b"}}},{"name":"token"}"""
    assertEquals(listOf("spec.args[1].value", "spec.args[2].value"), hidden(analysis(header, args, kind = "AnalysisRun")))
    val body = """{"name":"a","provider":{"web":{"url":"https://ci/check","body":${JsonPrimitive("""{"auth":"Bearer {{args.grant}}"}""")}}}}"""
    assertEquals("used in a body", listOf("spec.args[1].value", "spec.args[2].value"), hidden(analysis(body, args, kind = "AnalysisRun")))
  }

  @Test
  fun aRequestThatFailedIsHiddenInTheStatusWithWhatItAsked() {
    fun status(kind: String, status: String) = json("""{"apiVersion":"argoproj.io/v1alpha1","kind":"$kind","metadata":{"name":"shop"},"status":$status}""")
    val asked = JsonPrimitive("Get \"https://ci.example.com/check?of=example\": EOF")
    val signed = JsonPrimitive("Get \"https://shop:example@ci.example.com/check\": EOF")
    val plain = JsonPrimitive("Post \"http://metrics:9090/api/v1/query\": EOF")
    val run = status("AnalysisRun", """{"phase":"Error","message":$asked,"metricResults":[{"name":"a","message":$plain,"measurements":[{"phase":"Error","message":$plain},{"phase":"Error","message":$signed}]}]}""")
    assertEquals(listOf("status.message", "status.metricResults[0].measurements[1].message"), hidden(run))
    val shown = YamlView.render(run)
    assertFalse(shown, "example@" in shown || "of=example" in shown)
    assertTrue(shown, "http://metrics:9090/api/v1/query" in shown)
    val rollout = status("Rollout", """{"message":$plain,"conditions":[{"type":"Available","message":"Rollout has minimum availability"},{"type":"Progressing","message":$asked}],"canary":{"currentStepAnalysisRunStatus":{"name":"a","message":$asked}}}""")
    assertEquals(listOf("status.conditions[1].message", "status.canary.currentStepAnalysisRunStatus.message"), hidden(rollout))
  }

  private val args = """"args":[{"name":"service","value":"shop"},{"name":"token","value":"example"}]"""

  private fun started(kind: String, spec: String) = json("""{"apiVersion":"argoproj.io/v1alpha1","kind":"$kind","metadata":{"name":"shop"},"spec":{$spec}}""")

  @Test
  fun anArgumentPassedOnIsHiddenByItsName() {
    val canary =
      started(
        "Rollout",
        """"strategy":{"canary":{"analysis":{$args},"trafficRouting":{"plugins":{"example/router":{"route":"shop","password":"example"}}},"steps":[{"setWeight":5},{"analysis":{$args}},{"experiment":{"analyses":[{"name":"a"},{"name":"b",$args}]}},{"plugin":{"name":"example/step","config":{"token":"example"}}}]}}""",
      )
    assertEquals(
      listOf("analysis.args[1].value", "trafficRouting.plugins.example/router.password", "steps[1].analysis.args[1].value", "steps[2].experiment.analyses[1].args[1].value", "steps[3].plugin.config.token"),
      hidden(canary).map { it.removePrefix("spec.strategy.canary.") },
    )
    val shown = YamlView.render(canary)
    assertFalse(shown, "value: example" in shown)
    assertTrue(shown, listOf("<hidden, item 2>", "<hidden, item 2.2>", "<hidden, item 3.2.2>", "<hidden, item 4>").all { it in shown })
    val green = started("Rollout", """"strategy":{"blueGreen":{"prePromotionAnalysis":{$args},"postPromotionAnalysis":{$args}}}""")
    assertEquals(listOf("spec.strategy.blueGreen.prePromotionAnalysis.args[1].value", "spec.strategy.blueGreen.postPromotionAnalysis.args[1].value"), hidden(green))
    assertEquals(listOf("spec.analyses[0].args[1].value"), hidden(started("Experiment", """"analyses":[{"name":"a",$args}]""")))
  }

  @Test
  fun aQueryThatHoldsACredentialIsNotOnThePage() {
    fun query(text: String) = ArgoRollouts.analysis(analysis("""{"name":"a","provider":{"graphite":{"query":"$text"}}}"""), Instant.EPOCH).en().entries.single().more.toMap()["Query"]
    assertEquals(listOf("sum(a)", null), listOf(query("sum(a)"), query("https://a:example@b")))
  }

  private fun metric(name: String, vararg headers: Pair<String, String>) =
    """{"name":"$name","provider":{"web":{"url":"https://$name/check","headers":[${headers.joinToString { (key, value) -> """{"key":"$key","value":"$value"}""" }}]}}}"""

  private val accept = "Accept" to "text/plain"
  private val two = analysis(listOf(metric("smoke", accept, "Authorization" to "example-1"), metric("load", "Authorization" to "example-2", "X-Team" to "example-3")).joinToString())
  private val base = YamlEdit.clean(two)

  private fun read(vararg metrics: String) = YamlEdit.read(YamlWrite.text(YamlEdit.clean(analysis(metrics.joinToString()))), base)

  /** The editor's text with the metrics [written] means the object with those of [meant], and the change to confirm shows no credential. */
  private fun means(case: String, written: List<String>, meant: List<String>) {
    val edited = YamlEdit.clean(analysis(meant.joinToString()))
    assertEquals(case, YamlRead.Ok(edited), read(*written.toTypedArray()))
    val patch = ObjectEdits.change(two, edited)
    assertFalse("$case: ${patch.shown}", "example-" in patch.shown)
    assertFalse("$case: ${patch.body}", "<hidden" in patch.body)
  }

  private val smoke = metric("smoke", accept, "Authorization" to "<hidden, item 1.2>")
  private val load = metric("load", "Authorization" to "<hidden, item 2.1>", "X-Team" to "<hidden, item 2.2>")
  private val smokes = metric("smoke", accept, "Authorization" to "example-1")
  private val loads = metric("load", "Authorization" to "example-2", "X-Team" to "example-3")

  @Test
  fun theWordNamesEachListItIsIn() {
    assertEquals(YamlWrite.text(YamlEdit.clean(analysis(listOf(smoke, load).joinToString()))), YamlEdit.write(base))
    assertEquals(YamlRead.Ok(base), read(smoke, load))
  }

  @Test
  fun aMetricMovedAddedOrTakenOutKeepsEachValueInItsPlace() {
    val typed = metric("late", "Authorization" to "example-4")
    means("moved", listOf(load, smoke), listOf(loads, smokes))
    means("taken out", listOf(load), listOf(loads))
    means("added before", listOf(typed, smoke, load), listOf(typed, smokes, loads))
    means("added after", listOf(smoke, load, typed), listOf(smokes, loads, typed))
    means("copied", listOf(smoke, load, load), listOf(smokes, loads, loads))
  }

  @Test
  fun aHeaderMovedAddedOrTakenOutKeepsEachValueInItsPlace() {
    fun written(vararg headers: Pair<String, String>) = listOf(smoke, metric("load", *headers))
    fun meant(vararg headers: Pair<String, String>) = listOf(smokes, metric("load", *headers))
    val sign = "Authorization" to "<hidden, item 2.1>"
    val team = "X-Team" to "<hidden, item 2.2>"
    val signs = "Authorization" to "example-2"
    val teams = "X-Team" to "example-3"
    means("moved", written(team, sign), meant(teams, signs))
    means("taken out", written(team), meant(teams))
    means("added before", written(accept, sign, team), meant(accept, signs, teams))
    means("typed over", written("Authorization" to "example-4", team), meant("Authorization" to "example-4", teams))
    means("copied within its metric", written(sign, "X-Team" to "<hidden, item 2.1>"), meant(signs, "X-Team" to "example-2"))
    means("copied from another metric", written("Authorization" to "<hidden, item 1.2>", team), meant("Authorization" to "example-1", teams))
  }

  @Test
  fun aWordThatNamesNoHiddenValueIsRefused() {
    for (word in listOf("<hidden>", "<hidden, item 2>", "<hidden, item 2.1.1>", "<hidden, item 1.1>", "<hidden, item 3.1>", "<hidden, item 2.3>", "<hidden, item .>", "<hidden, new value>"))
      assertTrue(word, read(smoke, metric("load", "Authorization" to word)) is YamlRead.Bad)
    assertTrue("under a header that shows its value", read(smoke, metric("load", "Accept" to "<hidden, item 2.1>")) is YamlRead.Bad)
    assertTrue("in another field", read(smoke, load.replace("https://load/check", "<hidden, item 2.1>")) is YamlRead.Bad)
  }
}
