package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IntegrationWritesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val now = Instant.parse("2026-12-05T12:00:00.123456789Z")

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())

  @Test
  fun argoRefreshSetsTheAnnotationTheControllerWatches() {
    assertEquals("""{"metadata":{"annotations":{"argocd.argoproj.io/refresh":"normal"}}}""", ArgoWrites.refresh(hard = false))
    assertEquals("""{"metadata":{"annotations":{"argocd.argoproj.io/refresh":"hard"}}}""", ArgoWrites.refresh(hard = true))
  }

  @Test
  fun aPlainArgoSyncAsksForTheTargetRevision() {
    val body = ArgoWrites.sync(ArgoWrites.Sync("argo-system", "media", "main"), json("""{"metadata":{"resourceVersion":"812"}}"""))
    assertEquals("""{"metadata":{"resourceVersion":"812"},"operation":{"initiatedBy":{"username":"lookout"},"sync":{"revision":"main","syncStrategy":{"hook":{}}}}}""", body)
  }

  @Test
  fun anArgoSyncWithEveryOptionKeepsTheAppsOwnOptions() {
    val action = ArgoWrites.Sync("argo-system", "media", null, appOptions = listOf("CreateNamespace=true"), prune = true, preview = true, outOfSyncOnly = true, force = true)
    assertEquals(
      """{"operation":{"initiatedBy":{"username":"lookout"},"sync":{"prune":true,"dryRun":true,"syncStrategy":{"hook":{"force":true}},"syncOptions":["CreateNamespace=true","ApplyOutOfSyncOnly=true"]}}}""",
      ArgoWrites.sync(action, json("{}")),
    )
  }

  @Test
  fun argoSyncIsRefusedWhileAnOperationRuns() {
    val error = runCatching { ArgoWrites.sync(ArgoWrites.Sync("a", "b", "main"), json("""{"operation":{"sync":{}}}""")) }.exceptionOrNull()
    assertEquals("Another operation is already in progress on this application", error?.en())
  }

  @Test
  fun argoTerminateMarksTheRunningOperation() {
    val running = json("""{"metadata":{"resourceVersion":"9"},"operation":{"sync":{}},"status":{"operationState":{"phase":"Running"}}}""")
    assertEquals("""{"metadata":{"resourceVersion":"9"},"status":{"operationState":{"phase":"Terminating"}}}""", ArgoWrites.terminate(running))
    val error = runCatching { ArgoWrites.terminate(json("""{"status":{"operationState":{"phase":"Succeeded"}}}""")) }.exceptionOrNull()
    assertEquals("No operation is in progress on this application", error?.en())
  }

  private val rolledOut =
    """{"metadata":{"resourceVersion":"77"},"spec":{"syncPolicy":{"syncOptions":["CreateNamespace=true"]}},"status":{"history":[
    {"id":7,"revision":"aaaaaaa","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main","helm":{"valueFiles":["prod.yaml"]}}},
    {"id":8,"revision":"bbbbbbb","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"}}]}}"""

  @Test
  fun anArgoRollbackSyncsToTheRevisionAndSourceOfTheHistoryEntry() {
    assertEquals(
      """{"metadata":{"resourceVersion":"77"},"operation":{"initiatedBy":{"username":"lookout"},"sync":{"revision":"aaaaaaa",""" +
        """"source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main","helm":{"valueFiles":["prod.yaml"]}},""" +
        """"syncStrategy":{"apply":{}},"syncOptions":["CreateNamespace=true"]}}}""",
      ArgoWrites.rollback(ArgoWrites.Rollback("argocd", "shop", 7, "aaaaaaa"), json(rolledOut)),
    )
  }

  @Test
  fun anArgoRollbackCarriesPruneAndDryRun() {
    val body = ArgoWrites.rollback(ArgoWrites.Rollback("argocd", "shop", 8, "bbbbbbb", prune = true, preview = true), json(rolledOut))
    assertTrue(body, """"revision":"bbbbbbb"""" in body && """"prune":true,"dryRun":true,"syncStrategy":{"apply":{}}""" in body)
  }

  @Test
  fun anArgoRollbackOfSeveralSourcesSendsEachWithItsRevision() {
    val current =
      json(
        """{"status":{"history":[{"id":3,"revisions":["1.4.1","fedcba9"],"sources":[
        {"repoURL":"https://charts.example.com","chart":"metrics","targetRevision":"1.4.1"},{"repoURL":"https://git.example.com/values.git","targetRevision":"main","ref":"values"}]}]}}"""
      )
    assertEquals(
      """{"operation":{"initiatedBy":{"username":"lookout"},"sync":{"revisions":["1.4.1","fedcba9"],"sources":[""" +
        """{"repoURL":"https://charts.example.com","chart":"metrics","targetRevision":"1.4.1"},{"repoURL":"https://git.example.com/values.git","targetRevision":"main","ref":"values"}],""" +
        """"syncStrategy":{"apply":{}}}}}""",
      ArgoWrites.rollback(ArgoWrites.Rollback("argocd", "stack", 3, "1.4.1 fedcba9"), current),
    )
  }

  @Test
  fun autoSyncTurnedOffKeepsItsSettings() {
    // Without `enabled` the block moves to an annotation, and comes back from it.
    val on = json("""{"metadata":{"resourceVersion":"5"},"spec":{"syncPolicy":{"automated":{"prune":true,"selfHeal":true},"syncOptions":["CreateNamespace=true"]}}}""")
    val kept = "{\\\"prune\\\":true,\\\"selfHeal\\\":true}"
    assertEquals("""{"metadata":{"resourceVersion":"5","annotations":{"lookout.nerds.casa/auto-sync":"$kept"}},"spec":{"syncPolicy":{"automated":null}}}""", ArgoWrites.autoSync(on = false, on, inPlace = false))
    val off = json("""{"metadata":{"resourceVersion":"6","annotations":{"lookout.nerds.casa/auto-sync":"$kept"}},"spec":{"syncPolicy":{"syncOptions":["CreateNamespace=true"]}}}""")
    assertEquals("""{"metadata":{"resourceVersion":"6","annotations":{"lookout.nerds.casa/auto-sync":null}},"spec":{"syncPolicy":{"automated":{"prune":true,"selfHeal":true}}}}""", ArgoWrites.autoSync(on = true, off, inPlace = false))
    // An Argo CD that knows `enabled` keeps the block where it is.
    fun known(enabled: Boolean) = json("""{"spec":{"syncPolicy":{"automated":{"enabled":$enabled,"prune":true}}}}""")
    assertEquals("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""", ArgoWrites.autoSync(on = false, known(true), inPlace = true))
    assertEquals("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":true}}}}""", ArgoWrites.autoSync(on = true, known(false), inPlace = true))
    fun refusal(turnOn: Boolean, current: JsonObject) = runCatching { ArgoWrites.autoSync(turnOn, current, inPlace = false) }.exceptionOrNull()?.en()
    assertEquals("Auto-sync is off already", refusal(false, off))
    assertEquals("Auto-sync is on already", refusal(true, on))
    assertEquals("The auto-sync settings this application had are not kept anywhere: set them in its YAML", refusal(true, json("""{"spec":{}}""")))
    assertEquals("Another operation is already in progress on this application", refusal(false, json("""{"spec":{"syncPolicy":{"automated":{}}},"operation":{"sync":{}}}""")))
    // Settings kept earlier go once the block says its own.
    val both = json("""{"metadata":{"annotations":{"lookout.nerds.casa/auto-sync":"{}"}},"spec":{"syncPolicy":{"automated":{"prune":true}}}}""")
    assertEquals("""{"metadata":{"annotations":{"lookout.nerds.casa/auto-sync":null}},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""", ArgoWrites.autoSync(on = false, both, inPlace = true))
  }

  @Test
  fun whenAutoSyncWentOffIsWrittenDown() {
    val on = json("""{"spec":{"syncPolicy":{"automated":{"enabled":true}}}}""")
    val at = "2026-12-24T21:00:00Z"
    val noted = """"annotations":{"lookout.nerds.casa/auto-sync-off-at":"""
    assertEquals("""{"metadata":{$noted"$at"}},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""", ArgoWrites.autoSync(on = false, on, inPlace = true, at = at))
    val off = json("""{"metadata":{$noted"$at"}},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""")
    assertEquals("""{"metadata":{${noted}null}},"spec":{"syncPolicy":{"automated":{"enabled":true}}}}""", ArgoWrites.autoSync(on = true, off, inPlace = true, at = "2026-12-24T22:00:00Z"))
    // Turned on again elsewhere, which leaves the time of before: it goes when no new one is written.
    val left = json("""{"metadata":{$noted"2026-12-01T09:00:00Z"}},"spec":{"syncPolicy":{"automated":{"enabled":true}}}}""")
    assertEquals("""{"metadata":{${noted}null}},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""", ArgoWrites.autoSync(on = false, left, inPlace = true))
    assertEquals(at, ArgoWrites.AutoSync("argocd", "shop", on = false).askedAt(Instant.parse("2026-12-24T21:00:00.512Z")).at)
  }

  @Test
  fun autoSyncStaysInItsBlockWhereTheClusterKnowsEnabled() = runTest {
    val app = """{"metadata":{"name":"shop"%s},"spec":{"syncPolicy":{"automated":{"prune":true%s}}}}"""
    val ofSet = ""","ownerReferences":[{"kind":"ApplicationSet","name":"shops"}]"""
    suspend fun turnOff(owners: String, enabled: String): Sent {
      server.enqueue(MockResponse(body = app.format(owners, "")))
      server.enqueue(MockResponse(body = app.format(owners, enabled)))
      server.enqueue(MockResponse(body = "{}"))
      return writes().apply(ArgoWrites.AutoSync("argocd", "shop", on = false, at = "2026-12-24T21:00:00Z"), dryRun = false)
    }
    val known = turnOff("", ""","enabled":false""")
    assertEquals("""{"metadata":{"annotations":{"lookout.nerds.casa/auto-sync-off-at":"2026-12-24T21:00:00Z"}},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""", known.body)
    assertNull(known.caution)
    server.takeRequest()
    assertTrue("the question changes nothing", "dryRun=All" in server.takeRequest().target)
    val made = turnOff(ofSet, ""","enabled":false""")
    assertEquals("ApplicationSet shops made this application, and may undo the change at once.", made.caution?.en())
    assertEquals("the set owns the annotations", """{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}""", made.body)
    assertTrue("""{"prune":true}""" in json(turnOff("", "").body.orEmpty()).text("metadata", "annotations", "lookout.nerds.casa/auto-sync").orEmpty())
    // The set owns the annotations: what would be kept there is lost at once.
    val refused = runCatching { turnOff(ofSet, "") }.exceptionOrNull()?.en()
    assertEquals("ApplicationSet shops made this application and would undo the change: turn auto-sync off in the set.", refused)
  }

  @Test
  fun autoSyncIsOfferedWhereTheAppHasSettingsForIt() {
    fun offered(app: String) = IntegrationModules.actions("argoproj.io", "Application", json(app), "/p").filterIsInstance<ArgoWrites.AutoSync>().map { it.on }
    val named = """"namespace":"argocd","name":"shop""""
    assertEquals(listOf(false), offered("""{"metadata":{$named},"spec":{"syncPolicy":{"automated":{}}}}"""))
    assertEquals(listOf(true), offered("""{"metadata":{$named},"spec":{"syncPolicy":{"automated":{"enabled":false}}}}"""))
    assertEquals(listOf(true), offered("""{"metadata":{$named,"annotations":{"lookout.nerds.casa/auto-sync":"{}"}},"spec":{}}"""))
    assertEquals(emptyList<Boolean>(), offered("""{"metadata":{$named},"spec":{}}"""))
  }

  @Test
  fun anArgoRollbackIsRefusedAsTheServerRefusesIt() {
    fun refusal(current: String, id: Long = 7) = runCatching { ArgoWrites.rollback(ArgoWrites.Rollback("argocd", "shop", id, "aaaaaaa"), json(current)) }.exceptionOrNull()?.en()
    assertEquals("Rollback cannot be initiated when auto-sync is enabled", refusal("""{"spec":{"syncPolicy":{"automated":{}}},"status":{"history":[{"id":7,"revision":"a","source":{"repoURL":"r"}}]}}"""))
    assertEquals("Rollback cannot be initiated when auto-sync is enabled", refusal("""{"spec":{"syncPolicy":{"automated":{"enabled":true}}},"status":{"history":[{"id":7,"revision":"a","source":{"repoURL":"r"}}]}}"""))
    assertEquals("Another operation is already in progress on this application", refusal("""{"operation":{"sync":{}},"status":{"history":[{"id":7,"revision":"a","source":{"repoURL":"r"}}]}}"""))
    assertEquals("This application has no deployment with id 12", refusal(rolledOut, id = 12))
    assertEquals("This deployment kept no source: sync to its revision instead", refusal("""{"status":{"history":[{"id":7,"revision":"a"}]}}"""))
  }

  @Test
  fun anArgoRollbackGoesThroughWhenArgoCd3TurnedAutoSyncOff() {
    val off = """{"spec":{"syncPolicy":{"automated":{"enabled":false,"selfHeal":true}}},"status":{"history":[{"id":7,"revision":"a","source":{"repoURL":"r"}}]}}"""
    assertTrue(ArgoWrites.rollback(ArgoWrites.Rollback("argocd", "shop", 7, "a"), json(off)).contains(""""revision":"a""""))
  }

  @Test
  fun fluxReconcileResetAndForceCarryTheSameTime() {
    assertEquals("""{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-05T12:00:00.123456789Z"}}}""", FluxWrites.reconcile(now))
    assertEquals(
      """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-05T12:00:00.123456789Z","reconcile.fluxcd.io/forceAt":"2026-12-05T12:00:00.123456789Z"}}}""",
      FluxWrites.reconcile(now, force = true),
    )
    assertEquals(
      """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-05T12:00:00.123456789Z","reconcile.fluxcd.io/resetAt":"2026-12-05T12:00:00.123456789Z"}}}""",
      FluxWrites.reconcile(now, reset = true),
    )
    assertEquals("""{"spec":{"suspend":true}}""", FluxWrites.suspended())
    assertEquals("""{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-05T12:00:00.123456789Z"}},"spec":{"suspend":false}}""", FluxWrites.resumed(now))
  }

  @Test
  fun renewAddsAnIssuingConditionAndKeepsTheOthers() {
    val cert =
      json(
        """{"metadata":{"resourceVersion":"41","generation":3},"status":{"conditions":[
        {"type":"Ready","status":"True","reason":"Ready"},{"type":"Issuing","status":"False","reason":"Failed","lastTransitionTime":"2026-12-01T00:00:00Z"}]}}"""
      )
    assertEquals(
      """{"metadata":{"resourceVersion":"41"},"status":{"conditions":[{"type":"Ready","status":"True","reason":"Ready"},""" +
        """{"type":"Issuing","status":"True","reason":"ManuallyTriggered","message":"Certificate re-issuance manually triggered","lastTransitionTime":"2026-12-05T12:00:00Z","observedGeneration":3}]}}""",
      CertManagerWrites.renew(cert, now),
    )
  }

  @Test
  fun renewKeepsTheTimeOfAnIssuanceAlreadyUnderWay() {
    val cert = json("""{"status":{"conditions":[{"type":"Issuing","status":"True","lastTransitionTime":"2026-12-05T11:59:00Z"}]}}""")
    assertTrue(CertManagerWrites.renew(cert, now).contains(""""lastTransitionTime":"2026-12-05T11:59:00Z""""))
  }

  @Test
  fun databaseRestartAndPromote() {
    assertEquals("""{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"2026-12-05T12:00:00Z"}}}""", CloudNativePgWrites.restart(now))
    fun cluster(rest: String = "", fence: String = "") =
      json("""{"metadata":{"resourceVersion":"77"$fence},"status":{"currentPrimary":"pg-app-1","targetPrimary":"pg-app-1","instanceNames":["pg-app-1","pg-app-2","pg-app-3"],"instancesStatus":{"healthy":["pg-app-1","pg-app-2"],"replicating":["pg-app-3"]}$rest}}""")
    assertEquals(
      """{"metadata":{"resourceVersion":"77"},"status":{"targetPrimary":"pg-app-2","targetPrimaryTimestamp":"2026-12-05T12:00:00.123456Z","phase":"Switchover in progress","phaseReason":"Switching over to pg-app-2"}}""",
      CloudNativePgWrites.promote(cluster(), "pg-app-2", now),
    )
    assertEquals("pg-app-1 is already the primary", runCatching { CloudNativePgWrites.promote(cluster(), "pg-app-1", now) }.exceptionOrNull()?.en())
    val moving = json("""{"status":{"currentPrimary":"pg-app-1","targetPrimary":"pg-app-2"}}""")
    assertEquals("The primary is already changing; wait for it to settle", runCatching { CloudNativePgWrites.promote(moving, "pg-app-3", now) }.exceptionOrNull()?.en())
    // The primary is stopped at once: one that cannot take over leaves the cluster without any.
    fun refused(cluster: JsonObject, instance: String) = assertEquals("$instance is not ready to take over", runCatching { CloudNativePgWrites.promote(cluster, instance, now) }.exceptionOrNull()?.en())
    refused(cluster(), "pg-app-3")
    refused(cluster(fence = ""","annotations":{"cnpg.io/fencedInstances":"[\"pg-app-2\"]"}"""), "pg-app-2")
    refused(cluster(rest = ""","divergedInstances":{"pg-app-2":{"timeLineID":1,"primaryTimeLineID":2}}"""), "pg-app-2")
  }

  /** The operator puts a replica that diverged out of the cluster by the same annotation. */
  @Test
  fun theFenceOfTheOperatorIsNotLifted() {
    val path = "/apis/postgresql.cnpg.io/v1/namespaces/media/clusters/pg"
    fun cluster(fence: String) =
      json(
        """{"metadata":{"namespace":"media","name":"pg","resourceVersion":"77","annotations":{"cnpg.io/fencedInstances":"$fence"}},"status":{"currentPrimary":"pg-1","targetPrimary":"pg-1",
          "instanceNames":["pg-1","pg-2","pg-3"],"instancesStatus":{"healthy":["pg-1"],"replicating":["pg-2","pg-3"]},"divergedInstances":{"pg-3":{"parked":true}}}}"""
      )
    val restart = CloudNativePgWrites.Restart(path, "media", "pg")
    assertEquals(listOf(restart), IntegrationModules.actions("postgresql.cnpg.io", "Cluster", cluster("""[\"pg-3\"]"""), path))
    val both = cluster("""[\"pg-2\",\"pg-3\"]""")
    assertEquals(listOf(restart, CloudNativePgWrites.LiftFence(path, "media", "pg", listOf("pg-2"))), IntegrationModules.actions("postgresql.cnpg.io", "Cluster", both, path))
    assertEquals("""{"metadata":{"resourceVersion":"77","annotations":{"cnpg.io/fencedInstances":"[\"pg-3\"]"}}}""", CloudNativePgWrites.liftFence(both, listOf("pg-2")))
  }

  @Test
  fun aFenceIsLiftedWhileItIsTheOneShown() {
    val path = "/apis/postgresql.cnpg.io/v1/namespaces/media/clusters/pg"
    fun cluster(fence: String) =
      json(
        """{"metadata":{"namespace":"media","name":"pg","resourceVersion":"77"$fence},"status":{"currentPrimary":"pg-1","targetPrimary":"pg-1",
          "instanceNames":["pg-1","pg-2","pg-3"],"instancesStatus":{"healthy":["pg-1"],"failed":["pg-2","pg-3"]}}}"""
      )
    val fenced = cluster(""","annotations":{"cnpg.io/fencedInstances":"[\"pg-2\"]"}""")
    val lift = CloudNativePgWrites.LiftFence(path, "media", "pg", listOf("pg-2"))
    assertEquals(listOf(CloudNativePgWrites.Restart(path, "media", "pg"), lift), IntegrationModules.actions("postgresql.cnpg.io", "Cluster", fenced, path))
    assertEquals(listOf(CloudNativePgWrites.Restart(path, "media", "pg")), IntegrationModules.actions("postgresql.cnpg.io", "Cluster", cluster(""), path))
    assertEquals("""{"metadata":{"resourceVersion":"77","annotations":{"cnpg.io/fencedInstances":null}}}""", CloudNativePgWrites.liftFence(fenced, lift.fenced))
    val more = cluster(""","annotations":{"cnpg.io/fencedInstances":"[\"pg-2\",\"pg-3\"]"}""")
    for (now in listOf(more, cluster(""))) {
      assertEquals("The fenced instances changed; open the page again", runCatching { CloudNativePgWrites.liftFence(now, lift.fenced) }.exceptionOrNull()?.en())
    }
  }

  @Test
  fun crossplaneIsPausedByAnAnnotationAndResumedWithoutIt() {
    assertEquals("""{"metadata":{"annotations":{"crossplane.io/paused":"true"}}}""", CrossplaneWrites.pause(true))
    assertEquals("""{"metadata":{"annotations":{"crossplane.io/paused":null}}}""", CrossplaneWrites.pause(false))
    val path = "/apis/platform.example.com/v1/namespaces/web/websites/shop"
    assertEquals(
      listOf(CrossplaneWrites.Pause(path, "web", "shop", pause = true)),
      IntegrationModules.actions("platform.example.com", "Website", json("""{"metadata":{"namespace":"web","name":"shop"},"spec":{"crossplane":{}}}"""), path),
    )
    val bucket = """{"metadata":{"name":"media","annotations":{"crossplane.io/paused":"true"}},"spec":{"forProvider":{},"providerConfigRef":{"name":"aws"}}}"""
    assertEquals("one of the whole cluster", listOf(CrossplaneWrites.Pause(path, "", "media", pause = false)), IntegrationModules.actions("s3.aws.upbound.io", "Bucket", json(bucket), path))
    val leaving = json(bucket.replace("\"name\":\"media\",", "\"name\":\"media\",\"deletionTimestamp\":\"2026-12-25T01:00:00Z\","))
    val resume = IntegrationModules.actions("s3.aws.upbound.io", "Bucket", leaving, path).single()
    assertEquals(CrossplaneWrites.Pause(path, "", "media", pause = false, leaving = true), resume)
    assertTrue(resume.destructive)
  }

  @Test
  fun actionsFollowTheStateOfTheObject() {
    val path = "/apis/x/v1/namespaces/media/things/a"
    fun meta(extra: String = "") = """"metadata":{"namespace":"media","name":"a"$extra}"""
    assertEquals(
      listOf(FluxWrites.Reconcile(path, "media", "a", FluxWrites.Of.RELEASE), FluxWrites.Suspend(path, "media", "a", FluxWrites.Of.RELEASE, suspend = true)),
      IntegrationModules.actions("helm.toolkit.fluxcd.io", "HelmRelease", json("""{${meta()},"spec":{}}"""), path),
    )
    assertEquals(
      listOf(FluxWrites.Suspend(path, "media", "a", FluxWrites.Of.KUSTOMIZATION, suspend = false)),
      IntegrationModules.actions("kustomize.toolkit.fluxcd.io", "Kustomization", json("""{${meta()},"spec":{"suspend":true}}"""), path),
    )
    assertEquals(listOf(CertManagerWrites.Renew(path, "media", "a")), IntegrationModules.actions("cert-manager.io", "Certificate", json("""{${meta()}}"""), path))
    val healthy = """{${meta()},"status":{"currentPrimary":"a-1","targetPrimary":"a-1","instancesStatus":{"healthy":["a-1","a-2","a-3"],"failed":["a-4"]}}}"""
    assertEquals(
      listOf(CloudNativePgWrites.Restart(path, "media", "a"), CloudNativePgWrites.Promote(path, "media", "a", "a-1", listOf("a-2", "a-3"), "a-2")),
      IntegrationModules.actions("postgresql.cnpg.io", "Cluster", json(healthy), path),
    )
    val supervised = json("""{${meta()},"spec":{"primaryUpdateStrategy":"supervised"},"status":{}}""")
    assertEquals(R.string.write_database_restart_supervised_effect, IntegrationModules.actions("postgresql.cnpg.io", "Cluster", supervised, path).single().effect)
    val sized = json("""{${meta()},"spec":{"storage":{"size":"10Gi"},"walStorage":{"size":"2Gi"}},"status":{}}""")
    val sizes = mapOf(CloudNativePgWrites.Volume.DATA to "10Gi", CloudNativePgWrites.Volume.WAL to "2Gi")
    assertEquals(listOf(CloudNativePgWrites.Restart(path, "media", "a"), CloudNativePgWrites.Grow(path, "media", "a", sizes)), IntegrationModules.actions("postgresql.cnpg.io", "Cluster", sized, path))
    val failingOver = """{${meta()},"status":{"currentPrimary":"a-1","targetPrimary":"pending","instancesStatus":{"healthy":["a-2"]}}}"""
    assertEquals(listOf(CloudNativePgWrites.Restart(path, "media", "a")), IntegrationModules.actions("postgresql.cnpg.io", "Cluster", json(failingOver), path))
    val asleep = """{${meta(""","annotations":{"cnpg.io/hibernation":"on"}""")},"status":{"currentPrimary":"a-1","targetPrimary":"a-1"}}"""
    assertTrue(IntegrationModules.actions("postgresql.cnpg.io", "Cluster", json(asleep), path).isEmpty())
    assertTrue(IntegrationModules.actions("cluster.x-k8s.io", "Cluster", json(healthy), path).isEmpty())
  }

  @Test
  fun anArgoAppSyncsOrStopsTheOperationThatRuns() {
    val path = "/apis/argoproj.io/v1alpha1/namespaces/argocd/applications/shop"
    val refresh = listOf(ArgoWrites.Refresh("argocd", "shop", hard = false), ArgoWrites.Refresh("argocd", "shop", hard = true))
    val idle = """{"metadata":{"namespace":"argocd","name":"shop"},"spec":{"source":{"repoURL":"https://git.example/shop","targetRevision":"main"},"syncPolicy":{"syncOptions":["CreateNamespace=true"]}}}"""
    assertEquals(listOf(ArgoWrites.Sync("argocd", "shop", "main", listOf("CreateNamespace=true"))) + refresh, IntegrationModules.actions("argoproj.io", "Application", json(idle), path))
    // Each source of an app with several keeps its own revision.
    val sources = """{"metadata":{"namespace":"argocd","name":"shop"},"spec":{"sources":[{"repoURL":"https://git.example/a","targetRevision":"v1"},{"repoURL":"https://git.example/b","targetRevision":"v2"}]}}"""
    assertEquals(listOf(ArgoWrites.Sync("argocd", "shop", null)) + refresh, IntegrationModules.actions("argoproj.io", "Application", json(sources), path))
    val running = """{"metadata":{"namespace":"argocd","name":"shop"},"spec":{},"status":{"operationState":{"phase":"Running"}}}"""
    assertEquals(listOf(ArgoWrites.Terminate("argocd", "shop")) + refresh, IntegrationModules.actions("argoproj.io", "Application", json(running), path))
    assertTrue(IntegrationModules.actions("app.k8s.io", "Application", json(idle), path).isEmpty())
  }

  @Test
  fun renewReadsTheCertificateThenPatchesItsStatus() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"41"},"status":{"conditions":[]}}"""))
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(CertManagerWrites.Renew("/apis/cert-manager.io/v1/namespaces/media/certificates/tv", "media", "tv"), dryRun = true)
    assertEquals("GET", server.takeRequest().method)
    val patch = server.takeRequest()
    assertEquals("PATCH", patch.method)
    assertEquals("/apis/cert-manager.io/v1/namespaces/media/certificates/tv/status?fieldManager=lookout&dryRun=All", patch.target)
    assertEquals("application/merge-patch+json; charset=utf-8", patch.headers["Content-Type"])
    assertEquals(sent.body, patch.body!!.utf8())
    assertTrue(sent.body!!.contains("ManuallyTriggered"))
  }

  @Test
  fun argoSyncPatchesTheApplicationItRead() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"5"}}"""))
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(ArgoWrites.Sync("argo-system", "media", "main", prune = true), dryRun = false)
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argo-system/applications/media", server.takeRequest().target)
    // An app that names no project is in "default".
    assertEquals("/apis/argoproj.io/v1alpha1/appprojects?fieldSelector=metadata.name%3Ddefault", server.takeRequest().target)
    val patch = server.takeRequest()
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argo-system/applications/media?fieldManager=lookout", patch.target)
    assertEquals("""{"metadata":{"resourceVersion":"5"},"operation":{"initiatedBy":{"username":"lookout"},"sync":{"revision":"main","prune":true,"syncStrategy":{"hook":{}}}}}""", patch.body!!.utf8())
  }

  @Test
  fun argoRollbackPatchesTheApplicationItRead() = runTest {
    server.enqueue(MockResponse(body = rolledOut))
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(ArgoWrites.Rollback("argocd", "shop", 8, "bbbbbbb"), dryRun = true)
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argocd/applications/shop", server.takeRequest().target)
    server.takeRequest()
    val patch = server.takeRequest()
    assertEquals("PATCH", patch.method)
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argocd/applications/shop?fieldManager=lookout&dryRun=All", patch.target)
    assertEquals(sent.body, patch.body!!.utf8())
    assertTrue(sent.body!!, """"sync":{"revision":"bbbbbbb","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"},"syncStrategy":{"apply":{}}""" in sent.body)
  }

  private fun resource(kind: String, name: String, more: String = ""","requiresPruning":true""") = """{"kind":"$kind","name":"$name","status":"OutOfSync"$more}"""

  private val leftOver = listOf(resource("Service", "old"), resource("Deployment", "web", ""), resource("PersistentVolumeClaim", "data"), resource("Job", "migrate", ""","hook":true,"requiresPruning":true""")).joinToString()

  @Test
  fun aSyncThatPrunesNamesWhatItDeletes() = runTest {
    suspend fun caution(action: ArgoWrites.Sync, resources: String): String? {
      server.enqueue(MockResponse(body = """{"metadata":{"name":"shop"},"status":{"resources":[$resources]}}"""))
      server.enqueue(MockResponse(body = """{"items":[]}"""))
      server.enqueue(MockResponse(body = "{}"))
      return writes().apply(action, dryRun = true).caution?.en()
    }
    val prune = ArgoWrites.Sync("argocd", "shop", "main", prune = true)
    assertEquals("Prune is on: it deletes 2 objects the source no longer holds: pvc/data, svc/old.", caution(prune, leftOver))
    assertEquals("Prune is on: it deletes 1 object the source no longer holds, cm/a.", caution(prune, resource("ConfigMap", "a")))
    val many = (1..7).joinToString { resource("ConfigMap", "c$it") }
    assertEquals("Prune is on: it deletes 7 objects the source no longer holds: cm/c1, cm/c2, cm/c3, cm/c4, cm/c5 and 2 more.", caution(prune, many))
    assertNull("nothing is left over", caution(prune, resource("Deployment", "web", "")))
    assertNull("Argo CD's dry run deletes nothing", caution(prune.copy(preview = true), leftOver))
    assertNull("without prune they stay", caution(prune.copy(prune = false), leftOver))
  }

  private val waiting =
    """"sync":{"revision":"a1","comparedTo":{"source":{"path":"shop"}}},
      "operationState":{"phase":"Running","startedAt":"2026-12-08T15:00:00Z","message":"waiting for pruning confirmation of /PersistentVolumeClaim/data","syncResult":{"revision":"a1","source":{"path":"shop"}}}"""

  private val approvePrune = ArgoWrites.Approve("argocd", "shop", "2026-12-08T15:00:00Z", deletion = false)

  @Test
  fun anApprovalIsOfTheVeryOperationThatWaits() {
    val app = json("""{"metadata":{"name":"shop"},"status":{$waiting}}""")
    assertEquals("""{"metadata":{"annotations":{"argocd.argoproj.io/deletion-approved":"2026-12-08T15:00:00Z"}}}""", ArgoWrites.approve(approvePrune, app))
    fun refusal(action: ArgoWrites.Approve, on: JsonObject) = runCatching { ArgoWrites.approve(action, on) }.exceptionOrNull()?.en()
    val past = "This application no longer waits for this approval"
    assertEquals("another sync started since", past, refusal(approvePrune.copy(since = "2026-12-08T14:00:00Z"), app))
    assertEquals("it asked for the sync, not for its deletion", past, refusal(approvePrune.copy(deletion = true), app))
    assertEquals(past, refusal(approvePrune, json("""{"metadata":{"name":"shop"},"status":{}}""")))
  }

  @Test
  fun anApprovalNamesWhatItDeletes() = runTest {
    suspend fun caution(action: ArgoWrites.Approve, app: String): String? {
      server.enqueue(MockResponse(body = app))
      server.enqueue(MockResponse(body = "{}"))
      return writes().apply(action, dryRun = true).caution?.en()
    }
    val asks = "The sync asks for approval to delete pvc/data."
    val named = "Prune is on: it deletes 2 objects the source no longer holds: pvc/data, svc/old."
    assertEquals(named, caution(approvePrune, """{"metadata":{},"status":{"resources":[$leftOver],$waiting}}"""))
    val limited = waiting.replace(""""phase"""", """"operation":{"sync":{"resources":[{"kind":"PersistentVolumeClaim","name":"data"}]}},"phase"""")
    val elsewhere = waiting.replace(""""sync":{"revision":"a1"""", """"sync":{"revision":"b2"""")
    val other = "The application was last compared at another revision or source than this sync: the sync may delete more than is told here."
    assertEquals("a list of another revision", "$asks\n$named\n$other", caution(approvePrune, """{"metadata":{},"status":{"resources":[$leftOver],$elsewhere}}"""))
    val more = waiting.replace("PersistentVolumeClaim/data", "PersistentVolumeClaim/data and 2 more resources")
    assertEquals("more ask than are left over", "The sync asks for approval to delete pvc/data and 2 more.\n$named", caution(approvePrune, """{"metadata":{},"status":{"resources":[$leftOver],$more}}"""))
    assertEquals("the sync is limited to one", "Prune is on: it deletes 1 object the source no longer holds, pvc/data.", caution(approvePrune, """{"metadata":{},"status":{"resources":[$leftOver],$limited}}"""))
    val ofSet = """{"metadata":{"ownerReferences":[{"kind":"ApplicationSet","name":"shops"}]},"status":{"resources":[],$waiting}}"""
    assertEquals("$asks\nApplicationSet shops made this application, and may remove the approval before Argo CD reads it.", caution(approvePrune, ofSet))
    val asking = resource("PersistentVolumeClaim", "data", ""","requiresDeletionConfirmation":true""")
    val leaving = """{"metadata":{"deletionTimestamp":"2026-12-08T15:00:00Z","finalizers":["resources-finalizer.argocd.argoproj.io"]},"status":{"resources":[${resource("ConfigMap", "a", "")},$asking]}}"""
    assertEquals("It deletes the 2 objects the application deployed: pvc/data, cm/a.", caution(approvePrune.copy(deletion = true), leaving))
  }

  @Test
  fun anApprovalTellsWhenTheAppWasComparedElsewhereThanAtItsSync() = runTest {
    // The claim is back in the source since the sync started: the last comparison does not find it left over.
    suspend fun caution(waiting: String): String? {
      server.enqueue(MockResponse(body = """{"metadata":{},"status":{"resources":[${resource("PersistentVolumeClaim", "data", "")}],$waiting}}"""))
      server.enqueue(MockResponse(body = "{}"))
      return writes().apply(approvePrune, dryRun = true).caution?.en()
    }
    val asks = "The sync asks for approval to delete pvc/data."
    val other = "$asks\nThe application was last compared at another revision or source than this sync: the sync may delete more than is told here."
    assertEquals(asks, caution(waiting))
    assertEquals(other, caution(waiting.replace(""""sync":{"revision":"a1"""", """"sync":{"revision":"b2"""")))
    assertEquals("another path since", other, caution(waiting.replace(""""comparedTo":{"source":{"path":"shop"}}""", """"comparedTo":{"source":{"path":"shop-v2"}}""")))
    assertEquals("a sync of local files", other, caution(waiting.replace(""""phase"""", """"operation":{"sync":{"manifests":["{}"]}},"phase"""")))
    fun several(synced: String, compared: String): String =
      waiting
        .replace(""""revision":"a1","comparedTo":{"source":{"path":"shop"}}""", """"revisions":$compared,"comparedTo":{"sources":[{"path":"a"},{"path":"b"}]}""")
        .replace(""""syncResult":{"revision":"a1"""", """"syncResult":{"sources":[{"path":"a"},{"path":"b"}],"revisions":$synced""")
    assertEquals("each source at its revision", asks, caution(several("""["a1","c3"]""", """["a1","c3"]""")))
    assertEquals("one source moved", other, caution(several("""["a1","c3"]""", """["a1","d4"]""")))
  }

  @Test
  fun anApprovalIsOfferedAsADeleteAndLeadsNoPage() {
    val app = """{"metadata":{"namespace":"argocd","name":"shop"},"spec":{},"status":{$waiting}}"""
    val refresh = listOf(ArgoWrites.Refresh("argocd", "shop", hard = false), ArgoWrites.Refresh("argocd", "shop", hard = true))
    assertEquals(listOf(approvePrune, ArgoWrites.Terminate("argocd", "shop")) + refresh, IntegrationModules.actions("argoproj.io", "Application", json(app), "/p"))
    assertTrue(approvePrune.destructive)
    assertFalse(approvePrune.leads)
    val asking = resource("PersistentVolumeClaim", "data", ""","requiresDeletionConfirmation":true""")
    val meta = """"namespace":"argocd","name":"shop","deletionTimestamp":"2026-12-08T15:00:00Z","finalizers":["resources-finalizer.argocd.argoproj.io"]"""
    val leaving = """{"metadata":{$meta},"spec":{},"status":{"resources":[$asking]}}"""
    assertEquals("Argo CD refuses to sync it", listOf(approvePrune.copy(deletion = true)) + refresh, IntegrationModules.actions("argoproj.io", "Application", json(leaving), "/p"))
  }

  @Test
  fun autoSyncTurnedOnNamesWhatItDeletesAndSetsBack() = runTest {
    suspend fun caution(app: String): String? {
      server.enqueue(MockResponse(body = app))
      server.enqueue(MockResponse(body = "{}"))
      return writes().apply(ArgoWrites.AutoSync("argocd", "shop", on = true), dryRun = true).caution?.en()
    }
    val status = """"status":{"resources":[$leftOver]}"""
    val named = "Prune is on: it deletes 2 objects the source no longer holds: pvc/data, svc/old."
    assertEquals(named, caution("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false,"prune":true}}},$status}"""))
    val kept = "{\\\"prune\\\":true}"
    assertEquals("settings that wait in the annotation", named, caution("""{"metadata":{"annotations":{"lookout.nerds.casa/auto-sync":"$kept"}},"spec":{},$status}"""))
    assertNull("no prune in its settings", caution("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false}}},$status}"""))
    val healed = "Self-heal is on: it sets 1 object back to what the source holds, deploy/web."
    assertEquals(healed, caution("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false,"selfHeal":true}}},$status}"""))
    assertEquals("$named\n$healed", caution("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false,"prune":true,"selfHeal":true}}},$status}"""))
    assertNull("nothing differs", caution("""{"metadata":{},"spec":{"syncPolicy":{"automated":{"enabled":false,"selfHeal":true}}},"status":{"resources":[]}}"""))
  }

  /** An AppProject `shop` with one window that applies to every app: a schedule of each minute is always open, one of 30 February never. */
  private fun project(kind: String, open: Boolean, manual: Boolean) =
    """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"syncWindows":[{"kind":"$kind","schedule":"${if (open) "* * * * *" else "0 0 30 2 *"}","duration":"1h","applications":["*"],"manualSync":$manual}]}}"""

  private val inShop = rolledOut.replace("\"spec\":{", "\"spec\":{\"project\":\"shop\",")

  private suspend fun apply(action: WriteAction, app: String, project: String) = runCatching {
    server.enqueue(MockResponse(body = app))
    server.enqueue(MockResponse(body = """{"items":[$project]}"""))
    writes().apply(action, dryRun = false)
  }

  @Test
  fun aClosedWindowRefusesASyncAndARollback() = runTest {
    val app = """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"project":"shop"}}"""
    for ((kind, open) in listOf("deny" to true, "allow" to false)) {
      val before = server.requestCount
      val error = apply(ArgoWrites.Sync("argocd", "shop", "main"), app, project(kind, open, manual = false)).exceptionOrNull()
      assertTrue(kind, error!!.en().contains("project shop"))
      assertEquals("$kind: nothing is sent", 2, server.requestCount - before)
    }
    val rollback = apply(ArgoWrites.Rollback("argocd", "shop", 8, "bbbbbbb"), inShop, project("deny", open = true, manual = false)).exceptionOrNull()
    assertTrue(rollback!!.en(), rollback.en().contains("deny sync window"))
    val unread = apply(ArgoWrites.Sync("argocd", "shop", "main"), app, project("deny", open = false, manual = true).replace("\"1h\"", "\"8hours\"")).exceptionOrNull()
    assertTrue(unread!!.en(), unread.en().contains("cannot read a sync window of the project shop"))
  }

  @Test
  fun aWindowThatAllowsManualSyncsLetsThemThrough() = runTest {
    val app = """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"project":"shop"}}"""
    for (p in listOf(project("deny", open = true, manual = true), project("allow", open = false, manual = true), project("allow", open = true, manual = false), project("deny", open = false, manual = false))) {
      server.enqueue(MockResponse(body = app))
      server.enqueue(MockResponse(body = """{"items":[$p]}"""))
      server.enqueue(MockResponse(body = "{}"))
      assertNull(writes().apply(ArgoWrites.Sync("argocd", "shop", "main"), dryRun = true).caution)
    }
  }

  @Test
  fun aProjectOutOfReachIsLookedForBesideTheAppThenSaidUnread() = runTest {
    val app = """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"project":"shop"}}"""
    val refused = MockResponse(code = 403, body = """{"kind":"Status","message":"no"}""")
    server.enqueue(MockResponse(body = app))
    server.enqueue(refused)
    server.enqueue(MockResponse(body = project("deny", open = true, manual = false)))
    assertTrue(runCatching { writes().apply(ArgoWrites.Sync("argocd", "shop", "main"), dryRun = true) }.exceptionOrNull()!!.en().contains("deny"))
    server.takeRequest()
    server.takeRequest()
    assertEquals("/apis/argoproj.io/v1alpha1/namespaces/argocd/appprojects/shop", server.takeRequest().target)
    // With the project unread the sync still goes, and the sheet says what is not known.
    server.enqueue(MockResponse(body = app))
    server.enqueue(refused)
    server.enqueue(refused)
    server.enqueue(MockResponse(body = "{}"))
    assertTrue(writes().apply(ArgoWrites.Sync("argocd", "shop", "main"), dryRun = true).caution!!.en().contains("cannot be read"))
  }

  @Test
  fun aDatabaseIsOfferedLargerSizesInItsUnit() {
    val grow = CloudNativePgWrites.Grow("/p", "media", "pg", mapOf(CloudNativePgWrites.Volume.DATA to "10Gi", CloudNativePgWrites.Volume.WAL to "2Gi"))
    assertEquals("15Gi", grow.to)
    val wal = grow.parts.first().pick("walStorage") as CloudNativePgWrites.Grow
    assertEquals("the sizes follow the volume", "3Gi", wal.to)
    assertEquals("one volume needs no choice", 1, grow.copy(sizes = mapOf(CloudNativePgWrites.Volume.DATA to "10Gi")).parts.size)
  }

  @Test
  fun aDatabaseIsBackedUpNow() = runTest {
    val cluster = """{"metadata":{"namespace":"media","name":"pg"},"spec":{"backup":{"volumeSnapshot":{}}},"status":{}}"""
    val path = "/apis/postgresql.cnpg.io/v1/namespaces/media"
    assertTrue(IntegrationModules.actions("postgresql.cnpg.io", "Cluster", json(cluster), "$path/clusters/pg").contains(CloudNativePgWrites.BackupNow("media", "pg", "")))
    server.enqueue(MockResponse(body = cluster))
    // The schedules may be refused: the backup is then made as the cluster is set.
    server.enqueue(MockResponse(code = 403, body = "{}"))
    server.enqueue(MockResponse(body = "{}"))
    val backup = CloudNativePgWrites.BackupNow("media", "pg", "").askedAt(Instant.parse("2026-12-24T18:00:00Z"))
    val sent = writes().apply(backup, dryRun = false, versionOf = { _, _ -> "v1" })
    assertEquals(listOf("$path/clusters/pg", "$path/scheduledbackups"), List(2) { server.takeRequest().target })
    val post = server.takeRequest()
    assertEquals("POST", post.method)
    assertTrue(post.target.startsWith("$path/backups?"))
    assertTrue(sent.body!!.contains(""""name":"pg-20261224180000""""))
    assertTrue(sent.body.contains(""""method":"volumeSnapshot""""))
  }

  @Test
  fun theVolumesOfADatabaseGrowFromItsCluster() = runTest {
    val cluster = """{"metadata":{"namespace":"media","name":"pg","resourceVersion":"7"},"spec":{"storage":{"size":"10Gi"%s}},"status":{"currentPrimary":"pg-1"}}"""
    val grow = CloudNativePgWrites.Grow("/p", "media", "pg", mapOf(CloudNativePgWrites.Volume.DATA to "10Gi"), to = "20Gi")
    suspend fun sent(allowed: Boolean, more: String = ""): Sent {
      server.enqueue(MockResponse(body = cluster.format(more)))
      server.enqueue(MockResponse(body = """{"spec":{"storageClassName":"fast"}}"""))
      server.enqueue(MockResponse(body = """{"metadata":{"name":"fast"},"allowVolumeExpansion":$allowed}"""))
      server.enqueue(MockResponse(body = "{}"))
      return writes().apply(grow, dryRun = false)
    }
    assertEquals("""{"metadata":{"resourceVersion":"7"},"spec":{"storage":{"size":"20Gi"}}}""", sent(allowed = true).body)
    assertEquals(listOf("/p", "/api/v1/namespaces/media/persistentvolumeclaims/pg-1", "/apis/storage.k8s.io/v1/storageclasses/fast"), List(3) { server.takeRequest().target })
    assertEquals("StorageClass fast does not allow expansion", runCatching { sent(allowed = false) }.exceptionOrNull()?.en())
    val current = json(cluster.format(""))
    assertEquals("Its volumes have 10Gi already", runCatching { CloudNativePgWrites.grow(current, CloudNativePgWrites.Volume.DATA, "10Gi") }.exceptionOrNull()?.en())
    val kept = json(cluster.format(""","resizeInUseVolumes":false"""))
    assertTrue(runCatching { CloudNativePgWrites.grow(kept, CloudNativePgWrites.Volume.DATA, "20Gi") }.exceptionOrNull()?.en().orEmpty().startsWith("This cluster does not resize the volumes in use"))
  }

  @Test
  fun aSyncRefusedBeforeSendingNeverPatches() = runTest {
    server.enqueue(MockResponse(body = """{"operation":{"sync":{}}}"""))
    val error = runCatching { writes().apply(ArgoWrites.Sync("argo-system", "media", "main"), dryRun = false) }.exceptionOrNull()
    assertTrue(error is IllegalStateException)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aRenewalIsFollowedUntilItIsIssuedOrFails() {
    fun certificate(status: String) = json("""{"metadata":{"namespace":"media","name":"a"},"status":{$status}}""")
    val failed = """"revision":2,"lastFailureTime":"2026-12-05T06:00:00Z""""
    val renew = IntegrationModules.actions("cert-manager.io", "Certificate", certificate(failed), "/c").single() as CertManagerWrites.Renew
    assertEquals("a cause is mended first", 1, renew.parts.size)
    val follow = renew.follow
    assertNull("the failure is of an earlier try", follow.ended(certificate(failed)))
    assertTrue(!follow.taken(certificate(failed)))
    assertTrue(follow.taken(certificate("""$failed,"nextPrivateKeySecretName":"a-x7f2"""")))
    assertEquals("New certificate issued" to false, follow.ended(certificate(""""revision":3"""))?.let { it.text.en() to it.trouble })
    val again = certificate(""""revision":2,"lastFailureTime":"2026-12-05T12:00:20Z","conditions":[{"type":"Issuing","status":"False","reason":"Failed","message":"rate limited"}]""")
    assertEquals("Not issued: rate limited" to true, follow.ended(again)?.let { it.text.en() to it.trouble })
  }
}
