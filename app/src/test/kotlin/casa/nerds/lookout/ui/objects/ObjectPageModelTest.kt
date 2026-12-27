package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.saidFailure
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.integrations.DesignedObjects
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.CrashedRun
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedRow
import casa.nerds.lookout.kube.MemoryFull
import casa.nerds.lookout.kube.NamespaceDefaults
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.PullLogins
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageSection
import casa.nerds.lookout.kube.PodEnd
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Held

class ObjectPageModelTest {
  private fun detail(key: ObjectKey, json: String) =
    ObjectDetail(
      key = key,
      headline = raw(key.kind),
      problem = null,
      links = emptyList(),
      pod = null,
      pods = emptyList(),
      replicas = null,
      events = emptyList(),
      yaml = "kind: ${key.kind}\n",
      labels = mapOf("app" to "shop"),
      annotations = mapOf("note" to "a\nb\nc\nd"),
      conditions = listOf(Condition("Ready", "True", null, null)),
      page = KindPages.secret(Json.parseToJsonElement(json).jsonObject).takeIf { key.kind == "Secret" } ?: KindPages.configMap(Json.parseToJsonElement(json).jsonObject),
    )

  @Test
  fun aKillForMemoryOffersTheLimitWhereItIsSet() {
    val now = Instant.parse("2026-12-24T12:00:00Z")
    fun edits(limits: String, owners: String = "") =
      ObjectEdits.Source("/apis/apps/v1/namespaces/shop/deployments/api", Json.parseToJsonElement("""{"metadata":{"name":"api"$owners},"spec":{"template":{"spec":{"containers":[{"name":"proxy"},{"name":"app","resources":{"limits":{$limits}}}]}}}}""").jsonObject, listOf(ObjectEdits.Kind.RESOURCES))
    fun pod(state: String, reason: String) =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"api-1","namespace":"shop"},"status":{"phase":"Running","startTime":"2026-12-24T05:00:00Z","containerStatuses":[{"name":"proxy","ready":true,"state":{"running":{}}},{"name":"app","restartCount":7,"state":{$state},"lastState":{"terminated":{"reason":"$reason","exitCode":137,"startedAt":"2026-12-24T11:10:00Z","finishedAt":"2026-12-24T11:50:00Z"}}}]}}""",
      )
    val waits = """"waiting":{"reason":"CrashLoopBackOff"}"""
    val memory = """"memory":"512Mi""""
    val page = detail(ObjectKey("Deployment", "shop", "api"), "{}").copy(problem = raw("CrashLoopBackOff"), pods = listOf(pod(waits, "OOMKilled")), edits = edits(memory))
    assertEquals("app", page.memoryToRaise(now))
    assertEquals("running between two kills", "app", page.copy(problem = null, pods = listOf(pod(""""running":{}""", "OOMKilled"))).memoryToRaise(now))
    assertNull("it failed for something else", page.copy(pods = listOf(pod(waits, "Error"))).memoryToRaise(now))
    assertNull(
      "the card tells of the new pod",
      page.copy(problem = raw("ErrImagePull"), pods = listOf(pod(""""running":{}""", "OOMKilled"), pod(""""waiting":{"reason":"ErrImagePull"}""", "Error"))).memoryToRaise(now),
    )
    val bare = page.copy(edits = edits(""""cpu":"1""""))
    assertNull("no limit to raise", bare.memoryToRaise(now))
    val given = bare.pods.map { it.copy(metadata = it.metadata.copy(annotations = mapOf(NamespaceDefaults.NOTE to "LimitRanger plugin set: memory limit for container app"))) }
    assertEquals("the namespace gave it one", "app", bare.copy(pods = given).memoryToRaise(now))
    assertNull("its operator sets it back", page.copy(edits = edits(memory, ""","ownerReferences":[{"apiVersion":"v1","kind":"Database","name":"db","uid":"u","controller":true}]""")).memoryToRaise(now))
    assertNull("the page of the pod itself", page.copy(edits = null).memoryToRaise(now))
    val slow = page.copy(problem = raw("Readiness probe failed"), pods = listOf(pod(""""running":{}""", "Error")))
    assertNull(slow.memoryToRaise(now))
    assertEquals("not ready, its memory full", "app", slow.memoryToRaise(now, MemoryFull("app", 511.0 * MI, 512.0 * MI, alone = false)))
    assertNull("the limit is not there to raise", slow.memoryToRaise(now, MemoryFull("proxy", 63.0 * MI, 64.0 * MI, alone = false)))
  }

  @Test
  fun whenItWasMadeIsLeftOutBesideARunThatBeganThen() {
    val made = txt(R.string.label_created) to raw("8 min ago · 10:48")
    fun details(vararg rows: Pair<Txt, Txt>) =
      detail(ObjectKey("AnalysisRun", "shop", "api-2", "argoproj.io"), "{}").copy(page = KindPage(rows = rows.toList()), facts = listOf(made)).model(null).sections.filterIsInstance<PageSection.Facts>().single().rows
    assertEquals(emptyList<Pair<Txt, Txt>>(), details(txt(R.string.label_started) to raw("8 min ago · 10:48")))
    assertEquals(listOf(made), details(txt(R.string.label_started) to raw("7 min ago · 10:49")))
  }

  @Test
  fun aPodNotReadyWithItsMemoryFullSaysThatFirst() {
    val probe = "Readiness probe failed: Get \"http://10.0.0.7:10428/health\": context deadline exceeded (Client.Timeout exceeded while awaiting headers)"
    val page = detail(ObjectKey("Pod", "shop", "traces-1"), "{}").copy(headline = raw("0 of 1 containers ready"), problem = raw(probe), health = PageHealth.WARN)
    val card = page.model(null, full = MemoryFull("traces", 511.0 * MI, 512.0 * MI, alone = true)).failure!!
    assertEquals("0 of 1 containers ready", card.title.en())
    assertEquals("Memory at its limit: 511Mi of 512Mi", card.body!!.en())
    assertEquals(probe, card.detail!!.en())
    assertEquals(probe, page.model(null).failure!!.body!!.en())
  }

  @Test
  fun theSchemaKeepsAButtonOnlyWhereNoPageTellsTheFields() {
    fun of(kind: String, group: String?, page: KindPage?) = detail(ObjectKey(kind, "shop", "one", group), "{}").copy(page = page, explain = ExplainKey(kind, group, "v1"))
    val plain = KindPage(plain = true)
    assertFalse("a custom kind of no known operator", of("Widget", "example.com", plain).schemaFolded)
    assertFalse("one with no field at all", of("Widget", "example.com", null).schemaFolded)
    assertTrue("a custom kind with a page of its own", of("Backup", "postgresql.cnpg.io", KindPage()).schemaFolded)
    assertTrue("one whose Overview is designed", of("Application", "argoproj.io", null).copy(designed = DesignedObjects.of("argoproj.io", "Application", Json.parseToJsonElement("""{"metadata":{"name":"one"}}""").jsonObject)).schemaFolded)
    assertTrue("a built-in kind", of("Lease", "coordination.k8s.io", plain).schemaFolded)
  }

  @Test
  fun aConfigMapListsItsKeysThenDetailsConditionsLabelsAndAnnotations() {
    val key = ObjectKey("ConfigMap", "shop", "settings")
    val page = detail(key, """{"data":{"app.conf":"a=1\nb=2"}}""").model("kind-lookout")
    assertEquals("settings", page.title)
    assertEquals("ConfigMap · shop", page.subtitle)
    assertEquals(listOf("name", "link"), page.copies.map { it.what.en() })
    assertTrue(page.copies[1].text.startsWith("lookout://"))
    assertEquals(listOf("Keys", "Details", "Conditions", "Labels", "Annotations"), page.sections.map { it.title.en() })
    val keys = page.sections[0] as PageSection.Values
    assertEquals(listOf("app.conf" to "a=1\nb=2"), keys.values.map { it.key to it.value })
    assertEquals(listOf(KeyValue("app", "shop")), (page.sections[3] as PageSection.Values).values)
    // A long annotation folds, as a long ConfigMap value or a nested Talos field does.
    assertTrue((page.sections[4] as PageSection.Values).values.single().folds)
    // A Kubernetes object has events, even none: the page keeps its Events tab.
    assertEquals(emptyList<Any>(), page.events)
    assertEquals(null, page.maskedYaml)
  }

  @Test
  fun eventsThatCouldNotBeReadSaySoRatherThanCountNone() {
    val key = ObjectKey("Pod", "shop", "web-1")
    val failure = ReadFailure(FailureKind.FORBIDDEN, raw("may not list events"), raw("forbidden"))
    val page = detail(key, "{}").copy(eventsFailure = failure).model(null)
    assertEquals(emptyList<Any>(), page.events)
    assertEquals(failure, page.eventsFailure)
    assertEquals(null, detail(key, "{}").model(null).eventsFailure)
  }

  @Test
  fun anArgoAppHasTheStandardTabsAndItsConditionsOnlyInItsOverview() {
    val json = """{"metadata":{"namespace":"argocd","name":"shop"},"status":{"sync":{"status":"Synced"},"health":{"status":"Healthy"},"conditions":[{"type":"SyncError","message":"hook failed"}]}}"""
    val designed = DesignedObjects.of("argoproj.io", "Application", Json.parseToJsonElement(json).jsonObject)
    val key = ObjectKey("Application", "argocd", "shop", "argoproj.io")
    val page = detail(key, "{}").copy(page = null, designed = designed, headline = DesignedObjects.argoHeadline((designed as DesignedObject.Application).app)).model(null)
    assertEquals("Synced · Healthy", page.headline?.en())
    assertEquals("Application · argocd", page.subtitle)
    assertTrue(page.sections.filterIsInstance<PageSection.Conditions>().single().conditions.isEmpty())
    assertEquals("kind: Application\n", page.yaml)
    assertEquals(emptyList<Any>(), page.events)
  }

  @Test
  fun aCephObjectKeepsTheStandardSections() {
    for (kind in listOf("CephCluster", "CephBlockPool")) {
      val obj = Json.parseToJsonElement("""{"metadata":{"namespace":"rook-ceph","name":"x"},"status":{"phase":"Ready"}}""").jsonObject
      val page = detail(ObjectKey(kind, "rook-ceph", "x", "ceph.rook.io"), "{}").copy(page = null, designed = DesignedObjects.of("ceph.rook.io", kind, obj)).model(null)
      assertEquals(kind, listOf("Details", "Conditions", "Labels", "Annotations"), page.sections.map { it.title.en() })
      assertEquals(kind, 1, page.sections.filterIsInstance<PageSection.Conditions>().single().conditions.size)
      assertEquals(kind, "kind: $kind\n", page.yaml)
    }
  }

  @Test
  fun aPageKeepsTheStateOfItsObject() {
    val detail = detail(ObjectKey("ConfigMap", "shop", "settings"), """{"data":{}}""")
    assertNull(detail.model(null).health)
    for (health in PageHealth.entries) assertEquals(health, detail.copy(health = health).model(null).health)
  }

  @Test
  fun aSecretKeepsEachValueHiddenUntilShown() {
    val page = detail(ObjectKey("Secret", "shop", "db"), """{"data":{"password":"aHVudGVyMg=="}}""").model(null)
    val keys = page.sections.first() as PageSection.Values
    assertEquals(listOf(KeyValue("password", "hunter2", detail = raw("7 B"), hidden = true)), keys.values)
  }

  @Test
  fun aFailedReadKeepsTheObjectShownAndNothingShownFails() {
    val offline = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("no network"))
    val since = Instant.parse("2026-12-09T14:02:00Z")
    val shown = ObjectUiState.Ready(detail(ObjectKey("ConfigMap", "shop", "web"), "{}"), since = since)
    val kept = shown.failedWith(offline) as ObjectUiState.Ready
    assertEquals(shown.detail, kept.detail)
    assertEquals(offline, kept.problem)
    assertEquals(since, kept.since)
    assertEquals(ObjectUiState.Failed(offline), ObjectUiState.Loading.failedWith(offline))
  }

  @Test
  fun aPageWhoseObjectIsGoneKeepsItsLastState() {
    val readAt = Instant.parse("2026-12-22T10:00:00Z")
    val shown = ObjectUiState.Ready(detail(ObjectKey("ConfigMap", "shop", "settings"), """{"data":{"a":"1"}}"""), problem = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("offline")), since = readAt)
    val gone = ObjectUiState.Gone(null, null, logged = false)
    val kept = shown.goneWith(gone) as ObjectUiState.Ready
    assertSame(shown.detail, kept.detail)
    assertEquals("dated by the read that showed it", readAt, kept.since)
    assertEquals(gone, kept.gone)
    assertNull("why an earlier read failed is no news any more", kept.problem)
    // A read that fails later does not bring the doubt back.
    assertSame(kept, kept.failedWith(ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("offline"))))
    assertEquals("a page that never showed it says so alone", gone, ObjectUiState.Loading.goneWith(gone))
  }

  @Test
  fun aPodThatIsGoneSaysWhyWhenTheClusterDoes() {
    val now = Instant.parse("2026-12-22T10:12:00Z")
    val seen = clockOf(now, now).en()
    val gone = ObjectUiState.Gone(null, null, logged = true)
    assertEquals("Last read at $seen, then deleted or replaced by another.", leftNotice(gone, now, now).body?.en())
    val end = PodEnd(raw("The machine was short of memory"), Instant.parse("2026-12-22T10:00:00Z"))
    assertEquals("The machine was short of memory · 12 min ago\nLast read at $seen.", leftNotice(gone.copy(end = end), now, now).body?.en())
  }

  @Test
  fun aPageWhoseObjectIsGoneLeadsToTheNewestBackupThatCoversIt() {
    fun backup(name: String) = Entry(name, target = Ref("Backup", "velero", name, "velero.io"))
    val gone = ObjectUiState.Gone(null, null, logged = false, covers = EntryList("covers", raw("Backups"), listOf(backup("today"), backup("monday"))))
    assertEquals(Link(txt(R.string.link_cover), "today", ObjectKey("Backup", "velero", "today", "velero.io")), gone.cover)
    assertNull(ObjectUiState.Gone(null, null, logged = false).cover)
  }

  @Test
  fun aPageOpenedAgainShowsWhatItHeldAndKeepsItOffline() {
    val offline = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("no network"))
    val readAt = Instant.parse("2026-12-09T14:02:00Z")
    val held = detail(ObjectKey("ConfigMap", "shop", "web"), "{}")
    val opened = ObjectUiState.Loading.openedOn(Held.Value(held, readAt.toEpochMilli())) as ObjectUiState.Ready
    assertEquals(held, opened.detail)
    assertEquals(readAt, opened.since)
    assertNull(opened.problem)
    // The read that follows fails: the held page stays, dated by its own read, and says why.
    val kept = opened.failedWith(offline) as ObjectUiState.Ready
    assertEquals(held, kept.detail)
    assertEquals(readAt, kept.since)
    assertEquals(offline, kept.problem)
  }

  @Test
  fun aPageShownOrWithNothingHeldIsNotOpenedOnAHeldOne() {
    val held = Held.Value<Any>(detail(ObjectKey("ConfigMap", "shop", "web"), "{}"), 0L)
    val shown = ObjectUiState.Ready(detail(ObjectKey("ConfigMap", "shop", "web"), "{\"data\":{}}"))
    assertSame(shown, shown.openedOn(held))
    assertEquals(ObjectUiState.Loading, ObjectUiState.Loading.openedOn(null))
    assertEquals(ObjectUiState.Loading, ObjectUiState.Loading.openedOn(Held.Value("not a page", 0L)))
  }

  @Test
  fun aSecretsPageIsNeverHeld() {
    assertFalse(ObjectKey("Secret", "shop", "db").holdable)
    assertTrue(ObjectKey("ConfigMap", "shop", "web").holdable)
    // A custom kind named Secret is no core Secret.
    assertTrue(ObjectKey("Secret", "shop", "db", "example.com").holdable)
  }

  @Test
  fun aPageOfAKindHoldingACredentialInClearIsNeverHeld() {
    val page = detail(ObjectKey("ConfigMap", "shop", "web"), "{}")
    assertTrue(page.holdable)
    // A VMUser's password, a licensed kind's key: the page keeps an unredacted YAML for its edits.
    assertFalse(page.copy(maskedYaml = "spec:\n  password: hunter2\n").holdable)
  }

  private fun pod(name: String, status: String) = KubeClient.json.decodeFromString(KubePod.serializer(), """{"metadata":{"name":"$name","namespace":"shop"},"spec":{"containers":[{"name":"web"}]},"status":{"phase":"Running","containerStatuses":[$status]}}""")

  private val crashing = """{"name":"web","restartCount":6,"state":{"waiting":{"reason":"CrashLoopBackOff"}},"lastState":{"terminated":{"exitCode":1,"reason":"Error"}}}"""

  @Test
  fun aPodThatCrashesSaysSoWithTheLastLineOfItsLog() {
    val pod = pod("web-1", crashing)
    val since = "2026-12-07T16:30:00Z"
    val detail =
      detail(ObjectKey("Pod", "shop", "web-1"), "{}")
        .copy(pod = pod, headline = raw("0 of 1 containers ready"), problem = raw("CrashLoopBackOff"), health = PageHealth.FAIL, conditions = listOf(Condition("Ready", "False", null, null, since = Instant.parse(since))), toldConditions = setOf("Ready"))
    val page = detail.model(null, "CUDA error: no kernel image")
    assertEquals("Keeps crashing", page.failure!!.title.en())
    assertEquals("CUDA error: no kernel image\n0 of 1 containers ready", page.failure.body!!.en())
    assertEquals(Instant.parse(since), page.failure.since)
    assertNull("the card says it", page.problem)
    assertEquals("before the log is read", "0 of 1 containers ready", detail.model(null).failure!!.body!!.en())
  }

  @Test
  fun anAppThatCrashesNowAndThenSaysWhyItsLastRunDid() {
    val pod = pod("web-1", """{"name":"web","ready":true,"restartCount":4,"state":{"running":{}},"lastState":{"terminated":{"exitCode":1,"reason":"Error","message":"lost the queue"}}}""")
    val again = raw("Restarted 4 times")
    val detail = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}").copy(pods = listOf(pod), headline = raw("1 of 1 ready"), problem = again, health = PageHealth.WARN, crashed = CrashedRun(pod, "web"))
    fun body(of: ObjectDetail, log: String?) = of.model(null, log).failure!!.body!!.en()
    val card = detail.model(null, "redis: connection reset").failure!!
    assertEquals("1 of 1 ready", card.title.en())
    assertEquals("Restarted 4 times\nredis: connection reset", card.body!!.en())
    assertEquals(Tone.CAUTION, card.tone)
    assertTrue(Fix.CRASH_LOG in card.fixes)
    assertEquals("without a line, what it wrote as it ended", "Restarted 4 times\nlost the queue", body(detail, null))
    val stopped = detail.copy(kubeletStops = mapOf("web-1" to raw("Stopped by its liveness probe")))
    assertEquals("Restarted 4 times\nStopped by its liveness probe", body(stopped, "GET /healthz 200"))
    assertEquals("the probe of another container", "Restarted 4 times\nGET /healthz 200", body(stopped.copy(crashed = CrashedRun(pod, "proxy")), "GET /healthz 200"))
    val long = "Traceback: ".padEnd(200, 'x')
    assertEquals(long, detail.model(null, long).failure!!.detail!!.en())
  }

  @Test
  fun whatIsWrongIsReadInTheBlockOfARolloutPastItsDeadline() {
    val refused = "FailedCreate: admission webhook \"guard.lookout.dev\" denied the request: no memory limit"
    val rollout = Rollout(RolloutPhase.FAILED, raw(""), 0, 1, failure = saidFailure(raw("No progress"), raw("ProgressDeadlineExceeded\n$refused"), body = raw(refused)))
    val detail = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}")
    assertEquals(refused, detail.copy(rollout = rollout).saidWrong)
    assertEquals("a pod that fails says it first", "CrashLoopBackOff", detail.copy(rollout = rollout, problem = raw("CrashLoopBackOff")).saidWrong)
    assertNull(detail.saidWrong)
  }

  @Test
  fun aPodThatCameBackSaysSoInAmberUnderTheStateItHasNow() {
    val pod = pod("web-1", """{"name":"web","ready":true,"state":{"running":{}}}""")
    val back = raw("Was not ready until 4 min ago\nReadiness probe failed: connection refused")
    val card = detail(ObjectKey("Pod", "shop", "web-1"), "{}").copy(pod = pod, headline = raw("1 of 1 containers ready"), found = back, health = PageHealth.WARN).model(null).failure!!
    assertEquals("1 of 1 containers ready", card.title.en())
    assertEquals(back, card.body)
    assertEquals(Tone.CAUTION, card.tone)
  }

  @Test
  fun aPodItsProbeStoppedSaysSoRatherThanTheLastLineOfItsLog() {
    val pod = pod("web-1", crashing)
    val detail = detail(ObjectKey("Pod", "shop", "web-1"), "{}").copy(pod = pod, headline = raw("0 of 1 containers ready"), problem = raw("CrashLoopBackOff"), health = PageHealth.FAIL)
    val stopped = detail.copy(kubeletStops = mapOf("web-1" to raw("Stopped by its liveness probe")))
    assertEquals("Stopped by its liveness probe\n0 of 1 containers ready", stopped.model(null, "GET /healthz 200").failure!!.body!!.en())
    assertEquals("of another pod", "GET /healthz 200\n0 of 1 containers ready", stopped.copy(kubeletStops = mapOf("web-2" to raw("x"))).model(null, "GET /healthz 200").failure!!.body!!.en())
  }

  @Test
  fun aWorkloadKeepsHowManyAreReadyAndSaysWhatItsPodDoes() {
    val image = """{"name":"web","restartCount":0,"state":{"waiting":{"reason":"ImagePullBackOff","message":"manifest unknown"}}}"""
    val detail = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}").copy(pods = listOf(pod("web-1", image)), headline = raw("0 of 1 ready"), problem = raw("ImagePullBackOff"), health = PageHealth.FAIL)
    val card = detail.model(null, "a line of a run before").failure!!
    assertEquals("0 of 1 ready", card.title.en())
    assertEquals("Cannot pull its image\nmanifest unknown", card.body!!.en())
  }

  @Test
  fun anImagePutInWordsKeepsTheWholeMessageUnderTheDetails() {
    val message = "Back-off pulling image \"ghcr.io/acme/api:v3\": ErrImagePull: rpc error: code = NotFound desc = failed to pull and unpack image \"ghcr.io/acme/api:v3\": ghcr.io/acme/api:v3: not found"
    val image = """{"name":"web","restartCount":0,"state":{"waiting":{"reason":"ImagePullBackOff","message":"${message.replace("\"", "\\\"")}"}}}"""
    val detail = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}").copy(pods = listOf(pod("web-1", image)), headline = raw("0 of 1 ready"), problem = raw("ImagePullBackOff"), health = PageHealth.FAIL)
    val card = detail.model(null, null).failure!!
    assertEquals("Cannot pull its image\nghcr.io/acme/api:v3 is not in its registry", card.body!!.en())
    assertEquals(message, card.detail!!.en())
  }

  @Test
  fun aPullThatIsRefusedSaysWhichLoginIsMissing() {
    val message = "failed to pull and unpack image \\\"ghcr.io/acme/api:v3\\\": failed to authorize: failed to fetch anonymous token: 403 Forbidden"
    val image = """{"name":"web","restartCount":0,"state":{"waiting":{"reason":"ImagePullBackOff","message":"$message"}}}"""
    val detail = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}").copy(pods = listOf(pod("web-1", image)), headline = raw("0 of 1 ready"), problem = raw("ImagePullBackOff"), health = PageHealth.FAIL)
    fun said(logins: PullLogins?) = detail.model(null, logins = logins).failure!!.body!!.en()
    assertEquals("until its pull secrets are read", "Cannot pull its image\nThe registry of ghcr.io/acme/api:v3 refuses the pull: its credentials are missing, wrong or without the right", said(null))
    assertEquals("Cannot pull its image\nThe registry of ghcr.io/acme/api:v3 refuses the pull: the pod names no pull secret", said(PullLogins("ghcr.io/acme/api:v3", emptyList())))
  }

  @Test
  fun aWorkloadIsDownSinceItsPodsAreNotSinceItsRolloutWasLate() {
    val down = Instant.parse("2026-12-07T16:30:00Z")
    val late = down.plusSeconds(600)
    val detail =
      detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}")
        .copy(
          headline = raw("0 of 1 ready"),
          problem = raw("CrashLoopBackOff"),
          health = PageHealth.FAIL,
          rollout = Rollout(RolloutPhase.FAILED, raw(""), 0, 1),
          conditions = listOf(Condition("Available", "False", "MinimumReplicasUnavailable", null, since = down), Condition("Progressing", "False", "ProgressDeadlineExceeded", null, since = late)),
          toldConditions = setOf("Available", "Progressing"),
        )
    assertEquals(down, detail.model(null).failure!!.since)
    assertEquals("a pod that crashes", down, detail.copy(pods = listOf(pod("web-1", crashing))).model(null).failure!!.since)
    val serving = detail.copy(headline = raw("1 of 1 ready"), problem = null, conditions = detail.conditions.drop(1)).model(null).failure!!
    assertEquals("Rollout failed", serving.title.en())
    assertEquals("a rollout that failed dates from its deadline", late, serving.since)
  }

  @Test
  fun aCronJobIsTitledByItsFailedRunNotByTheNextOne() {
    val card = detail(ObjectKey("CronJob", "shop", "backup", "batch"), "{}").copy(headline = raw("Next run in 13 h"), problem = raw("The last run failed"), health = PageHealth.FAIL).model(null).failure!!
    assertEquals("The last run failed", card.title.en())
    assertEquals("Next run in 13 h", card.body!!.en())
  }

  @Test
  fun aCronJobSaysWhyItsLastRunFailedWhileItsPodIsThere() {
    val ended = pod("backup-1-x", """{"name":"web","state":{"terminated":{"exitCode":1,"reason":"Error"}}}""")
    val d = detail(ObjectKey("CronJob", "shop", "backup", "batch"), "{}").copy(headline = raw("Next run in 13 h"), problem = raw("The last run failed"), health = PageHealth.FAIL, blamed = ended)
    assertSame(ended, d.failingPod)
    val card = d.model(null, "Fatal: the repository is locked").failure!!
    assertEquals("The last run failed", card.title.en())
    assertEquals("Crashed · Next run in 13 h\nFatal: the repository is locked", card.body!!.en())
    assertEquals("Crashed · Next run in 13 h", d.model(null).failure!!.body!!.en())
  }

  @Test
  fun aCronJobWhoseFailedRunLeftNoPodIsToldByItsJob() {
    val d = detail(ObjectKey("CronJob", "shop", "backup", "batch"), "{}").copy(headline = raw("Next run in 13 h"), problem = raw("The last run failed"), health = PageHealth.FAIL)
    val limit = d.copy(runFailure = txt(R.string.job_past_limit, "10 min")).model(null).failure!!
    assertEquals("Next run in 13 h\nStopped at its time limit, 10 min", limit.body!!.en())
    assertNull("Lookout's own words are no words of the cluster", limit.detail)
    // The run that failed is an old story once the page tells another trouble.
    assertEquals("Next run in 13 h", d.copy(problem = raw("No run for 3 d"), health = PageHealth.WARN, runFailure = raw("x")).model(null).failure!!.body!!.en())
  }

  @Test
  fun aCardIsNeverTitledByAStateThatIsFine() {
    fun rollout(phase: RolloutPhase) = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}").copy(headline = raw("3 of 3 ready"), rollout = Rollout(phase, raw(""), 1, 3))
    val failed = rollout(RolloutPhase.FAILED).copy(health = PageHealth.FAIL).model(null).failure!!
    assertEquals("Rollout failed" to "3 of 3 ready", failed.title.en() to failed.body!!.en())
    assertEquals("Paused", rollout(RolloutPhase.PAUSED).copy(health = PageHealth.WARN).model(null).failure!!.title.en())
    val claim = detail(ObjectKey("PersistentVolumeClaim", "shop", "data"), "{}").copy(headline = raw("Bound"), problem = raw("Volume 88 % full"), health = PageHealth.WARN).model(null).failure!!
    assertEquals("Volume 88 % full" to "Bound", claim.title.en() to claim.body!!.en())
  }

  private fun row(kind: String, name: String, health: RowHealth, message: String? = null) =
    ManagedRow("", kind, "databases", name, health, message = message?.let(::raw), tags = if (health <= RowHealth.WARN) setOf(ManagedFilter.LOOK) else emptySet())

  @Test
  fun aFineStateNamesTheWorstOfWhatItsObjectOwns() {
    val database = detail(ObjectKey("Cluster", "databases", "pg-main", "postgresql.cnpg.io"), "{}").copy(headline = raw("Healthy"))
    fun page(vararg rows: ManagedRow) = database.model(null, owned = Managed(Managed.sorted(rows.toList()), raw("Lookout")))
    val full = row("PersistentVolumeClaim", "pg-main-1", RowHealth.FAIL, "96 % full")
    val one = page(row("Pod", "pg-main-1", RowHealth.OK), full)
    assertEquals("Healthy", one.headline!!.en())
    assertNull("its own state is fine", one.failure)
    assertEquals(PageHealth.FAIL to "pg-main-1: 96 % full", one.part?.let { it.health to it.said.en() })
    val several = page(full, row("PersistentVolumeClaim", "pg-main-2", RowHealth.WARN, "88 % full"), row("Pod", "pg-main-3", RowHealth.WARN, "Pending"))
    assertEquals("pg-main-1: 96 % full · 2 more need a look", several.part?.said?.en())
    assertEquals(PageHealth.WARN, page(row("Pod", "pg-main-3", RowHealth.WARN, "Pending")).part?.health)
    assertNull(page(row("Pod", "pg-main-1", RowHealth.OK), row("Pod", "pg-main-2", RowHealth.PENDING, "Creating")).part)
    assertNull("not read yet", database.model(null).part)
    assertNull("the state says it", database.copy(headline = raw("Degraded"), problem = raw("2 of 3 instances ready"), health = PageHealth.WARN).model(null, owned = Managed(listOf(full), raw("Lookout"))).part)
  }

  @Test
  fun anActiveNamespaceNamesItsFailingPodsAndFullQuotas() {
    val namespace = detail(ObjectKey("Namespace", null, "media"), "{}").copy(headline = raw("Active"))
    val quotas = listOf(QuotaUse("media", "limits.memory", "13824Mi", "14Gi", 0.96f), QuotaUse("media", "pods", "8", "20", 0.4f))
    val both = namespace.copy(failing = listOf(pod("web-1", crashing), pod("web-2", crashing)), quotas = quotas).model(null)
    assertEquals("Active", both.headline!!.en())
    assertEquals(PageHealth.FAIL to "2 pods fail · nearly at the quota: limits.memory", both.part?.let { it.health to it.said.en() })
    assertEquals("1 pod fails", namespace.copy(failing = listOf(pod("web-1", crashing))).model(null).part?.said?.en())
    assertEquals("nearly at the quota: limits.memory", namespace.copy(quotas = quotas).model(null).part?.said?.en())
    assertNull(namespace.copy(quotas = quotas.drop(1)).model(null).part)
    assertNull("being deleted, its card says so", namespace.copy(quotas = quotas, health = PageHealth.WARN).model(null).part)
    val quota = detail(ObjectKey("ResourceQuota", "media", "compute"), "{}").copy(quotas = quotas)
    assertNull("the first row of a quota's own page says it", quota.model(null).part)
  }

  @Test
  fun whatAnObjectUnderWayWaitsForStaysALine() {
    val page = detail(ObjectKey("Deployment", "shop", "web", "apps"), "{}").copy(headline = raw("0 of 1 ready"), problem = raw("waits for a node"), health = PageHealth.PENDING).model(null)
    assertNull(page.failure)
    assertEquals("0 of 1 ready", page.headline!!.en())
    assertEquals("waits for a node", page.problem!!.en())
  }

  @Test
  fun aPodThatWaitsForItsVolumeSaysWhereItIs() {
    val attach = "Multi-Attach error for volume \"pvc-1\" Volume is already exclusively attached to one node and can't be attached to another"
    val waits = detail(ObjectKey("Pod", "shop", "db-0"), "{}").copy(headline = raw("0 of 1 containers ready"), problem = raw(attach), found = raw("Attached to n1"))
    assertEquals("Attached to n1", waits.copy(health = PageHealth.WARN).model(null).failure!!.body!!.en())
    // While it is under way both are lines, whole.
    assertEquals("$attach\nAttached to n1", waits.copy(health = PageHealth.PENDING).model(null).problem!!.en())
  }

  @Test
  fun aDegradedArgoAppKeepsItsHeadlineOverItsCauses() {
    val json = """{"metadata":{"namespace":"argocd","name":"shop"},"status":{"health":{"status":"Degraded"}}}"""
    val designed = DesignedObjects.of("argoproj.io", "Application", Json.parseToJsonElement(json).jsonObject)
    val page = detail(ObjectKey("Application", "argocd", "shop", "argoproj.io"), "{}").copy(designed = designed, headline = raw("Degraded"), health = PageHealth.FAIL).model(null)
    assertNull(page.failure)
    assertEquals("Degraded", page.headline!!.en())
  }

  private companion object {
    const val MI = 1024 * 1024
  }
}
