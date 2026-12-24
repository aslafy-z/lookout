package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertExprTest {

  private fun of(expr: String) = AlertExpr.of(expr)?.let { Triple(it.measured, it.op, it.bar) }

  @Test
  fun theAddressOfAnAlertHoldsItsExpression() {
    val url = "https://prometheus.example.com/graph?g0.expr=up%7Bjob%3D%22a%26b%22%7D+%3D%3D+0&g0.tab=1"
    assertEquals("""up{job="a&b"} == 0""", AlertExpr.inAddress(url))
    assertNull("vmalert names the alert, not its rule", AlertExpr.inAddress("http://vmalert:8080/vmalert/alert?group_id=1&alert_id=2"))
    assertNull(AlertExpr.inAddress("graph"))
    assertNull(AlertExpr.inAddress("http://prometheus/graph?g0.expr=&g0.tab=1"))
    assertNull(AlertExpr.inAddress(null))
  }

  @Test
  fun aRuleIsSplitAtWhatItCompares() {
    assertEquals(Triple("""sum(rate(x{a=">"}[5m])) by (pod)""", ">", "0.9"), of("""sum(rate(x{a=">"}[5m])) by (pod) > 0.9"""))
    assertEquals(Triple("up", "==", "0"), of("((up) == 0)"))
    assertEquals("a filter of the same series", Triple("a / b", "<", "0.03"), of("(a / b) < 0.03\nand\nc > 0 unless on (pod) d == 1"))
    assertEquals(Triple("a", ">", "b"), of("(a > bool b)"))
    assertEquals(Triple("spec", "!=", "ready"), of("spec != on (namespace, pod) group_left (node) ready"))
    assertEquals("on the other side", Triple("a", ">", "5"), of("5 < a"))
    assertEquals("two filters", Triple("a", "<", "9"), of("a > 5 < 9"))
    assertEquals(Triple("a > bool 5", "==", "1"), of("a > bool 5 == 1"))
  }

  @Test
  fun aCommentOfARuleComparesNothing() {
    assertEquals(Triple("disk", ">", "0.9"), of("disk > 0.9 # fires when > 90%"))
    assertEquals(Triple("a", "<", "3"), of("# Room < 10%, or none\na\n  # as \"b\" says\n  < 3"))
    assertEquals("a string holds no comment", Triple("""x{a="#1", b='#'}""", ">", "2"), of("""x{a="#1", b='#'} > 2"""))
    assertNull(of("# up == 0"))
  }

  @Test
  fun aRuleThatComparesNothingHasNoChart() {
    for (expr in listOf("vector(1)", """absent(up{job="a"} == 1)""", "a > 1 or b > 2", "1 > 2", "", "a >")) assertNull(expr, of(expr))
  }

  @Test
  fun aBarIsWorkedOut() {
    fun level(bar: String) = AlertExpr.of("a > $bar")?.level
    assertEquals(0.9, level("0.9")!!, 0.0)
    assertEquals(-1.0, level("-1")!!, 0.0)
    assertEquals(900.0, level("60 * 15")!!, 0.0)
    assertEquals(0.15, level("(15 / 100)")!!, 1e-9)
    assertEquals(1814400.0, level("21 * 24 * 60 * 60")!!, 0.0)
    assertEquals(7.0, level("10 - 2 - 1")!!, 0.0)
    assertEquals(0.002, level("2 * 1e-3")!!, 1e-9)
    assertNull("a query", level("b"))
    assertNull(level("b * 2"))
  }

  private fun series(vararg labels: Pair<String, String>) = Series(mapOf(*labels), listOf(Point(Instant.EPOCH, 1.0)))

  @Test
  fun theSeriesOfAnAlertSaysNothingElseThanIt() {
    val alert = mapOf("alertname" to "Full", "severity" to "warning", "namespace" to "db", "pod" to "pg-1")
    val own = series("__name__" to "x", "namespace" to "db", "pod" to "pg-1", "replica" to "a")
    assertEquals(own, AlertLines.own(listOf(series("namespace" to "db", "pod" to "pg-2"), series("namespace" to "db"), own), alert))
    assertNull(AlertLines.own(listOf(series("namespace" to "web", "pod" to "pg-1")), alert))
    assertEquals("a rule over the whole cluster", series(), AlertLines.own(listOf(series()), alert))
  }

  @Test
  fun aQueryIsNarrowedToTheLabelsOfOneSeries() {
    assertEquals("""(a / b) and on (pod) label_replace(vector(1), "pod", "pg$$1\"", "", "")""", AlertLines.only("a / b", mapOf("__name__" to "x", "pod" to "pg$1\"")))
    assertEquals("a", AlertLines.only("a", mapOf("__name__" to "x")))
    val asked = AlertLines.only("sum by (pod) (a)", mapOf("pod" to "pg-1"))
    assertEquals("""(sum by (pod) (a{cluster="lab"})) and on (pod) label_replace(vector(1), "pod", "pg-1", "", "")""", SharedStore.within(asked, """cluster="lab""""))
  }

  private val server = FakeServer()
  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
  private val store = Integration(IntegrationKind.VICTORIA_METRICS, raw(""), ServiceRef("m", "vmsingle", 8428))

  private fun answer(vararg pods: String): MockResponse {
    val series = pods.joinToString(",") { pod -> """{"metric":{"pod":"$pod"},"values":[[0,"1"],[60,"2"],[120,"NaN"]]}""" }
    return MockResponse(body = """{"status":"success","data":{"result":[$series]}}""")
  }

  private fun read(expr: String) = runBlocking { AlertLines.read(Prom(kube, store), AlertExpr.of(expr)!!, mapOf("alertname" to "High", "pod" to "b"), Instant.EPOCH, MetricWindow.HOUR, 5_000) }

  private fun asked() = server.takeRequest().url.queryParameter("query")

  @Test
  fun aRuleOverManyPodsIsReadForTheOneOfTheAlert() {
    server.enqueue(answer("a", "b"))
    server.enqueue(answer("b"))
    val lines = read("m > 3")
    assertEquals(listOf(1.0, 2.0), lines.measured.map { it.value })
    assertEquals("a bar that is a number is not asked for", emptyList<Point>(), lines.bar)
    assertEquals(listOf("m", AlertLines.only("m", mapOf("pod" to "b"))), listOf(asked(), asked()))
    assertEquals(2, server.requestCount)
  }

  @Test
  fun aSeriesThatEndedIsLookedForAtTheStart() {
    server.enqueue(answer("a"))
    server.enqueue(answer("a", "b"))
    server.enqueue(answer("b"))
    assertEquals(2, read("m > 3").measured.size)
    val _ = server.takeRequest()
    assertEquals("0", server.takeRequest().url.queryParameter("end"))
  }

  @Test
  fun aBarThatIsAQueryIsALineToo() {
    server.dispatcher = { answer("b") }
    val lines = read("m > limit")
    assertEquals(2, lines.bar.size)
    assertEquals(setOf("m", "limit"), List(4) { asked() }.toSet())
  }

  @Test
  fun theEnginesAreAskedForTheRulesOfOneName() {
    server.enqueue(MockResponse(body = """{"status":"success","data":{"groups":[{"name":"disks","rules":[{"name":"Full Disk","query":"a < 3","type":"alerting","health":"ok","labels":{"severity":"critical"}}]}]}}"""))
    val groups = runBlocking { AlertRules.groups(kube, store, "Full Disk") }
    assertEquals("a < 3", AlertRules.expression(groups, AmAlert(labels = mapOf("alertname" to "Full Disk", "severity" to "critical"))))
    assertEquals("Full Disk", server.takeRequest().url.queryParameter("rule_name[]"))
  }

  @Test
  fun theWindowStartsBeforeTheAlert() {
    val now = Instant.parse("2026-12-24T03:00:00Z")
    fun hours(ago: Duration) = AlertLines.window(now.minus(ago), now).duration.toHours()
    assertEquals("what a rule that waits an hour first saw", 3L, hours(Duration.ofMinutes(20)))
    assertEquals(4L, hours(Duration.ofHours(2)))
    assertEquals(10L, hours(Duration.ofHours(8)))
    assertEquals("whole days", 13L * 24, hours(Duration.ofDays(10)))
    assertEquals("a clock ahead of this one", 2L, hours(Duration.ofMinutes(-2)))
    assertTrue(AlertLines.window(now, now).last)
  }

  @Test
  fun theRuleOfAnAlertIsFoundByItsLabels() {
    val alert = AmAlert(labels = mapOf("alertname" to "Full", "severity" to "critical", "pod" to "a"))
    fun rule(query: String, vararg labels: Pair<String, String>) = RuleState("Full", query = query, labels = mapOf(*labels))
    val groups = listOf(RuleGroup("disks", listOf(rule("a < 3", "severity" to "critical", "team" to "{{ \$labels.team }}"), rule("a < 10", "severity" to "warning"), RuleState("Other", query = "b"))))
    assertEquals("a < 3", AlertRules.expression(groups, alert))
    assertEquals("the same rule on two engines", "a < 3", AlertRules.expression(groups + groups, alert))
    assertNull("two that fit", AlertRules.expression(listOf(RuleGroup("disks", listOf(rule("a < 3"), rule("a < 10")))), alert))
    assertNull(AlertRules.expression(groups, AmAlert(labels = mapOf("alertname" to "Gone"))))
  }
}
