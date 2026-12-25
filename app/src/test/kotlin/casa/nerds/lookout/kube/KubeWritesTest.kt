package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KubeWritesTest {

  /** What a test queues no answer for is a list of quotas or limits a dry run reads after it: there are none. */
  private val server = FakeServer().apply { dispatcher = { MockResponse(body = """{"items":[]}""") } }

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), server.client)

  @Test
  fun restartPatchesThePodTemplateAndCanDryRun() = runTest {
    server.enqueue(MockResponse(body = """{"spec":{"paused":false}}"""))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = true)
    assertEquals("GET", server.takeRequest().method)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/apis/apps/v1/namespaces/media/deployments/jellyfin?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/strategic-merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertTrue(r.body!!.utf8().contains("kubectl.kubernetes.io/restartedAt"))
  }

  @Test
  fun aPausedDeploymentIsNotRestarted() = runTest {
    // The patch would be accepted and replace no pod: nothing is sent, in the dry run either.
    server.enqueue(MockResponse(body = """{"spec":{"paused":true}}"""))
    val error = runCatching { writes().apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = true) }.exceptionOrNull()
    assertTrue(error.toString(), error!!.en().contains("paused"))
    assertEquals("GET", server.takeRequest().method)
    // Only a Deployment can be paused: another workload is restarted at once.
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Restart("StatefulSet", "db", "pg"), dryRun = true)
    assertEquals("PATCH", server.takeRequest().method)
  }

  private fun scale(replicas: Int?, version: String) = MockResponse(body = """{"metadata":{"resourceVersion":"$version"},"spec":{${replicas?.let { "\"replicas\":$it" }.orEmpty()}}}""")

  @Test
  fun scaleReadsTheLiveCountThenSendsItsChangeHeldToThatVersion() = runTest {
    server.enqueue(scale(1, "7"))
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(WriteAction.Scale("StatefulSet", "db", "pg", from = 1, to = 3), dryRun = false)
    assertEquals("/apis/apps/v1/namespaces/db/statefulsets/pg/scale", server.takeRequest().target)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/apis/apps/v1/namespaces/db/statefulsets/pg/scale?fieldManager=lookout", r.target)
    assertEquals("""{"metadata":{"resourceVersion":"7"},"spec":{"replicas":3}}""", r.body!!.utf8())
    assertEquals(r.body.utf8(), sent.body)
  }

  @Test
  fun aPathThatWouldLoseItsDryRunIsNeverSent() = runTest {
    val lost = WriteAction.Delete("/api/v1/namespaces/shop/pods/web#", "Pod", null, "shop", "web", uid = null)
    for (dryRun in listOf(true, false)) assertTrue(runCatching { writes().apply(lost, dryRun) }.exceptionOrNull() is ApiPathException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun theCheckOfAScaleDownSaysWhatGoesWithTheReplicas() = runTest {
    fun volume(claim: String, policy: String) =
      """{"spec":{"claimRef":{"namespace":"db","name":"$claim"},"persistentVolumeReclaimPolicy":"$policy"},"status":{"phase":"Bound"}}"""
    suspend fun said(volumes: MockResponse): String? {
      server.enqueue(scale(3, "7"))
      server.enqueue(MockResponse(body = "{}"))
      server.enqueue(MockResponse(body = """{"metadata":{"name":"pg","namespace":"db"},"spec":{"persistentVolumeClaimRetentionPolicy":{"whenScaled":"Delete"},"volumeClaimTemplates":[{"metadata":{"name":"data"}}]}}"""))
      server.enqueue(volumes)
      return writes().apply(WriteAction.Scale("StatefulSet", "db", "pg", from = 3, to = 1), dryRun = true).caution?.en()
    }
    fun listed(policy: String) = MockResponse(body = """{"items":[${volume("data-pg-0", policy)},${volume("data-pg-1", policy)},${volume("data-pg-2", policy)}]}""")
    val goes = "2 claims are deleted with the replicas it stops (whenScaled: Delete)."
    assertEquals("$goes The data on 2 volumes is lost.", said(listed("Delete")))
    assertEquals("$goes The data stays: the reclaim policy keeps the volumes.", said(listed("Retain")))
    assertEquals("$goes Whether the data stays is not known: the volumes were not read.", said(MockResponse(code = 403, body = "{}")))
  }

  @Test
  fun theCheckOfAScaleToNoneNamesTheServicesLeftWithoutAPod() = runTest {
    fun service(name: String, selector: String) = """{"metadata":{"name":"$name"},"spec":{"selector":$selector}}"""
    val front = service("web", """{"app":"web","tier":"front"}""")
    val admin = service("web-admin", """{"tier":"front","app":"web"}""")
    val shared = service("shop", """{"app":"web"}""")
    val other = service("db", """{"app":"db"}""")
    suspend fun said(vararg services: String, beside: MockResponse = MockResponse(body = """{"items":[]}"""), selector: String = """{"matchLabels":{"app":"web","tier":"front"}}""", to: Int = 0): String? {
      server.dispatcher = { request ->
        when (request.url.encodedPath.substringAfter("/shop/")) {
          "deployments/web/scale" -> scale(2, "7")
          "deployments/web" -> MockResponse(body = """{"spec":{"selector":$selector,"template":{"metadata":{"labels":{"app":"web","tier":"front"}}}}}""")
          "services" -> MockResponse(body = """{"items":[${services.joinToString()}]}""")
          "pods" -> {
            assertEquals("app=web,tier!=front" to "status.phase=Running", request.url.queryParameter("labelSelector") to request.url.queryParameter("fieldSelector"))
            beside
          }
          else -> MockResponse(body = """{"items":[]}""")
        }
      }
      return writes().apply(WriteAction.Scale("Deployment", "shop", "web", from = 2, to = to), dryRun = true).caution?.en()
    }
    assertEquals("No pod left: the Service web answers nothing", said(front, other))
    assertEquals("No pod left: the Services web, web-admin answer nothing", said(admin, front))
    assertEquals("No pod left: the Service shop answers nothing", said(shared))
    val none = "No pod left: the app stops"
    assertEquals("it leads to other pods too", none, said(shared, beside = MockResponse(body = """{"items":[{"metadata":{"name":"web-back-1"}}]}""")))
    assertEquals("whether it does is not known", none, said(shared, beside = MockResponse(code = 403, body = "{}")))
    assertEquals("an expression has no opposite to ask for", none, said(front, selector = """{"matchLabels":{"app":"web"},"matchExpressions":[{"key":"tier","operator":"Exists"}]}"""))
    assertEquals(none, said(other))
    assertNull("one pod is left", said(front, to = 1))
  }

  @Test
  fun theCheckOfALowerRangeSaysWhatGoesWithTheReplicasOfAStatefulSet() = runTest {
    // It runs 4 replicas, between 3 and 6 until now.
    suspend fun said(min: Int, max: Int, policy: String = "Delete", behavior: String = "", kind: String = "StatefulSet"): String? {
      server.enqueue(MockResponse(body = "{}"))
      server.enqueue(MockResponse(body = """{"spec":{"scaleTargetRef":{"apiVersion":"apps/v1","kind":"$kind","name":"pg"},"minReplicas":3,"maxReplicas":6$behavior}}"""))
      if (kind == "StatefulSet") {
        server.enqueue(MockResponse(body = """{"metadata":{"name":"pg","namespace":"db"},"spec":{"replicas":4,"persistentVolumeClaimRetentionPolicy":{"whenScaled":"Delete"},"volumeClaimTemplates":[{"metadata":{"name":"data"}}]}}"""))
        val volumes = (0..3).joinToString { """{"spec":{"claimRef":{"namespace":"db","name":"data-pg-$it"},"persistentVolumeReclaimPolicy":"$policy"},"status":{"phase":"Bound"}}""" }
        // Read once for what goes at once, once for what may go later.
        repeat(listOf(max < 4, min < minOf(3, max) && behavior.isEmpty()).count { it }) { server.enqueue(MockResponse(body = """{"items":[$volumes]}""")) }
      }
      return writes().apply(WriteAction.AutoscalerRange("db", "pg", fromMin = 3, fromMax = 6, min = min, max = max), dryRun = true).caution?.en()
    }
    assertNull("no replica stops", said(3, 5))
    val later = "It may now go down to 1: the claims of the replicas it stops are deleted (whenScaled: Delete)."
    assertEquals("$later Their data is lost with them.", said(1, 6))
    assertEquals("$later The data stays: the reclaim policy keeps the volumes.", said(1, 6, policy = "Retain"))
    assertEquals("1 claim is deleted with the replica it stops (whenScaled: Delete). The data on 1 volume is lost.\n$later Their data is lost with them.", said(1, 3))
    val disabled = ""","behavior":{"scaleDown":{"selectPolicy":"Disabled"}}"""
    assertNull("it never scales down", said(1, 6, behavior = disabled))
    assertEquals("the maximum holds all the same", "2 claims are deleted with the replicas it stops (whenScaled: Delete). The data on 2 volumes is lost.", said(1, 2, behavior = disabled))
    assertNull(said(1, 2, kind = "Deployment"))
  }

  @Test
  fun aScaleFromACountTheClusterNoLongerHasIsRefusedWithTheLiveCount() = runTest {
    // The page showed 3; an autoscaler has since gone to 10: sending 4 would stop six pods.
    server.enqueue(scale(10, "9"))
    val error = runCatching { writes().apply(WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 4), dryRun = true) }.exceptionOrNull()
    assertEquals(10, (error as ScaleMovedException).live)
    assertEquals("The replicas are 10 on the cluster now, not 3: nothing was sent.", error.en())
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aScaleWhoseCountMovesBeforeItLandsIsRefused() = runTest {
    server.enqueue(scale(3, "7"))
    server.enqueue(MockResponse(code = 409, body = """{"kind":"Status","code":409,"message":"the object has been modified"}"""))
    server.enqueue(scale(10, "9"))
    val error = runCatching { writes().apply(WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 4), dryRun = false) }.exceptionOrNull()
    assertEquals(10, (error as ScaleMovedException).live)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun aScaleIsSentAgainWhenOnlyTheStatusMovedUnderIt() = runTest {
    server.enqueue(scale(3, "7"))
    server.enqueue(MockResponse(code = 409, body = """{"kind":"Status","code":409,"message":"the object has been modified"}"""))
    server.enqueue(scale(3, "8"))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 4), dryRun = false)
    repeat(3) { server.takeRequest() }
    assertEquals("""{"metadata":{"resourceVersion":"8"},"spec":{"replicas":4}}""", server.takeRequest().body!!.utf8())
  }

  @Test
  fun aScaleRefusedEveryTimeWhileTheCountStaysIsGivenUpWithoutAMovedCount() = runTest {
    repeat(3) { n ->
      server.enqueue(scale(3, "${7 + n}"))
      server.enqueue(MockResponse(code = 409, body = """{"kind":"Status","code":409,"message":"the object has been modified"}"""))
    }
    server.enqueue(scale(3, "10"))
    val error = runCatching { writes().apply(WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 4), dryRun = false) }.exceptionOrNull()
    assertEquals("The workload kept changing while the scale was sent: nothing was sent.", (error as TxtException).en())
    assertEquals(7, server.requestCount)
  }

  @Test
  fun aScaleFromZeroReadsTheCountTheScaleLeavesOut() = runTest {
    server.enqueue(scale(null, "7"))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Scale("Deployment", "shop", "web", from = 0, to = 1), dryRun = true)
    server.takeRequest()
    assertEquals("""{"metadata":{"resourceVersion":"7"},"spec":{"replicas":1}}""", server.takeRequest().body!!.utf8())
  }

  @Test
  fun anAutoscalerRangePatchesItsMinimumAndMaximum() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.AutoscalerRange("shop", "web", fromMin = 2, fromMax = 4, min = 2, max = 6), dryRun = true)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/apis/autoscaling/v2/namespaces/shop/horizontalpodautoscalers/web?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"spec":{"minReplicas":2,"maxReplicas":6}}""", r.body!!.utf8())
  }

  @Test
  fun anAutoscalerThatStartsFromZeroKeepsItsMinimum() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val range = WriteAction.AutoscalerRange("shop", AutoscalerHold("mailer", 0, 5, floor = 0))
    writes().apply(range.copy(max = 8), dryRun = true)
    assertEquals("""{"spec":{"minReplicas":0,"maxReplicas":8}}""", server.takeRequest().body!!.utf8())
    for (bad in listOf(range.copy(max = 0), range.copy(floor = 1))) assertTrue(runCatching { writes().apply(bad, dryRun = true) }.isFailure)
  }

  @Test
  fun anAutoscalerRangeWhoseMinimumPassesItsMaximumIsRefusedBeforeAnyRequest() = runTest {
    val error = runCatching { writes().apply(WriteAction.AutoscalerRange("shop", "web", 2, 4, min = 5, max = 4), dryRun = true) }.exceptionOrNull()
    assertEquals("The minimum must be at least 1 and at most the maximum", (error as TxtException).en())
    assertEquals(0, server.requestCount)
  }

  @Test
  fun deletesANamespacedObjectInTheBackgroundHeldToItsUid() = runTest {
    server.enqueue(MockResponse(body = """{"kind":"Status","status":"Success"}"""))
    val sent = writes().apply(WriteAction.Delete("/apis/apps/v1/namespaces/shop/deployments/web", "Deployment", "apps", "shop", "web", "u-1"), dryRun = false)
    val r = server.takeRequest()
    assertEquals("DELETE", r.method)
    assertEquals("/apis/apps/v1/namespaces/shop/deployments/web?fieldManager=lookout", r.target)
    assertEquals("application/json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"apiVersion":"v1","kind":"DeleteOptions","propagationPolicy":"Background","preconditions":{"uid":"u-1"}}""", r.body!!.utf8())
    assertEquals(r.body.utf8(), sent.body)
    assertEquals(null, sent.stays)
  }

  @Test
  fun aDeleteDryRunAsksForItInTheQueryAndTheOptions() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(WriteAction.Delete("/api/v1/namespaces/shop", "Namespace", null, "", "shop", "u-2"), dryRun = true)
    val r = server.takeRequest()
    assertEquals("/api/v1/namespaces/shop?fieldManager=lookout&dryRun=All", r.target)
    assertTrue(r.body!!.utf8().endsWith(""","dryRun":["All"]}"""))
    // The request shown is the one that deletes.
    assertTrue(!sent.body!!.contains("dryRun"))
  }

  @Test
  fun deletesACustomResourceDefinitionByItsClusterPath() = runTest {
    server.enqueue(MockResponse(body = """{"kind":"CustomResourceDefinition","metadata":{"name":"widgets.demo.lookout.dev","deletionTimestamp":"2026-12-07T10:00:00Z","finalizers":["customresourcecleanup.apiextensions.k8s.io"]}}"""))
    val path = "/apis/apiextensions.k8s.io/v1/customresourcedefinitions/widgets.demo.lookout.dev"
    val sent = writes().apply(WriteAction.Delete(path, "CustomResourceDefinition", "apiextensions.k8s.io", "", "widgets.demo.lookout.dev", "u-3"), dryRun = false)
    assertEquals("$path?fieldManager=lookout", server.takeRequest().target)
    assertEquals(listOf("customresourcecleanup.apiextensions.k8s.io"), sent.stays)
  }

  @Test
  fun deletingThePodOfAJobWithNoTryLeftSaysTheJobFails() = runTest {
    suspend fun caution(job: MockResponse): String? {
      server.enqueue(MockResponse(body = """{"kind":"Pod","metadata":{"name":"migrate-x","ownerReferences":[{"kind":"Job","name":"migrate"}]}}"""))
      server.enqueue(job)
      val said = writes().apply(WriteAction.Delete("/api/v1/namespaces/shop/pods/migrate-x", "Pod", null, "shop", "migrate-x", "u-5", after = PodAfter.TRY), dryRun = true).caution?.en()
      assertEquals("DELETE", server.takeRequest().method)
      assertEquals("/apis/batch/v1/namespaces/shop/jobs/migrate", server.takeRequest().target)
      return said
    }
    fun job(spec: String, status: String = "") = MockResponse(body = """{"spec":{$spec},"status":{$status}}""")
    val fails = "Its Job has no try left: without this pod the whole Job fails."
    assertEquals(fails, caution(job(""""backoffLimit":0""")))
    assertEquals(fails, caution(job(""""backoffLimit":2""", """"failed":2""")))
    assertNull("one try is left", caution(job(""""backoffLimit":2""", """"failed":1""")))
    assertNull("tries counted by index", caution(job(""""backoffLimit":2147483647,"backoffLimitPerIndex":0""")))
    assertNull("an exit code it may leave uncounted", caution(job(""""backoffLimit":0,"podFailurePolicy":{"rules":[{"action":"Ignore","onExitCodes":{"operator":"In","values":[143]}}]}""")))
    assertNull("a Job it may not read", caution(MockResponse(code = 403, body = "{}")))
  }

  @Test
  fun aForceDeleteOfAPodHasNoGracePeriod() = runTest {
    server.enqueue(MockResponse(body = """{"kind":"Status","status":"Success"}"""))
    writes().apply(WriteAction.Delete("/api/v1/namespaces/media/pods/p-1", "Pod", null, "media", "p-1", "u-4", force = true), dryRun = false)
    val r = server.takeRequest()
    assertEquals("/api/v1/namespaces/media/pods/p-1?fieldManager=lookout", r.target)
    assertTrue(r.body!!.utf8().contains(""""gracePeriodSeconds":0"""))
    assertTrue(r.body.utf8().contains(""""propagationPolicy":"Background""""))
  }

  @Test
  fun createPostsTheObjectStrictlyAndTellsTheNameItGot() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"name":"once-x7k2p","namespace":"shop"}}"""))
    val obj = KubeClient.json.decodeFromString(JsonObject.serializer(), """{"apiVersion":"batch/v1","kind":"Job","metadata":{"generateName":"once-","namespace":"shop"}}""")
    val sent = writes().apply(WriteAction.Create("/apis/batch/v1/namespaces/shop/jobs", "shop", "once-", "Job", obj), dryRun = true)
    val r = server.takeRequest()
    assertEquals("POST", r.method)
    assertEquals("/apis/batch/v1/namespaces/shop/jobs?fieldManager=lookout&dryRun=All&fieldValidation=Strict", r.target)
    assertEquals("application/json; charset=utf-8", r.headers["Content-Type"])
    assertEquals(obj, KubeClient.json.decodeFromString(JsonObject.serializer(), r.body!!.utf8()))
    assertEquals("once-x7k2p", sent.created)
    assertEquals(r.body.utf8(), sent.body)
  }

  @Test
  fun theCheckOfACopySaysWhichServicesSendItTraffic() = runTest {
    fun service(name: String, selector: String) = """{"metadata":{"name":"$name"},"spec":{"selector":{$selector}}}"""
    val services = listOf(service("web-canary", """"app":"web""""), service("web", """"app":"web""""), service("db", """"app":"db""""), service("web-v2", """"app":"web","v":"2""""), service("outside", "")).joinToString()
    val asked = mutableListOf<String>()
    suspend fun said(labels: String, running: Boolean = true, kind: String = "Deployment", dryRun: Boolean = true): String? {
      server.dispatcher = { r ->
        asked += r.target
        when {
          r.method == "POST" -> MockResponse(body = "{}")
          "/pods" in r.target -> MockResponse(body = if (running) """{"items":[{"metadata":{"name":"web-1"}}]}""" else """{"items":[]}""")
          else -> MockResponse(body = """{"items":[$services]}""")
        }
      }
      val obj = """{"kind":"$kind","metadata":{"name":"web-copy","labels":{$labels}},"spec":{"template":{"metadata":{"labels":{$labels}}}}}"""
      val create = WriteAction.Create("/apis/apps/v1/namespaces/shop/deployments", "shop", "web-copy", kind, KubeClient.json.decodeFromString(JsonObject.serializer(), obj))
      return writes().apply(create, dryRun).caution?.en()
    }
    assertEquals("The Services web, web-canary already lead to other pods. The new ones get a share of their traffic: they have the labels these Services select.", said(""""app":"web""""))
    assertEquals("one read for two Services that select alike", listOf("/api/v1/namespaces/shop/pods?limit=1&fieldSelector=status.phase%3DRunning&labelSelector=app%3Dweb"), asked.filter { "/pods" in it })
    assertEquals("The Service db already leads to other pods. The new ones get a share of its traffic: they have the labels it selects.", said(""""app":"db"""", kind = "Pod"))
    assertNull("a Service made before its app leads to no pod yet", said(""""app":"web"""", running = false))
    assertNull(said(""""app":"other""""))
    assertNull("a machine is no pod", said(""""app":"web"""", kind = "NodePool"))
    assertNull(said(""""app":"web"""", dryRun = false))
  }

  @Test
  fun createShowsASecretWithoutItsValues() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val obj = KubeClient.json.decodeFromString(JsonObject.serializer(), """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"s","namespace":"shop"},"stringData":{"password":"hunter2"}}""")
    val sent = writes().apply(WriteAction.Create("/api/v1/namespaces/shop/secrets", "shop", "s", "Secret", obj), dryRun = false)
    assertTrue(server.takeRequest().body!!.utf8().contains("hunter2"))
    assertTrue(!sent.body!!.contains("hunter2"))
    assertEquals("s", sent.created ?: "s")
  }

  @Test
  fun refusesKindsWithoutRollouts() = runTest {
    val error = runCatching { writes().apply(WriteAction.Restart("Job", "x", "y"), dryRun = true) }.exceptionOrNull()
    assertTrue(error is TxtException)
  }

  @Test
  fun sendsToAServiceTheRequestAsItIs() = runTest {
    server.enqueue(MockResponse(body = """{"silenceID":"abc"}"""))
    val path = "/api/v1/namespaces/monitoring/services/alertmanager-operated:9093/proxy/api/v2/silences"
    writes().toService(Sent("POST", path, """{"comment":"swap"}"""))
    val post = server.takeRequest()
    assertEquals("POST", post.method)
    assertEquals(path, post.target)
    assertEquals("application/json; charset=utf-8", post.headers["Content-Type"])
    assertEquals("""{"comment":"swap"}""", post.body!!.utf8())

    server.enqueue(MockResponse(body = ""))
    writes().toService(Sent("DELETE", "/api/v1/namespaces/monitoring/services/am:9093/proxy/api/v2/silence/abc", null))
    val delete = server.takeRequest()
    assertEquals("DELETE", delete.method)
    assertEquals("/api/v1/namespaces/monitoring/services/am:9093/proxy/api/v2/silence/abc", delete.target)
  }

  @Test
  fun tellsWhatTheServiceAnswered() = runTest {
    server.enqueue(MockResponse(code = 400, body = "\"silence invalid: at least one matcher must not match the empty string\"\n"))
    val error = runCatching { writes().toService(Sent("POST", "/api/v1/namespaces/m/services/am:9093/proxy/api/v2/silences", "{}")) }.exceptionOrNull() as KubeApiException
    assertEquals(400, error.code)
    assertTrue(error.en().contains("at least one matcher must not match the empty string"))
  }

  @Test
  fun surfacesForbidden() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","message":"deployments.apps is forbidden"}"""))
    val error = runCatching { writes().apply(WriteAction.Restart("Deployment", "a", "b"), dryRun = true) }.exceptionOrNull() as KubeApiException
    assertEquals("deployments.apps is forbidden", error.en())
  }

  private val editPath = "/apis/apps/v1/namespaces/web/deployments/shop"

  private fun shop(version: String, image: String, ready: Int = 1) =
    """{"kind":"Deployment","metadata":{"name":"shop","resourceVersion":"$version"},"spec":{"template":{"spec":{"containers":[{"name":"web","image":"$image"}]}}},"status":{"readyReplicas":$ready}}"""

  private fun held(obj: String, edit: ObjectEdit) = ObjectEdits.mark(KubeClient.json.parseToJsonElement(obj) as JsonObject, edit)

  private fun edit(edit: ObjectEdit) = WriteAction.Edit(editPath, "web", "shop", held(shop("41", "nginx:1.27"), edit), edit)

  @Test
  fun anEditReadsTheObjectPatchesItAndDiffsTheAnswer() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(MockResponse(body = shop("41", "nginx:1.28")))
    val sent = writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = true)
    assertEquals("$editPath", server.takeRequest().target)
    val patch = server.takeRequest()
    assertEquals("PATCH", patch.method)
    assertEquals("$editPath?fieldManager=lookout&dryRun=All", patch.target)
    assertEquals("application/strategic-merge-patch+json; charset=utf-8", patch.headers["Content-Type"])
    assertEquals(sent.body, patch.body!!.utf8())
    assertEquals(
      listOf(DiffLine(DiffMark.REMOVED, "        image: nginx:1.27"), DiffLine(DiffMark.ADDED, "        image: nginx:1.28")),
      sent.diff!!.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED },
    )
  }

  @Test
  fun aLabelEditIsAMergePatch() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(MockResponse(body = shop("42", "nginx:1.27")))
    writes().apply(edit(ObjectEdit.Meta(annotation = false, "tier", "front")), dryRun = false)
    server.takeRequest()
    val patch = server.takeRequest()
    assertEquals("$editPath?fieldManager=lookout", patch.target)
    assertEquals("application/merge-patch+json; charset=utf-8", patch.headers["Content-Type"])
    assertEquals("""{"metadata":{"resourceVersion":"41","labels":{"tier":"front"}}}""", patch.body!!.utf8())
  }

  @Test
  fun anEditFollowsAStatusThatMovedSinceThePageReadTheObject() = runTest {
    server.enqueue(MockResponse(body = shop("57", "nginx:1.27", ready = 0)))
    server.enqueue(MockResponse(body = shop("58", "nginx:1.28", ready = 0)))
    val sent = writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = false)
    assertEquals("""{"metadata":{"resourceVersion":"57"},"spec":{"template":{"spec":{"containers":[{"name":"web","image":"nginx:1.28"}]}}}}""", sent.body)
  }

  @Test
  fun anEditOfAValueChangedMeanwhileSendsNothing() = runTest {
    server.enqueue(MockResponse(body = shop("42", "nginx:1.26")))
    val error = runCatching { writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = true) }.exceptionOrNull()
    assertEquals(ObjectEdits.CONFLICT.en(), error!!.en())
    assertEquals(1, server.requestCount)
  }

  private fun modified() = MockResponse(code = 409, body = """{"kind":"Status","message":"Operation cannot be fulfilled on deployments.apps \"shop\": the object has been modified; please apply your changes to the latest version and try again"}""")

  @Test
  fun anEditIsSentAgainWhenTheObjectMovesBeforeItLands() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(modified())
    server.enqueue(MockResponse(body = shop("42", "nginx:1.27", ready = 0)))
    server.enqueue(MockResponse(body = shop("43", "nginx:1.28", ready = 0)))
    val sent = writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = false)
    assertTrue(sent.body!!.contains(""""resourceVersion":"42""""))
    assertEquals(4, server.requestCount)
  }

  @Test
  fun aConflictTheServerFindsReadsTheSame() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(modified())
    server.enqueue(MockResponse(body = shop("42", "nginx:1.26")))
    val error = runCatching { writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = false) }.exceptionOrNull()
    assertEquals(ObjectEdits.CONFLICT.en(), error!!.en())
    assertEquals("the value is another one: it is not sent again", 3, server.requestCount)
  }

  @Test
  fun anObjectThatNeverSettlesIsLeftAsItIs() = runTest {
    server.dispatcher = { r -> if (r.method == "GET") MockResponse(body = shop("41", "nginx:1.27")) else modified() }
    val error = runCatching { writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = false) }.exceptionOrNull()
    assertEquals(ObjectEdits.CONFLICT.en(), error!!.en())
    assertEquals(6, server.requestCount)
  }

  private val podPath = "/api/v1/namespaces/web/pods/shop-1"

  private fun pod(limit: String, policy: String = "") =
    "{\"apiVersion\":\"v1\",\"kind\":\"Pod\",\"metadata\":{\"name\":\"shop-1\",\"resourceVersion\":\"41\"},\"spec\":{\"containers\":[{\"name\":\"web\",\"image\":\"nginx:1.27\",$policy\"resources\":{\"limits\":{\"memory\":\"$limit\"}}}]},\"status\":{\"phase\":\"Running\",\"qosClass\":\"Burstable\"}}"

  @Test
  fun theLimitOfARunningPodGoesThroughItsResize() = runTest {
    val limit = ObjectEdit.Resources("web", "memory", limit = true, "1Gi")
    val more = WriteAction.Edit(podPath, "web", "shop-1", held(pod("512Mi"), limit), limit)
    server.enqueue(MockResponse(body = pod("512Mi")))
    server.enqueue(MockResponse(body = pod("1Gi")))
    val sent = writes().apply(more, dryRun = true)
    assertEquals(podPath, server.takeRequest().target)
    assertEquals("$podPath/resize?fieldManager=lookout&dryRun=All", server.takeRequest().target)
    assertEquals("$podPath/resize", sent.path)
    assertNull(sent.caution)
    val policy = "\"resizePolicy\":[{\"resourceName\":\"cpu\",\"restartPolicy\":\"NotRequired\"},{\"resourceName\":\"memory\",\"restartPolicy\":\"RestartContainer\"}],"
    server.enqueue(MockResponse(body = pod("512Mi", policy)))
    server.enqueue(MockResponse(body = pod("1Gi", policy)))
    assertEquals("The container web restarts: its resizePolicy asks for it.", writes().apply(more, dryRun = true).caution?.en())
  }

  private val mapPath = "/api/v1/namespaces/web/configmaps/site"

  private fun site(version: String, greeting: String, observed: Int = 1) =
    KubeClient.json.parseToJsonElement(
      """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"site","namespace":"web","uid":"u-1","resourceVersion":"$version","managedFields":[{"manager":"kubectl"}]},"data":{"greeting":"$greeting"},"status":{"observed":$observed}}"""
    ) as JsonObject

  private fun yaml(base: JsonObject, greeting: String) =
    WriteAction.EditYaml(mapPath, "web", "site", YamlEdit.clean(base), YamlEdit.clean(site("0", greeting)))

  @Test
  fun aYamlEditReadsTheObjectPatchesWhatChangedAndDiffsTheAnswer() = runTest {
    server.enqueue(MockResponse(body = site("41", "hello").toString()))
    server.enqueue(MockResponse(body = site("41", "bonjour").toString()))
    val sent = writes().apply(yaml(site("41", "hello"), "bonjour"), dryRun = true)
    assertEquals(mapPath, server.takeRequest().target)
    val patch = server.takeRequest()
    assertEquals("PATCH", patch.method)
    assertEquals("$mapPath?fieldManager=lookout&dryRun=All&fieldValidation=Strict", patch.target)
    assertEquals("application/json-patch+json; charset=utf-8", patch.headers["Content-Type"])
    assertEquals(sent.body, patch.body!!.utf8())
    assertEquals(
      KubeClient.json.parseToJsonElement("""[{"op":"test","path":"/metadata/resourceVersion","value":"41"},{"op":"replace","path":"/data/greeting","value":"bonjour"}]"""),
      KubeClient.json.parseToJsonElement(sent.body!!),
    )
    assertEquals("PATCH", sent.method)
    assertEquals(listOf(DiffLine(DiffMark.REMOVED, "  greeting: hello"), DiffLine(DiffMark.ADDED, "  greeting: bonjour")), sent.diff!!.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED })
  }

  @Test
  fun aYamlEditFollowsAStatusThatMovedAndTestsTheVersionItRead() = runTest {
    server.enqueue(MockResponse(body = site("57", "hello", observed = 2).toString()))
    server.enqueue(MockResponse(body = site("58", "bonjour", observed = 2).toString()))
    val sent = writes().apply(yaml(site("41", "hello"), "bonjour"), dryRun = false)
    server.takeRequest()
    assertEquals("$mapPath?fieldManager=lookout&fieldValidation=Strict", server.takeRequest().target)
    assertTrue(sent.body!!.contains("""{"op":"test","path":"/metadata/resourceVersion","value":"57"}"""))
    assertTrue(!sent.body.contains("observed"))
  }

  @Test
  fun aYamlEditOfAnObjectEditedMeanwhileSendsNothing() = runTest {
    server.enqueue(MockResponse(body = site("42", "hola").toString()))
    val error = runCatching { writes().apply(yaml(site("41", "hello"), "bonjour"), dryRun = true) }.exceptionOrNull()
    assertTrue(error is ObjectChangedException)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aConflictTheServerFindsOnAYamlEditReadsTheSame() = runTest {
    server.enqueue(MockResponse(body = site("41", "hello").toString()))
    server.enqueue(MockResponse(code = 409, body = """{"kind":"Status","message":"Operation cannot be fulfilled on configmaps \"site\": the object has been modified"}"""))
    server.enqueue(MockResponse(body = site("42", "hola").toString()))
    val error = runCatching { writes().apply(yaml(site("41", "hello"), "bonjour"), dryRun = false) }.exceptionOrNull()
    assertTrue(error is ObjectChangedException)
  }

  @Test
  fun aPatchWhoseTestFailsIsMadeAgainOnTheObjectAsItIsNow() = runTest {
    server.enqueue(MockResponse(body = site("41", "hello").toString()))
    server.enqueue(MockResponse(code = 422, body = """{"kind":"Status","message":"the server rejected our request due to an error in our request","reason":"Invalid","code":422}"""))
    // Read to tell a test that failed from an invalid object, then to edit it again.
    repeat(2) { server.enqueue(MockResponse(body = site("42", "hello", observed = 2).toString())) }
    server.enqueue(MockResponse(body = site("43", "bonjour", observed = 2).toString()))
    val sent = writes().apply(yaml(site("41", "hello"), "bonjour"), dryRun = false)
    assertTrue(sent.body!!.contains("""{"op":"test","path":"/metadata/resourceVersion","value":"42"}"""))
  }

  @Test
  fun aYamlEditTheServerRefusesSaysWhy() = runTest {
    server.enqueue(MockResponse(body = site("41", "hello").toString()))
    server.enqueue(MockResponse(code = 422, body = """{"kind":"Status","message":"ConfigMap \"site\" is invalid: data[bad key]: Invalid value"}"""))
    server.enqueue(MockResponse(body = site("41", "hello").toString()))
    val error = runCatching { writes().apply(yaml(site("41", "hello"), "bonjour"), dryRun = true) }.exceptionOrNull() as KubeApiException
    assertEquals(422, error.code)
    assertTrue(error.message!!.contains("is invalid"))
  }
}
