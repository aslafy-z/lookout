package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.net.URLDecoder
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogStoreTest {

  private fun explain(store: String, code: Int, said: String) = LogQueries.explain(store, code, said).en()

  private val pod = LogSubject("Pod", "media", "web-7d4b9c6f5-x2x7q")
  private val deployment = LogSubject("Deployment", "media", "web")

  @Test
  fun asksLokiForAPodByItsLabels() {
    assertEquals("""{namespace="media",pod="web-7d4b9c6f5-x2x7q"}""", LogQueries.loki(pod))
    assertEquals("""{namespace="media",pod="web-7d4b9c6f5-x2x7q",container="app"}""", LogQueries.loki(pod.copy(container = "app")))
  }

  @Test
  fun asksLokiForAWorkloadByThePodNamesItsControllerMakes() {
    assertEquals("""{namespace="media",pod=~"web-[bcdfghjklmnpqrstvwxz2456789]{1,10}-[bcdfghjklmnpqrstvwxz2456789]{5}"}""", LogQueries.loki(deployment))
    assertEquals("""{namespace="db",pod=~"pg\\.main-[0-9]+"}""", LogQueries.loki(LogSubject("StatefulSet", "db", "pg.main")))
  }

  @Test
  fun aWorkloadsPatternTakesItsPodsAndNoOthers() {
    fun matches(kind: String, name: String, pod: String) = Regex(LogQueries.podPattern(kind, name)).matches(pod)
    assertTrue(matches("Deployment", "web", "web-7d4b9c6f5-x2x7q"))
    // The pods of another Deployment whose name starts the same.
    assertFalse(matches("Deployment", "web", "web-api-7d4b9c6f5-x2x7q"))
    assertFalse(matches("Deployment", "web", "web-backend-x2x7q"))
    assertTrue(matches("StatefulSet", "pg", "pg-0"))
    assertFalse(matches("StatefulSet", "pg", "pg-pooler-0"))
    assertTrue(matches("DaemonSet", "kindnet", "kindnet-hx95s"))
    assertFalse(matches("DaemonSet", "kindnet", "kindnet-agent-hx95s"))
    assertTrue(matches("Job", "backup", "backup-m5k2x"))
    assertTrue(matches("ReplicaSet", "web-7d4b9c6f5", "web-7d4b9c6f5-x2x7q"))
    // An Indexed Job puts the index before the random end.
    assertTrue(matches("Job", "train", "train-12-m5k2x"))
    assertFalse(matches("Job", "train", "train-data-m5k2x"))
  }

  /** The API server cuts a generated name's start to 58 characters. */
  @Test
  fun thePodsOfAWorkloadWithALongNameAreFound() {
    fun pod(start: String) = start.take(58) + "x2x7q"
    for (length in 40..63) {
      val name = "a".repeat(length)
      fun found(kind: String, start: String) = assertTrue("$kind of $length", Regex(LogQueries.podPattern(kind, name)).matches(pod(start)))
      found("Deployment", "$name-7d4b9c6f5-")
      found("Deployment", "$name-7d4b9c6f54-")
      found("DaemonSet", "$name-")
      found("Job", "$name-")
      if (length <= 52) found("CronJob", "$name-29400000-")
      // The Job controller cuts the name of the Job, not the index.
      for (index in listOf("0", "12", "345")) assertTrue("index $index of $length", Regex(LogQueries.podPattern("Job", name)).matches(name.take(58 - 2 - index.length) + "-$index-x2x7q"))
    }
    // Still not the pods of another workload whose name starts the same.
    val long = "a".repeat(50)
    assertFalse(Regex(LogQueries.podPattern("Deployment", long)).matches("$long-api-7d4b-x2x7q"))
  }

  @Test
  fun asksVictoriaLogsForEveryCollectorsFields() {
    assertEquals(
      """(kubernetes.pod_namespace:="media" or kubernetes.namespace_name:="media" or k8s.namespace.name:="media" or namespace:="media") """ +
        """(kubernetes.pod_name:="web-7d4b9c6f5-x2x7q" or k8s.pod.name:="web-7d4b9c6f5-x2x7q" or pod:="web-7d4b9c6f5-x2x7q") """ +
        """(kubernetes.container_name:="app" or k8s.container.name:="app" or container:="app")""",
      LogQueries.victoria(pod.copy(container = "app")),
    )
    val workload = LogQueries.victoria(LogSubject("DaemonSet", "kube-system", "kindnet"))
    assertTrue(workload, """kubernetes.pod_name:~"^kindnet-[bcdfghjklmnpqrstvwxz2456789]{5}$"""" in workload)
  }

  @Test
  fun bothPathsAskTheNewestLinesOfAWindow() {
    val start = Instant.parse("2026-12-05T01:00:00Z")
    val before = Instant.parse("2026-12-06T01:00:00.000000042Z")
    val loki = LogQueries.lokiPath(pod, start, before, 500)
    assertTrue(loki, loki.startsWith("/loki/api/v1/query_range?query=%7Bnamespace%3D%22media%22"))
    assertTrue(loki, loki.endsWith("&start=1796432400000000000&end=1796518800000000042&limit=500&direction=backward"))
    val victoria = LogQueries.victoriaPath(pod, start, before, 500)
    assertTrue(victoria, victoria.startsWith("/select/logsql/query?query=%28kubernetes.pod_namespace%3A%3D%22media%22+or+"))
    assertEquals("&start=2026-12-05T01:00:00Z&end=2026-12-06T01:00:00.000000042Z&limit=500", URLDecoder.decode(victoria.substring(victoria.indexOf("&start")), "UTF-8"))
  }

  /** An answer of Loki 3.5: one stream per set of labels, its own `detected_level` among them. */
  @Test
  fun readsALokiAnswerAcrossItsStreams() {
    val answer =
      """{"status":"success","data":{"resultType":"streams","result":[""" +
        """{"stream":{"container":"web","detected_level":"unknown","job":"media/web","namespace":"media","pod":"web-7d4b9c6f5-x2x7q","service_name":"web"},"values":[["1796521156000000001","first line"]]},""" +
        """{"stream":{"container":"web","detected_level":"error","namespace":"media","pod":"web-7d4b9c6f5-bcdfg"},"values":[["1796521156000000003","last"],["1796521156000000002","{\"level\":\"error\",\"msg\":\"boom\"}"]]}],""" +
        """"stats":{"summary":{"totalLinesProcessed":3}}}}"""
    val lines = LogQueries.parseLoki(answer)
    assertEquals(listOf("last", """{"level":"error","msg":"boom"}""", "first line"), lines.map { it.text })
    assertEquals(Instant.ofEpochSecond(1796521156, 3), lines.first().time)
    assertEquals(listOf("web-7d4b9c6f5-bcdfg", "web-7d4b9c6f5-bcdfg", "web-7d4b9c6f5-x2x7q"), lines.map { it.pod })
    assertEquals("web", lines.first().container)
    assertTrue(lines.all { it.fields.isEmpty() })
  }

  @Test(expected = IllegalStateException::class)
  fun aLokiAnswerThatFailedIsAnError() {
    LogQueries.parseLoki("""{"status":"error","error":"too many outstanding requests"}""")
  }

  @Test
  fun anEmptyLokiAnswerHasNoLine() {
    assertEquals(emptyList<StoredLine>(), LogQueries.parseLoki("""{"status":"success","data":{"resultType":"streams","result":[]}}"""))
  }

  /** An answer of VictoriaLogs 1.55 fed by vlagent, which reads JSON logs apart. */
  @Test
  fun readsAVictoriaLogsAnswerWithTheFieldsItsCollectorReadApart() {
    val answer =
      """{"_msg":"request served","_stream":"{kubernetes.container_name=\"busybox\",kubernetes.pod_name=\"busybox-96b97995c-57zwd\",kubernetes.pod_namespace=\"shell\"}","_stream_id":"0000000000000000122edf6b762a72aa0277d312162db7fd","_time":"2026-12-05T22:00:00Z","caller":"http/server.go:71","kubernetes.container_id":"containerd://f3e9","kubernetes.container_name":"busybox","kubernetes.pod_ip":"10.244.0.26","kubernetes.pod_labels.app":"busybox","kubernetes.pod_name":"busybox-96b97995c-57zwd","kubernetes.pod_namespace":"shell","kubernetes.pod_node_name":"lookout-control-plane","level":"info","n":"1341","output_stream":"stdout","status":"200"}
{"_msg":"Handling node with IPs: map[172.18.0.2:{}]","_stream":"{}","_time":"2026-12-06T01:38:26.063841187Z","kubernetes.container_name":"kindnet-cni","kubernetes.pod_name":"kindnet-hx95s","kubernetes.pod_namespace":"kube-system"}

not json
"""
    val lines = LogQueries.parseVictoria(answer)
    assertEquals(listOf("Handling node with IPs: map[172.18.0.2:{}]", "request served"), lines.map { it.text })
    assertEquals(Instant.parse("2026-12-06T01:38:26.063841187Z"), lines.first().time)
    assertEquals("kindnet-hx95s", lines.first().pod)
    assertEquals("kindnet-cni", lines.first().container)
    assertEquals(emptyList<Pair<String, String>>(), lines.first().fields)
    assertEquals(listOf("caller" to "http/server.go:71", "level" to "info", "n" to "1341", "status" to "200"), lines.last().fields)
  }

  @Test
  fun readsThePodFromOtherCollectorsFields() {
    assertEquals("a", LogQueries.parseVictoria("""{"_time":"2026-12-06T01:00:00Z","_msg":"x","k8s.pod.name":"a","k8s.container.name":"c"}""").single().pod)
    val plain = LogQueries.parseVictoria("""{"_time":"2026-12-06T01:00:00Z","_msg":"x","pod":"b","container":"c","stream":"stderr"}""").single()
    assertEquals("b", plain.pod)
    assertEquals("c", plain.container)
    assertEquals(emptyList<Pair<String, String>>(), plain.fields)
    assertNull(LogQueries.parseVictoria("""{"_time":"2026-12-06T01:00:00Z","_msg":"x"}""").single().pod)
    // Beside the fields of a collector that names the pod under a prefix, the plain names are the application's own.
    fun fields(rest: String) = LogQueries.parseVictoria("""{"_time":"2026-12-06T01:00:00Z","_msg":"x",$rest}""").single().fields
    assertEquals(listOf("job" to "node-exporter", "node" to "a", "file" to "main.go"), fields(""""kubernetes.pod_name":"b","job":"node-exporter","node":"a","file":"main.go""""))
    assertEquals(emptyList<Pair<String, String>>(), fields(""""kubernetes.pod_name":"b","stream":"stdout","file":"/var/log/pods/x/0.log","source_type":"kubernetes_logs""""))
    assertEquals(emptyList<Pair<String, String>>(), fields(""""pod":"b","job":"media/web","node":"a""""))
  }

  @Test
  fun aLokiThatKeepsPodsOutOfItsLabelsIsAskedAfterTheSelector() {
    assertEquals("""{namespace="media"} | pod="web-7d4b9c6f5-x2x7q" | container="app"""", LogQueries.loki(pod.copy(container = "app"), LokiForm.METADATA))
    assertEquals("""{k8s_namespace_name="db"} | k8s_pod_name=~"^pg-[0-9]+$"""", LogQueries.loki(LogSubject("StatefulSet", "db", "pg"), LokiForm.OPEN_TELEMETRY))
    val line = LogQueries.parseLoki("""{"status":"success","data":{"result":[{"stream":{"k8s_pod_name":"web-1","k8s_container_name":"app"},"values":[["1780000000000000000","x"]]}]}}""").single()
    assertEquals("web-1", line.pod)
    assertEquals("app", line.container)
  }

  private val nothing = """{"status":"success","data":{"resultType":"streams","result":[]}}"""
  private val one = """{"status":"success","data":{"resultType":"streams","result":[{"stream":{"pod":"web-1"},"values":[["1780000000000000000","x"]]}]}}"""

  /** The LogQL queries a Loki gets for each of [reads] pages, and their tenants, when it answers [answers] in turn. */
  private fun asked(store: Integration, reads: Int, vararg answers: String): List<Pair<String, String?>> {
    val server = MockWebServer()
    server.start()
    try {
      answers.forEach { server.enqueue(MockResponse(body = it)) }
      val logs = LogStore(KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()), store)
      runBlocking { repeat(reads) { logs.page(pod, Instant.parse("2026-12-06T00:00:00Z"), Instant.parse("2026-12-06T01:00:00Z")) } }
      assertEquals(answers.size, server.requestCount)
      return List(answers.size) { server.takeRequest().let { r -> r.url.queryParameter("query").orEmpty() to r.headers["X-Scope-OrgID"] } }
    } finally {
      server.close()
    }
  }

  private val loki = Integration(IntegrationKind.LOKI, raw(""), ServiceRef("logging", "loki-gateway", 80))

  @Test
  fun theFormThatFindsLinesIsTheOnlyOneAskedFromThenOn() {
    val queries = asked(loki, reads = 2, nothing, one, nothing).map { it.first }
    assertEquals(listOf(LokiForm.LABELS, LokiForm.METADATA, LokiForm.METADATA).map { LogQueries.loki(pod, it) }, queries)
  }

  @Test
  fun aSubjectTheKeptFormFindsNothingOfIsAskedInTheOthers() {
    val kept = LokiFormKept()
    val other = LogSubject("Pod", "shop", "otel-1")
    kept.answered("loki", pod, LokiForm.METADATA)
    assertEquals(listOf(LokiForm.METADATA), kept.toAsk("loki", pod))
    assertEquals(listOf(LokiForm.METADATA, LokiForm.LABELS, LokiForm.OPEN_TELEMETRY), kept.toAsk("loki", other))
    kept.answered("loki", other, LokiForm.OPEN_TELEMETRY)
    assertEquals(listOf(LokiForm.OPEN_TELEMETRY), kept.toAsk("loki", other))
    assertEquals(listOf(LokiForm.METADATA), kept.toAsk("loki", pod))
    assertEquals("another store", LokiForm.entries.toList(), kept.toAsk("loki-2", pod))
  }

  @Test
  fun everyFormIsAskedBeforeALogIsSaidToHoldNothing() {
    assertEquals(LokiForm.entries.map { LogQueries.loki(pod, it) }, asked(loki, reads = 1, nothing, nothing, nothing).map { it.first })
  }

  @Test
  fun theTenantOfALokiGoesWithItsQueries() {
    assertEquals(listOf("team-a"), asked(Loki.withTenant(loki, "team-a"), reads = 1, one).map { it.second })
    assertEquals("none is named until a person does", listOf(null), asked(Loki.withTenant(loki, Loki.NO_TENANT), reads = 1, one).map { it.second })
    val prometheus = loki.copy(kind = IntegrationKind.PROMETHEUS)
    assertEquals(prometheus, Loki.withTenant(prometheus, "team-a"))
    assertEquals(Loki.NO_TENANT, Loki.tenant("  "))
    assertEquals("1", Loki.tenant(" 1 "))
    assertNull(Loki.tenant("a/b"))
  }

  @Test
  fun tellsWhyAStoreDidNotAnswerInPlainWords() {
    assertEquals(
      "VictoriaLogs has no running pod (its Service has no endpoints).",
      explain("VictoriaLogs", 503, """no endpoints available for service "vlsingle-lookout""""),
    )
    assertEquals("Loki is overloaded and refused the query (HTTP 429).", explain("Loki", 429, "HTTP 429: too many outstanding requests"))
    assertEquals("VictoriaLogs is overloaded and refused the query (HTTP 503).", explain("VictoriaLogs", 503, "HTTP 503"))
    assertEquals(
      "Loki refused the query: parse error at line 1, col 12: syntax error: unexpected \$end, expecting STRING",
      explain("Loki", 400, "HTTP 400: parse error at line 1, col 12: syntax error: unexpected \$end, expecting STRING"),
    )
    assertEquals("Loki keeps its logs per tenant (HTTP 401). Name yours on the cluster's page, under Loki.", explain("Loki", 401, "HTTP 401: no org id"))
    assertEquals(
      "These credentials may not reach Loki through the API server (no access to services/proxy).",
      explain("Loki", 403, """services "loki:3100" is forbidden: User "viewer" cannot get resource "services/proxy" in API group "" in the namespace "logging""""),
    )
    // A 503 the API server gives for a pod it cannot reach is not an overload.
    for (code in listOf(502, 503)) {
      assertEquals(
        "VictoriaLogs is unreachable from the API server: error trying to reach service: dial tcp 10.244.0.9:9428: connect: connection refused",
        explain("VictoriaLogs", code, "error trying to reach service: dial tcp 10.244.0.9:9428: connect: connection refused"),
      )
    }
    assertEquals("Loki does not answer queries at this Service (HTTP 404).", explain("Loki", 404, "HTTP 404: 404 page not found"))
    assertEquals("Loki answered HTTP 500: boom", explain("Loki", 500, "HTTP 500: boom"))
  }

  private fun line(nanos: Long, text: String = "l$nanos") = StoredLine(Instant.ofEpochSecond(1_796_000_000, nanos), text, "p")

  @Test
  fun aShortPageEndsTheHistory() {
    val step = LogPaging.add(emptyList(), listOf(line(9), line(8)), limit = 3)
    assertEquals(listOf("l9", "l8"), step.lines.map { it.text })
    assertNull(step.before)
    assertNull(LogPaging.add(emptyList(), emptyList(), limit = 3).before)
  }

  @Test
  fun aFullPageAsksTheNextFromJustAfterItsOldestLine() {
    val first = LogPaging.add(emptyList(), listOf(line(9), line(8), line(7)), limit = 3)
    // Both stores leave the end of the range out, so the oldest time itself is asked again.
    assertEquals(line(7).time.plusNanos(1), first.before)
    // Another line of that same time had not fit in the first page.
    val second = LogPaging.add(first.lines, listOf(line(7), line(7, "twin"), line(5)), limit = 3)
    assertEquals(listOf("l9", "l8", "l7", "twin", "l5"), second.lines.map { it.text })
    assertEquals(line(5).time.plusNanos(1), second.before)
  }

  @Test
  fun aPageOfNothingNewStepsPastItsTime() {
    val same = listOf(line(7, "a"), line(7, "b"), line(7, "c"))
    val first = LogPaging.add(emptyList(), same, limit = 3)
    val again = LogPaging.add(first.lines, same, limit = 3)
    assertEquals(3, again.lines.size)
    assertEquals(line(7).time, again.before)
  }
}
