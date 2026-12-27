package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.InlineCredentials
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KedaTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private val samples = Json.parseToJsonElement(File("src/test/resources/keda/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun condition(type: String, status: String, reason: String = "", message: String = "") = """{"type":"$type","status":"$status","reason":"$reason","message":"$message"}"""

  private val ready = condition("Ready", "True", "ScaledObjectReady")

  private fun scaler(vararg conditions: String, annotations: String = "", spec: String = "", status: String = "", made: String = "2026-12-01T09:00:00Z", more: String = "") =
    json(
      """{"metadata":{"namespace":"shop","name":"orders","creationTimestamp":"$made","annotations":{$annotations}$more},""" +
        """"spec":{"scaleTargetRef":{"name":"orders"},"triggers":[{"type":"kafka","metadata":{"topic":"orders"}}]$spec},"status":{"hpaName":"keda-hpa-orders","conditions":[${conditions.joinToString()}]$status}}"""
    )

  private fun said(obj: JsonObject, kind: String = Keda.OBJECT) = Keda.standing(obj, kind).let { listOf(it.said?.en(), it.why?.en(), it.health, it.trouble) }

  @Test
  fun aScaledObjectSaysHowItScales() {
    assertEquals(listOf("Active", null, null, null), said(scaler(ready, condition("Active", "True", "ScalerActive"))))
    assertEquals(listOf("Cooling down", null, null, null), said(scaler(ready, condition("Active", "False", "ScalerCooldown"))))
    assertEquals(listOf("No trigger is active", null, null, null), said(scaler(ready, condition("Active", "False", "ScalerNotActive"))))
    assertEquals(listOf("Ready", null, null, null), said(scaler(ready, condition("Active", "Unknown", "UnknownState"))))
    assertEquals(listOf(null, null, null, null), said(scaler(condition("Ready", "Unknown"))))
    assertEquals(
      listOf("Cannot scale", "ScaledObject doesn't have correct scaleTargetRef specification: not found", PageHealth.WARN, Reason.CANNOT_SCALE),
      said(scaler(condition("Ready", "False", "ScaledObjectCheckFailed", "ScaledObject doesn't have correct scaleTargetRef specification: not found"))),
    )
    assertEquals(
      listOf("Cannot create its Jobs", """jobs.batch "resize-x7k2p" is forbidden: exceeded quota: shop""", PageHealth.FAIL, Reason.FAILING),
      said(samples.getValue("ScaledJob"), Keda.JOB),
    )
  }

  @Test
  fun aTriggerThatCannotBeReadIsToldOnce() {
    val lost = condition("Ready", "False", "TriggerError", "Triggers defined in ScaledObject are not working correctly")
    val events = "Its KEDAScalerFailed events say which one and why"
    assertEquals("at no replica only KEDA says so", listOf("A trigger cannot be read", events, PageHealth.WARN, Reason.UNREAD), said(scaler(lost, condition("HPAActive", "True", "ScalingDisabled"))))
    val told = condition("HPAActive", "False", "FailedGetExternalMetric", "HPA is not actively scaling: unable to get external metric shop/s0-kafka-orders")
    assertEquals("the item of its autoscaler tells it", listOf("A trigger cannot be read", "unable to get external metric shop/s0-kafka-orders", PageHealth.WARN, null), said(scaler(lost, told)))
    assertEquals(listOf("Its autoscaler cannot read its metrics", "unable to get external metric shop/s0-kafka-orders", PageHealth.WARN, null), said(scaler(ready, told)))
    assertEquals(listOf("Some triggers cannot be read", events, PageHealth.WARN, null), said(scaler(condition("Ready", "Unknown", "PartialTriggerError"))))
  }

  @Test
  fun anAddressInWhatKedaSaysStopsAtItsHost() {
    val failed = """error reading the queue: Get \"https://ci.example.com/check?of=example\": EOF"""
    val obj = scaler(condition("Ready", "False", "ScaledObjectCheckFailed", failed))
    assertEquals(listOf("Cannot scale", """error reading the queue: Get "https://ci.example.com/…": EOF""", PageHealth.WARN, Reason.CANNOT_SCALE), said(obj))
    for (kind in listOf(Keda.OBJECT, Keda.JOB)) {
      val whole = JsonObject(mapOf("apiVersion" to JsonPrimitive("keda.sh/v1alpha1"), "kind" to JsonPrimitive(kind)) + obj)
      assertEquals(kind, listOf("status.conditions[0].message"), InlineCredentials.paths(whole).map { InlineCredentials.text(it) })
    }
  }

  @Test
  fun aPauseIsReadFromTheAnnotationsAsKedaReadsThem() {
    fun paused(annotation: String, kind: String = Keda.OBJECT) = Keda.standing(scaler(ready, condition("Active", "True"), annotations = annotation), kind).let { it.said?.en() to it.paused }
    assertEquals("Paused" to true, paused(""""autoscaling.keda.sh/paused":"true""""))
    assertEquals("anything but a false is true", "Paused" to true, paused(""""autoscaling.keda.sh/paused":"yes""""))
    assertEquals("Active" to false, paused(""""autoscaling.keda.sh/paused":"false""""))
    assertEquals("Paused at 0 replicas" to true, paused(""""autoscaling.keda.sh/paused-replicas":"0""""))
    assertEquals("a ScaledJob has no count to be held at", "Active" to false, paused(""""autoscaling.keda.sh/paused-replicas":"0"""", Keda.JOB))
    assertEquals("one direction only", "Active" to false, paused(""""autoscaling.keda.sh/paused-scale-out":"true""""))
  }

  @Test
  fun thePageOfAScaledObjectListsItsTriggers() {
    val page = Keda.scaledObject(samples.getValue("ScaledObject"), now)
    assertEquals(listOf("On its fallback", "Cannot be read: queue", PageHealth.WARN, null), listOf(page.headline?.en(), page.problem?.en(), page.health, page.stopped))
    assertEquals(listOf("0" to "min", "12" to "max"), page.en().stats.map { it.value to it.label })
    assertEquals(
      listOf("With no work" to "0 replicas after 10 min", "Triggers read" to "every 15 s", "Fallback" to "the replicas it has, at least 2 · after more than 3 failed reads in a row", "Held" to "not scaled down, by an annotation"),
      page.en().rows.dropLast(1),
    )
    assertEquals("Last active", page.en().rows.last().first)
    assertEquals(
      listOf(
        listOf("queue", "7 failed reads in a row · rabbitmq · orders · target 20", false, true),
        listOf("prometheus", "active · target 100", true, false),
        listOf("cron", "not active · 4 replicas", true, false),
        listOf("cpu", "target 70%", true, false),
      ),
      page.entries.map { listOf(it.title, it.detail?.en(), it.ok, it.look) },
    )
    assertEquals(listOf("Starts above" to "5"), page.en().entries[0].more)
    assertEquals(listOf("Query" to "sum(rate(checkouts_total[2m]))"), page.en().entries[1].more)
    assertEquals(listOf("From" to "Monday to Friday at 08:00 Europe/Paris", "Until" to "Monday to Friday at 18:00 Europe/Paris"), page.en().entries[2].facts)
    assertEquals(
      listOf(
        "deployment" to Ref("Deployment", "shop", "orders"),
        "autoscaler" to Ref("HorizontalPodAutoscaler", "shop", "orders"),
        "authentication" to Ref("TriggerAuthentication", "shop", "broker", Keda.GROUP),
        "authentication" to Ref("ClusterTriggerAuthentication", null, "metrics", Keda.GROUP),
      ),
      page.en().links,
    )
  }

  @Test
  fun aScaledObjectThatIsPausedHasNoAutoscalerAndSaysNothingOfItsTriggers() {
    val page = Keda.scaledObject(scaler(ready, annotations = """"autoscaling.keda.sh/paused-replicas":"3"""", spec = ""","minReplicaCount":2""", status = ""","triggersActivity":{"s0-kafka-orders":{"isActive":true}}"""), now)
    assertEquals(listOf("Paused at 3 replicas", "Paused", null), listOf(page.headline?.en(), page.stopped?.en(), page.health))
    assertEquals(listOf("deployment"), page.en().links.map { it.first })
    assertEquals(listOf("orders" to null), page.entries.map { it.detail?.en() to it.ok })
    assertEquals("it does not go down to zero", emptyList<Pair<String, String>>(), page.en().rows)
  }

  @Test
  fun aFieldThatMayHoldACredentialIsNotShown() {
    val page = Keda.scaledObject(json("""{"metadata":{"name":"a","namespace":"shop"},"spec":{"triggers":[{"type":"rabbitmq","metadata":{"host":"amqp://shop:example@broker","password":"example","queueName":"orders"}}]}}"""), now)
    assertEquals("orders", page.entries.single().detail?.en())
    assertTrue("example" !in page.en().toString())
    val token = listOf("spec", "hashiCorpVault", "credential", "token")
    assertEquals(listOf(token), InlineCredentials.held(samples.getValue("ClusterTriggerAuthentication")))
    assertTrue(InlineCredentials.named("kind: TriggerAuthentication"))
    assertTrue("example-token" !in Keda.authentication(samples.getValue("ClusterTriggerAuthentication")).en().toString())
  }

  @Test
  fun aFieldOfATriggerIsACredentialUnlessItIsKnownToBeNone() {
    fun hidden(vararg fields: Pair<String, String>) =
      Keda.credentials(json("""{"spec":{"triggers":[{"type":"cpu"},{"type":"any","metadata":{${fields.joinToString { (key, value) -> "\"$key\":\"$value\"" }}}}]}}""")).map { it.joinToString(".").removePrefix("spec.triggers.1.metadata.") }
    val secret = listOf("password", "connection", "connectionString", "apiKey", "clientSecret", "credentials", "personalAccessToken", "key", "customHeaders", "licence", "activationCode")
    assertEquals(secret, hidden(*secret.map { it to "example" }.toTypedArray()))
    assertEquals("no figure", listOf("value", "activationValue"), hidden("value" to "example", "activationValue" to "example", "threshold" to "1.5", "queueLength" to "100Mi", "targetValue" to "70%"))
    val plain = listOf("queueName" to "orders", "value" to "20", "query" to "up", "activationValue" to "5", "username" to "shop", "timezone" to "Europe/Paris", "passwordFromEnv" to "BROKER", "password" to "")
    assertEquals(emptyList<String>(), hidden(*plain.toTypedArray()))
    for (address in listOf("broker.shop:5672", "http://metrics.monitoring:9090/prometheus", "a:6379,b:6379", "http://broker:15672/%2F")) assertEquals(address, emptyList<String>(), hidden("host" to address))
    for (address in listOf("amqp://shop:example@broker", "https://metrics.shop/api?token=example", "<hidden, item 2>")) assertEquals(address, listOf("host"), hidden("host" to address))
    for (kind in listOf("ScaledObject", "ScaledJob")) {
      assertEquals("$kind that signs in by reference", emptyList<List<String>>(), InlineCredentials.paths(samples.getValue(kind)))
      assertTrue(InlineCredentials.named("kind: $kind"))
    }
  }

  @Test
  fun thePageShowsNoFieldThatMayBeACredential() {
    val page = Keda.scaledObject(json("""{"spec":{"scaleTargetRef":{"name":"a"},"triggers":[{"type":"external","metadata":{"topic":"orders","value":"example-1","activationCode":"example-2","queueURL":"https://a:example-3@b/c"}}]}}"""), now)
    val entry = page.entries.single()
    assertEquals("orders", entry.detail?.en())
    assertTrue(entry.more.isEmpty())
  }

  @Test
  fun anAuthenticationSaysWhereEachParameterIsRead() {
    val page = Keda.authentication(samples.getValue("TriggerAuthentication"))
    assertEquals(listOf("Pod identity" to "aws"), page.en().rows)
    assertEquals(
      listOf(
        Triple("host", "Secret broker-login · uri", Ref("Secret", "shop", "broker-login")),
        Triple("vhostName", "ConfigMap broker-settings · vhost", Ref("ConfigMap", "shop", "broker-settings")),
        Triple("username", "variable BROKER_USER of the workload · container orders", null),
        Triple("token", "token of ServiceAccount orders", Ref("ServiceAccount", "shop", "orders")),
      ),
      page.entries.map { Triple(it.title, it.detail?.en(), it.target) },
    )
    assertEquals(listOf(Ref("ScaledObject", "shop", "orders", Keda.GROUP), Ref("ScaledObject", "shop", "invoices", Keda.GROUP), Ref("ScaledJob", "shop", "resize", Keda.GROUP)), page.lists.single().entries.map { it.target })
    val cluster = Keda.authentication(samples.getValue("ClusterTriggerAuthentication"))
    assertEquals(listOf("Vault" to "https://vault.example.org"), cluster.en().rows)
    assertEquals(listOf("bearerToken" to "Secret metrics-login · token", "password" to "HashiCorp Vault · secret/data/metrics · password"), cluster.entries.map { it.title to it.detail?.en() })
    assertEquals("the namespace of these is not told", listOf(null, null, null), (cluster.entries + cluster.lists.single().entries).map { it.target })
  }

  @Test
  fun nowTellsWhatDoesNotScale() {
    val lost = condition("Ready", "False", "TriggerError")
    val gone = scaler(lost, more = ""","deletionTimestamp":"2026-12-24T23:00:00Z"""")
    val young = scaler(lost, made = "2026-12-24T23:58:00Z")
    val paused = scaler(lost, annotations = """"autoscaling.keda.sh/paused":"true"""")
    val items = KedaModule.problems(KedaLists(listOf(scaler(lost), scaler(ready), gone, young, paused, samples.getValue("ScaledObject")), listOf(samples.getValue("ScaledJob"))), now)
    assertEquals(
      listOf(
        listOf("ScaledJob", "resize", "Cannot create its Jobs\njobs.batch \"resize-x7k2p\" is forbidden: exceeded quota: shop", true),
        listOf("ScaledObject", "orders", "A trigger cannot be read\nIts KEDAScalerFailed events say which one and why", false),
        listOf("ScaledObject", "orders", "On its fallback\nCannot be read: queue", false),
      ),
      items.map { listOf(it.kind, it.name, it.message.en(), it.failing) },
    )
  }

  private val asked = CopyOnWriteArrayList<String>()
  private val server = FakeServer()
  private val kube by lazy { KubeClient(server.url("").toString().trimEnd('/'), server.client) }

  private fun answer(body: String, code: Int = 200) {
    server.dispatcher = { request ->
      asked += "${request.url.encodedPath} ${request.url.queryParameter("labelSelector")}"
      MockResponse(code = code, body = body)
    }
  }

  private fun of(group: String, kind: String, name: String, obj: JsonObject = JsonObject(emptyMap())) = PageObject(group, kind, "shop", name) { obj }

  @Test
  fun aScaledJobListsTheJobsItStarted() {
    fun read() = runBlocking { withTimeout(10_000) { KedaModule.page(of(Keda.GROUP, Keda.JOB, "resize", samples.getValue("ScaledJob")), kube) { _, _ -> "v1alpha1" } } }
    answer(
      """{"items":[{"metadata":{"name":"resize-bb2c4","creationTimestamp":"2026-12-24T22:00:00Z"},"status":{"conditions":[{"type":"Complete","status":"True"}]}},
        {"metadata":{"name":"resize-cc5d6","creationTimestamp":"2026-12-24T23:00:00Z"},"status":{"active":1}}]}"""
    )
    val page = read()
    assertEquals(listOf("/apis/batch/v1/namespaces/shop/jobs scaledjob.keda.sh/name=resize"), asked.toList())
    assertEquals(listOf("1" to "running", "1" to "min", "8" to "max"), page?.en()?.stats?.map { it.value to it.label })
    assertEquals(listOf("resize-cc5d6" to null, "resize-bb2c4" to true), page?.lists?.single()?.entries?.map { it.title to it.ok })
    assertEquals("only the end of the address of a queue", "active · pictures · target 5", page?.entries?.single()?.detail?.en())
    answer("{}", code = 403)
    val refused = read()
    assertEquals(listOf(listOf("Job"), null, 0), refused?.lists?.single()?.let { listOf(it.unread, it.empty, it.entries.size) })
    assertEquals(listOf("min", "max"), refused?.en()?.stats?.map { it.label })
  }

  @Test
  fun aWorkloadSaysWhatScalesIt() {
    fun row(kind: String, name: String, group: String = "apps") = runBlocking { withTimeout(10_000) { KedaModule.guard(of(group, kind, name), kube) { _, _ -> "v1alpha1" } } }?.row(emptyList(), emptyList())
    val paused = scaler(ready, annotations = """"autoscaling.keda.sh/paused-replicas":"0"""")
    answer(JsonObject(mapOf("items" to JsonArray(listOf(paused)))).toString())
    val told = row("Deployment", "orders")
    assertEquals(listOf("orders", "ScaledObject · Paused at 0 replicas", null, false), listOf(told?.title, told?.detail?.en(), told?.ok, told?.look))
    assertEquals(Ref("ScaledObject", "shop", "orders", Keda.GROUP), told?.target)
    assertNull("another kind of the same name", row("StatefulSet", "orders"))
    assertNull(row("Deployment", "web"))
    assertNull("nothing scales it", row("DaemonSet", "orders"))
  }

  @Test
  fun aPauseAndAResumeAreAnnotations() {
    assertEquals("""{"metadata":{"annotations":{"autoscaling.keda.sh/paused":"true"}}}""", KedaWrites.pause(true))
    assertEquals("""{"metadata":{"annotations":{"autoscaling.keda.sh/paused":null,"autoscaling.keda.sh/paused-replicas":null}}}""", KedaWrites.pause(false))
    fun offered(obj: JsonObject, kind: String = Keda.OBJECT) = IntegrationModules.actions(Keda.GROUP, kind, obj, "/p")
    val active = condition("Active", "True")
    val rest = condition("Active", "False", "ScalerNotActive")
    assertEquals(listOf(KedaWrites.Pause("/p", "shop", "orders", Keda.OBJECT, pause = true)), offered(scaler(ready, active)))
    assertEquals("it may be at 0", listOf(KedaWrites.Pause("/p", "shop", "orders", Keda.OBJECT, pause = true, resting = true)), offered(scaler(ready, rest)))
    assertEquals(listOf(KedaWrites.Pause("/p", "shop", "orders", Keda.OBJECT, pause = true)), offered(scaler(ready, rest, spec = ""","minReplicaCount":1""")))
    assertEquals(listOf(KedaWrites.Pause("/p", "shop", "orders", Keda.OBJECT, pause = false)), offered(scaler(ready, rest, annotations = """"autoscaling.keda.sh/paused-replicas":"0"""")))
    assertEquals(listOf(KedaWrites.Pause("/p", "shop", "resize", Keda.JOB, pause = true)), offered(samples.getValue("ScaledJob"), Keda.JOB))
    assertTrue(offered(samples.getValue("TriggerAuthentication"), Keda.AUTH).isEmpty())
  }

  @Test
  fun aResumeSaysWhichJobsItMayDelete() {
    fun risks(paused: Boolean, spec: String) =
      KedaWrites.actions(Keda.JOB, json("""{"metadata":{"name":"resize","namespace":"shop","annotations":{"autoscaling.keda.sh/paused":"$paused"}},"spec":{$spec}}"""), "/p").flatMap { it.parts }
    val lost = listOf(WritePart.Risk(R.string.write_keda_resume_job_risk))
    assertEquals(lost, risks(paused = true, ""))
    assertEquals(emptyList<WritePart>(), risks(paused = true, """"rollout":{"strategy":"gradual"}"""))
    assertEquals(emptyList<WritePart>(), risks(paused = false, ""))
  }

  @Test
  fun theDeleteOfAScaledObjectSaysWhatItsWorkloadStaysAt() {
    fun sheet(scaled: JsonObject, workload: MockResponse) = runBlocking {
      server.dispatcher = { request -> if (request.url.encodedPath == "/apis/apps/v1/namespaces/shop/deployments/orders") workload else MockResponse(body = JsonObject(scaled + ("apiVersion" to JsonPrimitive("keda.sh/v1alpha1"))).toString()) }
      withTimeout(10_000) { KedaModule.deleted(kube, Keda.OBJECT, Keda.GROUP, "u", "/apis/keda.sh/v1alpha1/namespaces/shop/scaledobjects/orders") }.let { listOf(it?.warning?.en(), it?.note?.en()) }
    }
    fun at(replicas: Int) = MockResponse(body = """{"spec":{"replicas":$replicas}}""")
    assertEquals(listOf(null, "Its workload stays at 3 replicas, and nothing scales it any more."), sheet(scaler(ready), at(3)))
    assertEquals(listOf("Its workload has no replica now, and none starts by itself any more.", null), sheet(scaler(ready), at(0)))
    assertEquals(listOf(null, "Its workload stays at the replicas it has, even none, and nothing scales it any more."), sheet(scaler(ready), MockResponse(code = 403, body = "{}")))
    val restored = scaler(ready, spec = ""","advanced":{"restoreToOriginalReplicaCount":true}""", status = ""","originalReplicaCount":2,"scaleTargetGVKR":{"kind":"Deployment"}""")
    assertEquals(listOf(null, "KEDA sets its workload back to 2 replicas, as it had before."), sheet(restored, at(0)))
    val stopped = scaler(ready, spec = ""","advanced":{"restoreToOriginalReplicaCount":true}""", status = ""","originalReplicaCount":0,"scaleTargetGVKR":{"kind":"Deployment"}""")
    assertEquals(listOf("KEDA sets its workload back to 0 replicas, as it had before.", null), sheet(stopped, at(3)))
    assertNull("a kind of that name of another group", KedaModule.deletes(Keda.OBJECT, "example.org"))
  }

  @Test
  fun theDeleteOfAScaledJobCountsTheJobsThatRun() {
    fun sheet(jobs: MockResponse) = runBlocking {
      server.dispatcher = { request -> if (request.url.encodedPath.endsWith("/jobs")) jobs else MockResponse(body = samples.getValue("ScaledJob").toString()) }
      withTimeout(10_000) { KedaModule.deleted(kube, Keda.JOB, Keda.GROUP, "u", "/apis/keda.sh/v1alpha1/namespaces/shop/scaledjobs/resize") }.let { it?.warning?.en() to it?.unread }
    }
    assertEquals("1 of its Jobs runs now and stops with it." to emptyList<String>(), sheet(MockResponse(body = """{"items":[{"status":{"active":1}},{"status":{"succeeded":1}}]}""")))
    assertEquals(null to emptyList<String>(), sheet(MockResponse(body = """{"items":[]}""")))
    assertEquals(null to listOf("Job"), sheet(MockResponse(code = 403, body = "{}")))
  }

  @Test
  fun aChangeOfAScaledJobSaysThatItsJobsGo() {
    fun told(spec: String) = Keda.scaledJob(json("""{"metadata":{"name":"resize"},"spec":{$spec}}"""), now).details.map { it.first.en() to it.second.en() }
    val goes = listOf("On a change" to "the Jobs it started are deleted, those that run too")
    assertEquals(goes, told(""))
    assertEquals(goes, told(""""rollout":{"strategy":"immediate"}"""))
    assertEquals(emptyList<Pair<String, String>>(), told(""""rollout":{"strategy":"gradual"}"""))
    assertEquals("the field it had before", emptyList<Pair<String, String>>(), told(""""rolloutStrategy":"gradual""""))
  }

  @Test
  fun aSecretAVaultIsOpenedWithIsRead() {
    fun from(name: String) = """{"valueFrom":{"secretKeyRef":{"name":"$name","key":"k"}}}"""
    fun read(spec: String) = Keda.reads(json("""{"metadata":{"name":"vault","namespace":"shop"},"spec":{$spec}}"""), "vault-login")?.detail?.en()
    assertEquals("TriggerAuthentication · accessKey, accessSecretKey", read(""""awsSecretManager":{"credentials":{"accessKey":${from("vault-login")},"accessSecretKey":${from("vault-login")},"accessToken":${from("other")}},"secrets":[]}"""))
    assertEquals("TriggerAuthentication · clientSecret", read(""""azureKeyVault":{"credentials":{"clientId":"a","clientSecret":${from("vault-login")}}}"""))
    assertNull(read(""""gcpSecretManager":{"credentials":{"clientSecret":${from("other")}}}"""))
  }

  @Test
  fun aSecretListsTheAuthenticationsThatReadIt() {
    answer("""{"items":[${samples.getValue("TriggerAuthentication")},{"metadata":{"name":"other","namespace":"shop"},"spec":{}}]}""")
    fun needing(name: String) = runBlocking { withTimeout(10_000) { KedaModule.needing(PageObject("", "Secret", "shop", name, listOf(Integration(IntegrationKind.KEDA, raw("")))) { JsonObject(emptyMap()) }, kube) { _, _ -> "v1alpha1" } } }
    val found = needing("broker-login")
    assertEquals(listOf("broker" to "TriggerAuthentication · host"), found.entries.map { it.title to it.detail?.en() })
    assertEquals(Ref("TriggerAuthentication", "shop", "broker", Keda.GROUP), found.entries.single().target)
    assertTrue(needing("another").let { it.entries.isEmpty() && it.unread.isEmpty() })
    answer("{}", code = 403)
    assertEquals(listOf("TriggerAuthentication"), needing("broker-login").unread)
  }

  /** An autoscaler of `orders`, from 1 to 12 replicas. */
  private fun autoscaler(vararg conditions: String, name: String = "keda-hpa-orders", at: Int = 3) =
    json(
      """{"metadata":{"namespace":"shop","name":"$name"},"spec":{"scaleTargetRef":{"kind":"Deployment","name":"orders"},"minReplicas":1,"maxReplicas":12},""" +
        """"status":{"currentReplicas":$at,"desiredReplicas":$at,"conditions":[${conditions.joinToString()}]}}"""
    )

  @Test
  fun theRowOfAScaledObjectTellsItsAutoscalerToo() {
    fun row(obj: JsonObject, hpa: JsonObject?) = Keda.row(obj, hpa).let { listOf(it.detail?.en(), it.ok, it.look) }
    val active = scaler(ready, condition("Active", "True"))
    val rest = scaler(ready, condition("Active", "False", "ScalerNotActive"))
    val unread = autoscaler(condition("ScalingActive", "False", "FailedGetExternalMetric", "made up"))
    assertEquals(listOf("ScaledObject · Active", true, false), row(active, null))
    assertEquals(listOf("ScaledObject · Active · sets 3 replicas, 1 to 12", true, false), row(active, autoscaler()))
    assertEquals("at 0 KEDA alone acts", listOf("ScaledObject · No trigger is active", true, false), row(rest, autoscaler(condition("ScalingActive", "False", "ScalingDisabled"), at = 0)))
    assertEquals(listOf("ScaledObject · Active · At max 12 of 12", null, true), row(active, autoscaler(condition("ScalingLimited", "True", "TooManyReplicas"), at = 12)))
    assertEquals("told by the one that stops", listOf("ScaledObject · 3 replicas, metrics not read", null, true), row(scaler(ready, condition("HPAActive", "False")), unread))
    assertEquals(listOf("ScaledObject · On its fallback · sets 3 replicas, 1 to 12", null, true), row(scaler(ready, condition("Fallback", "True")), autoscaler()))
    assertEquals("a trouble of its own first", listOf("ScaledObject · Cannot scale", null, true), row(scaler(condition("Ready", "False", "ScaledObjectCheckFailed")), unread))
  }

  @Test
  fun anAutoscalerKedaMadeHasNoRowOfItsOwn() {
    fun rows(hpa: JsonObject?, scaled: JsonObject): List<Pair<String, String?>> {
      answer("""{"items":[$scaled]}""")
      val of = PageObject("apps", "Deployment", "shop", "orders", listOf(Integration(IntegrationKind.KEDA, raw("")))) { JsonObject(emptyMap()) }
      val guard = runBlocking { withTimeout(10_000) { KedaModule.guard(of, kube) { _, _ -> "v1alpha1" } } }
      return IntegrationModules.guardRows(hpa, listOfNotNull(guard), emptyList(), listOfNotNull(hpa)).map { it.title to it.target?.kind }
    }
    val active = scaler(ready, condition("Active", "True"))
    assertEquals(listOf("orders" to "ScaledObject"), rows(autoscaler(), active))
    assertEquals("one a person made", listOf("web" to "HorizontalPodAutoscaler", "orders" to "ScaledObject"), rows(autoscaler(name = "web"), active))
    assertEquals("paused", listOf("orders" to "ScaledObject"), rows(null, scaler(ready, annotations = """"autoscaling.keda.sh/paused":"true"""")))
  }

  @Test
  fun aTargetIsADeploymentUnlessItSaysOtherwise() {
    fun target(ref: String) = Keda.target(json("""{"metadata":{"namespace":"shop"},"spec":{"scaleTargetRef":{$ref}}}"""))
    assertEquals(Ref("Deployment", "shop", "a"), target(""""name":"a""""))
    assertEquals(Ref("StatefulSet", "shop", "a"), target(""""name":"a","kind":"StatefulSet""""))
    assertEquals(Ref("Rollout", "shop", "a", "argoproj.io"), target(""""name":"a","kind":"Rollout","apiVersion":"argoproj.io/v1alpha1""""))
    assertNull(target(""))
  }
}
