package casa.nerds.lookout.integrations

import casa.nerds.lookout.page.PageHealth
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoTest {

  private val json = Json { ignoreUnknownKeys = true }

  private fun app(text: String) = json.decodeFromString(ArgoApp.serializer(), text)

  private fun named(name: String, project: String, sync: String, health: String, namespace: String = "argocd") =
    app("""{"metadata":{"name":"$name","namespace":"$namespace"},"spec":{"project":"$project"},"status":{"sync":{"status":"$sync"},"health":{"status":"$health"}}}""")

  private val shop =
    app(
      """{"metadata":{"name":"shop","namespace":"argocd"},
      "spec":{"project":"tenants","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"}},
      "status":{
        "sync":{"status":"OutOfSync","revision":"4be1a7f0c2d9e1aa4be1a7f0c2d9e1aa4be1a7f0"},
        "health":{"status":"Degraded","message":"Deployment web exceeded its progress deadline"},
        "conditions":[
          {"type":"OrphanedResourceWarning","message":"Application has 2 orphaned resources","lastTransitionTime":"2026-12-06T08:00:00Z"},
          {"type":"SyncError","message":"Failed sync attempt: one or more objects failed to apply","lastTransitionTime":"2026-12-06T09:00:00Z"}],
        "resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"worker","status":"Synced","health":{"status":"Healthy"}},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"OutOfSync","health":{"status":"Degraded","message":"exceeded its progress deadline"}},
          {"kind":"Service","namespace":"shop","name":"web","status":"OutOfSync","health":{"status":"Healthy"}},
          {"kind":"ConfigMap","namespace":"shop","name":"a-flags","status":"Synced"}],
        "history":[
          {"id":7,"revision":"aaaaaaa","deployedAt":"2026-12-01T10:00:00Z","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"}},
          {"id":9,"revision":"ccccccc","deployedAt":"2026-12-05T10:00:00Z","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"},"initiatedBy":{"automated":true}},
          {"id":8,"revision":"bbbbbbb","deployedAt":"2026-12-03T10:00:00Z","source":{"repoURL":"https://git.example.com/shop.git","path":"deploy","targetRevision":"main"},"initiatedBy":{"username":"admin"}}],
        "operationState":{"phase":"Failed","message":"one or more objects failed to apply","finishedAt":"2026-12-06T09:00:00Z","syncResult":{"resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced","message":"configmap/web-config unchanged","syncPhase":"Sync"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"migrate","status":"Synced","message":"Job has reached the specified backoff limit","hookType":"PreSync","hookPhase":"Failed","syncPhase":"PreSync"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"SyncFailed","message":"Deployment.apps \"web\" is invalid: spec.selector: field is immutable","syncPhase":"Sync"}]}}}}"""
    )

  private val stack =
    app(
      """{"metadata":{"name":"stack","namespace":"argocd"},
      "spec":{"project":"platform","sources":[
        {"repoURL":"https://charts.example.com","chart":"metrics","targetRevision":"1.4.2","helm":{"valueFiles":["${'$'}values/metrics.yaml"]}},
        {"repoURL":"https://git.example.com/values.git","targetRevision":"main","ref":"values"}]},
      "status":{"sync":{"status":"Synced","revisions":["1.4.2","0123456789abcdef0123456789abcdef01234567"]},"health":{"status":"Healthy"},
        "history":[{"id":3,"revisions":["1.4.1","fedcba9876543210fedcba9876543210fedcba98"],"sources":[
          {"repoURL":"https://charts.example.com","chart":"metrics","targetRevision":"1.4.1"},
          {"repoURL":"https://git.example.com/values.git","targetRevision":"main","ref":"values"}]}]}}"""
    )

  @Test
  fun conditionsComeErrorsFirst() {
    val conditions = Argo.conditions(shop)
    assertEquals(listOf("SyncError", "OrphanedResourceWarning"), conditions.map { it.type })
    assertTrue(Argo.isError(conditions[0]))
    assertFalse(Argo.isError(conditions[1]))
    assertEquals("Failed sync attempt: one or more objects failed to apply", conditions[0].message)
  }

  @Test
  fun syncResultsComeFailedFirstAndAFailedHookCounts() {
    val results = Argo.syncResults(shop.status.operationState)
    assertEquals(listOf("migrate", "web", "web-config"), results.map { it.name })
    assertEquals(listOf(true, true, false), results.map(Argo::failed))
    assertEquals("PreSync", results[0].hookType)
    assertEquals("Failed", results[0].hookPhase)
    assertEquals("batch", results[0].group)
    assertEquals(emptyList<ArgoSyncResource>(), Argo.syncResults(null))
  }

  @Test
  fun aClusterWideResultHasNoNamespace() {
    // Argo CD writes an empty namespace for what is cluster-wide.
    val app =
      app(
        """{"metadata":{"name":"base","namespace":"argo-system"},"status":{"operationState":{"phase":"Succeeded","syncResult":{"resources":[
        {"group":"","version":"v1","kind":"Namespace","namespace":"","name":"media","status":"Synced"},
        {"group":"","version":"v1","kind":"ConfigMap","namespace":"media","name":"settings","status":"Synced"}]}}}}"""
      )
    assertEquals(listOf(null, "media"), Argo.syncResults(app.status.operationState).map { it.namespace })
  }

  @Test
  fun aSingleSourceCarriesTheComparedRevision() {
    val line = Argo.sources(shop).single()
    assertEquals("https://git.example.com/shop.git", line.source.repoURL)
    assertEquals("4be1a7f0c2d9e1aa4be1a7f0c2d9e1aa4be1a7f0", line.revision)
  }

  @Test
  fun everySourceOfAMultiSourceAppHasItsOwnRevision() {
    val lines = Argo.sources(stack)
    assertEquals(listOf("metrics", null), lines.map { it.source.chart })
    assertEquals(listOf("1.4.2", "0123456789abcdef0123456789abcdef01234567"), lines.map { it.revision })
    assertEquals("values", lines[1].source.ref)
    val deployed = Argo.sources(stack.status.history.single())
    assertEquals(listOf("1.4.1", "fedcba9876543210fedcba9876543210fedcba98"), deployed.map { it.revision })
  }

  @Test
  fun aCommitIsShortenedAndAVersionIsNot() {
    assertEquals("0123456", Argo.short("0123456789abcdef0123456789abcdef01234567"))
    assertEquals("1.4.2", Argo.short("1.4.2"))
    assertEquals("release-2026-12-06-with-a-very-long-name-xx", Argo.short("release-2026-12-06-with-a-very-long-name-xx"))
  }

  @Test
  fun theDigestOfAnOciSourceIsShortenedWithItsAlgorithm() {
    assertEquals("sha256:0123456", Argo.short("sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
    assertEquals("v1:0123456789abcdef", Argo.short("v1:0123456789abcdef"))
  }

  @Test
  fun resourcesAreGroupedByKindWithTroubleFirst() {
    val groups = Argo.resourceGroups(shop.status.resources)
    assertEquals(listOf("Deployment", "Service", "ConfigMap"), groups.map { it.kind })
    assertEquals(listOf("apps", "", ""), groups.map { it.group })
    assertEquals(listOf("web", "worker"), groups[0].resources.map { it.name })
    assertEquals(listOf(1, 1, 0), groups.map { it.troubled })
    assertEquals(listOf("a-flags", "web-config"), groups[2].resources.map { it.name })
    assertEquals("exceeded its progress deadline", groups[0].resources[0].health?.message)
  }

  @Test
  fun resourcesComeOutOfSyncThenMissingDegradedProgressingThenTheRest() {
    fun r(name: String, status: String, health: String? = null) = ArgoResource(kind = "ConfigMap", namespace = "shop", name = name, status = status, health = health?.let { ArgoHealth(it) })
    val resources = listOf(r("a-fine", "Synced", "Healthy"), r("b-rolling", "Synced", "Progressing"), r("c-broken", "Synced", "Degraded"), r("d-gone", "Synced", "Missing"), r("e-edited", "OutOfSync"), r("f-untold", "Synced"))
    val group = Argo.resourceGroups(resources).single()
    assertEquals(listOf("e-edited", "d-gone", "c-broken", "b-rolling", "a-fine", "f-untold"), group.resources.map { it.name })
    assertEquals(4, group.troubled)
    // A kind with a resource out of sync comes before a kind whose worst one is only degraded.
    val kinds = Argo.resourceGroups(listOf(ArgoResource(group = "apps", kind = "Deployment", name = "web", status = "Synced", health = ArgoHealth("Degraded")), ArgoResource(kind = "Secret", name = "db", status = "OutOfSync")))
    assertEquals(listOf("Secret", "Deployment"), kinds.map { it.kind })
  }

  /** Argo CD 3: no health on the resources, the ones behind the app's health named in its message. */
  private val logs =
    app(
      """{"metadata":{"name":"logs","namespace":"argocd"},"spec":{"project":"default"},
      "status":{"resourceHealthSource":"appTree","sync":{"status":"Synced"},
        "health":{"status":"Progressing","message":"Caused by apps/StatefulSet:monitoring/logs-backend, apps/Deployment:monitoring/logs-read, storage.example.com/Volume:monitoring/logs, /Namespace:/monitoring"},
        "resources":[
          {"kind":"ConfigMap","namespace":"monitoring","name":"logs","status":"Synced","version":"v1"},
          {"kind":"Namespace","name":"monitoring","status":"Synced","version":"v1"},
          {"group":"apps","kind":"Deployment","namespace":"monitoring","name":"logs-read","status":"Synced","version":"v1"},
          {"group":"apps","kind":"Deployment","namespace":"monitoring","name":"logs-gateway","status":"Synced","version":"v1"},
          {"group":"apps","kind":"StatefulSet","namespace":"monitoring","name":"logs-backend","status":"Synced","version":"v1"},
          {"group":"apps","kind":"StatefulSet","namespace":"other","name":"logs-backend","status":"Synced","version":"v1"},
          {"group":"storage.example.com","kind":"Volume","namespace":"monitoring","name":"logs","status":"Synced","version":"v1","health":{"status":"Healthy"}}]}}"""
    )

  @Test
  fun theResourcesAHealthMessageNamesTakeTheHealthOfTheApp() {
    val byName = Argo.resources(logs).associate { "${it.kind}/${it.namespace.orEmpty()}/${it.name}" to it.health?.status }
    assertEquals("Progressing", byName["StatefulSet/monitoring/logs-backend"])
    assertEquals("Progressing", byName["Deployment/monitoring/logs-read"])
    assertEquals("Progressing", byName["Namespace//monitoring"])
    assertEquals(null, byName["Deployment/monitoring/logs-gateway"])
    assertEquals(null, byName["StatefulSet/other/logs-backend"])
    assertEquals(null, byName["ConfigMap/monitoring/logs"])
    // Its own health stands.
    assertEquals("Healthy", byName["Volume/monitoring/logs"])
    val groups = Argo.view(logs).groups
    assertEquals(listOf("Deployment", "Namespace", "StatefulSet", "ConfigMap", "Volume"), groups.map { it.kind })
    assertEquals(listOf("logs-read", "logs-gateway"), groups[0].resources.map { it.name })
    assertEquals(listOf(1, 1, 1, 0, 0), groups.map { it.troubled })
  }

  @Test
  fun aHealthMessageThatNamesNothingChangesNoResource() {
    assertEquals(shop.status.resources, Argo.resources(shop))
  }

  @Test
  fun aKindServedByTwoGroupsMakesTwoGroups() {
    val resources = listOf(ArgoResource(group = "postgresql.cnpg.io", kind = "Cluster", name = "pg"), ArgoResource(group = "cluster.x-k8s.io", kind = "Cluster", name = "lab"))
    assertEquals(listOf("cluster.x-k8s.io", "postgresql.cnpg.io"), Argo.resourceGroups(resources).map { it.group })
  }

  @Test
  fun historyComesLatestFirstWithWhoStartedIt() {
    val history = Argo.history(shop)
    assertEquals(listOf(9L, 8L, 7L), history.map { it.id })
    assertEquals(true, history[0].initiatedBy?.automated)
    assertEquals("admin", history[1].initiatedBy?.username)
    assertEquals(null, history[2].initiatedBy)
  }

  @Test
  fun theViewHoldsEverySectionOfThePage() {
    val view = Argo.view(shop)
    assertEquals(1, view.sources.size)
    assertEquals(2, view.conditions.size)
    assertEquals(3, view.results.size)
    assertEquals(2, view.failed)
    assertEquals(3, view.groups.size)
    assertEquals(3, view.history.size)
  }

  @Test
  fun rowsCopyAsTabSeparatedLines() {
    assertEquals(
      "Job\tshop\tmigrate\tSynced\tPreSync\tFailed\tJob has reached the specified backoff limit",
      Argo.resultsText(Argo.syncResults(shop.status.operationState)).lines().first(),
    )
    assertEquals("Deployment\tshop\tweb\tOutOfSync\tDegraded\texceeded its progress deadline", Argo.resourcesText(Argo.resourceGroups(shop.status.resources)).lines().first())
  }

  private val apps =
    listOf(
      named("billing", "tenants", "Synced", "Healthy"),
      named("shop", "tenants", "OutOfSync", "Degraded"),
      named("media", "default", "OutOfSync", "Healthy", namespace = "argo-system"),
      named("metrics", "platform", "Synced", "Progressing"),
      named("ghost", "platform", "Unknown", "Missing"),
    )

  @Test
  fun anEmptyFilterKeepsEveryAppWorstFirst() {
    assertTrue(ArgoAppFilter().isEmpty)
    assertEquals(listOf("ghost", "shop", "media", "metrics", "billing"), Argo.filter(apps, ArgoAppFilter()).map { it.metadata.name })
  }

  /** An app whose source cannot be read: Argo CD can compare nothing, so its sync is Unknown and its health stays as it was. */
  private val unreadable =
    app(
      """{"metadata":{"name":"dns","namespace":"argocd"},"spec":{"project":"default","source":{"repoURL":"oci://registry.example.com/deploy/dns","path":".","targetRevision":"sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}},
      "status":{"sync":{"status":"Unknown"},"health":{"status":"Healthy"},"conditions":[
        {"type":"SharedResourceWarning","message":"Namespace/dns is part of applications argocd/dns and edge","lastTransitionTime":"2026-10-18T12:14:28Z"},
        {"type":"ComparisonError","message":"Failed to load target state: failed to generate manifest for source 1 of 1: rpc error: code = Unknown desc = failed to resolve revision","lastTransitionTime":"2026-11-30T21:26:33Z"}]}}"""
    )

  private val warned =
    app(
      """{"metadata":{"name":"edge","namespace":"argocd"},"spec":{"project":"default"},
      "status":{"sync":{"status":"Synced"},"health":{"status":"Healthy"},"conditions":[
        {"type":"SharedResourceWarning","message":"Namespace/dns is part of applications argocd/edge and dns","lastTransitionTime":"2026-10-18T12:14:28Z"}]}}"""
    )

  @Test
  fun anAppWithAnErrorConditionNeedsALookAndAWarningDoesNot() {
    assertEquals(1, Argo.rank(unreadable))
    assertEquals(3, Argo.rank(warned))
    assertEquals(listOf("ghost", "shop", "dns", "media", "metrics", "billing", "edge"), Argo.filter(apps + unreadable + warned, ArgoAppFilter()).map { it.metadata.name })
  }

  @Test
  fun theErrorChipKeepsAnAppWithAnErrorConditionWhateverItsStates() {
    val all = listOf(unreadable, warned, shop)
    assertEquals(setOf(ArgoAppState.ERROR), Argo.states(unreadable))
    assertEquals(setOf(ArgoAppState.OUT_OF_SYNC, ArgoAppState.DEGRADED, ArgoAppState.ERROR), Argo.states(shop))
    assertEquals(emptySet<ArgoAppState>(), Argo.states(warned))
    assertEquals(listOf("shop", "dns"), Argo.filter(all, ArgoAppFilter(states = setOf(ArgoAppState.ERROR))).map { it.metadata.name })
    assertEquals(2, Argo.counts(all, ArgoAppFilter()).states[ArgoAppState.ERROR])
  }

  @Test
  fun anAppWhoseHealthIsUnknownNeedsALookAndASyncUnknownAloneDoesNot() {
    val blind = named("blind", "default", "Synced", "Unknown")
    val unsure = named("unsure", "default", "Unknown", "Healthy")
    val bare = app("""{"metadata":{"name":"bare","namespace":"argocd"}}""")
    assertEquals(setOf(ArgoAppState.UNKNOWN), Argo.states(blind))
    assertEquals(setOf(ArgoAppState.UNKNOWN), Argo.states(bare))
    assertEquals(emptySet<ArgoAppState>(), Argo.states(unsure))
    assertEquals(1, Argo.rank(blind))
    assertEquals(listOf("bare", "blind"), Argo.filter(listOf(unsure, blind, bare), ArgoAppFilter(states = setOf(ArgoAppState.UNKNOWN))).map { it.metadata.name })
  }

  private fun progressing(health: String, operation: String = "") =
    app("""{"metadata":{"name":"roll","namespace":"argocd"},"status":{"health":$health$operation}}""")

  @Test
  fun progressingIsDatedByTheHealthTransition() {
    val at = java.time.Instant.parse("2026-12-02T08:00:00Z")
    assertEquals(at, Argo.progressingSince(progressing("""{"status":"Progressing","lastTransitionTime":"2026-12-02T08:00:00Z"}""")))
    // The transition wins over a sync that still runs.
    assertEquals(at, Argo.progressingSince(progressing("""{"status":"Progressing","lastTransitionTime":"2026-12-02T08:00:00Z"}""", ""","operationState":{"phase":"Running","startedAt":"2026-12-01T00:00:00Z"}""")))
    assertEquals(null, Argo.progressingSince(progressing("""{"status":"Healthy","lastTransitionTime":"2026-12-02T08:00:00Z"}""")))
  }

  @Test
  fun withoutATransitionOnlyASyncThatStillRunsDatesProgressing() {
    val health = """{"status":"Progressing"}"""
    assertEquals(java.time.Instant.parse("2026-12-01T00:00:00Z"), Argo.progressingSince(progressing(health, ""","operationState":{"phase":"Running","startedAt":"2026-12-01T00:00:00Z"}""")))
    assertEquals(null, Argo.progressingSince(progressing(health, ""","operationState":{"phase":"Succeeded","startedAt":"2026-12-01T00:00:00Z","finishedAt":"2026-12-01T00:01:00Z"}""")))
    assertEquals(null, Argo.progressingSince(progressing(health)))
  }

  @Test
  fun stateChipsAddUpAndAMissingAppCountsAsDegraded() {
    assertEquals(listOf("ghost", "shop"), Argo.filter(apps, ArgoAppFilter(states = setOf(ArgoAppState.DEGRADED))).map { it.metadata.name })
    assertEquals(listOf("shop", "media", "metrics"), Argo.filter(apps, ArgoAppFilter(states = setOf(ArgoAppState.OUT_OF_SYNC, ArgoAppState.IN_PROGRESS))).map { it.metadata.name })
  }

  @Test
  fun aProjectAndTextNarrowWhatTheStatesKeep() {
    assertEquals(listOf("shop"), Argo.filter(apps, ArgoAppFilter(states = setOf(ArgoAppState.DEGRADED), project = "tenants")).map { it.metadata.name })
    assertEquals(listOf("ghost", "metrics"), Argo.filter(apps, ArgoAppFilter(project = "platform")).map { it.metadata.name })
    assertEquals(listOf("media"), Argo.filter(apps, ArgoAppFilter(text = " ARGO-system ")).map { it.metadata.name })
    assertEquals(listOf("metrics"), Argo.filter(apps, ArgoAppFilter(text = "platform met")).map { it.metadata.name })
    assertFalse(ArgoAppFilter(text = "x").isEmpty)
  }

  @Test
  fun chipsCountWhatTheTextKeeps() {
    val all = Argo.counts(apps, ArgoAppFilter())
    assertEquals(mapOf(ArgoAppState.OUT_OF_SYNC to 2, ArgoAppState.DEGRADED to 2, ArgoAppState.ERROR to 0, ArgoAppState.UNKNOWN to 0, ArgoAppState.IN_PROGRESS to 1), all.states)
    assertEquals(listOf("default" to 1, "platform" to 2, "tenants" to 2), all.projects)
    val typed = Argo.counts(apps, ArgoAppFilter(text = "tenants"))
    assertEquals(mapOf(ArgoAppState.OUT_OF_SYNC to 1, ArgoAppState.DEGRADED to 1, ArgoAppState.ERROR to 0, ArgoAppState.UNKNOWN to 0, ArgoAppState.IN_PROGRESS to 0), typed.states)
    assertEquals(listOf("tenants" to 2), typed.projects)
  }

  @Test
  fun thePickedProjectKeepsItsChipWhenTheTextLeavesItNothing() {
    assertEquals(listOf("platform" to 0, "tenants" to 2), Argo.counts(apps, ArgoAppFilter(project = "platform", text = "tenants")).projects)
  }

  @Test
  fun appsOfOneProjectGetNoProjectChip() {
    assertEquals(emptyList<Pair<String, Int>>(), Argo.counts(apps.filter { it.spec.project == "tenants" }, ArgoAppFilter()).projects)
  }

  @Test
  fun aGitSourceHasAPageForABrowser() {
    val commit = "4be1a7f0c2d9e1aa77d02b1aa5c3e9f001122334"
    fun web(repo: String, revision: String? = commit, chart: String? = null) = Argo.web(ArgoSource(repoURL = repo, chart = chart), revision)
    assertEquals("https://github.com/acme/homelab/commit/$commit", web("https://github.com/acme/homelab.git"))
    assertEquals("https://github.com/acme/homelab/commit/$commit", web("git@github.com:acme/homelab.git"))
    assertEquals("https://gitlab.com/acme/infra/homelab/-/commit/$commit", web("ssh://git@gitlab.com:22/acme/infra/homelab.git"))
    // A tag or a branch is no commit, and a forge Lookout does not know has no address of one it can tell: the repository.
    assertEquals("https://github.com/acme/homelab", web("https://github.com/acme/homelab/", revision = "main"))
    assertEquals("https://forge.example/homelab/gitops", web("https://user:secret@forge.example/homelab/gitops.git"))
    // A chart repository and an OCI registry are no pages of a forge.
    assertEquals(null, web("https://charts.example.com", chart = "grafana"))
    assertEquals(null, web("oci://ghcr.io/acme/charts/web"))
    assertEquals(null, web("https://forge.example/"))
  }

  @Test
  fun theLastOperationCopiesItsMessageOnlyWhenItFailed() {
    assertEquals("one or more objects failed to apply", Argo.operationCopy(shop.status.operationState!!))
    assertEquals("ComparisonError", Argo.operationCopy(ArgoOperation(phase = "Error", message = "ComparisonError")))
    assertEquals(null, Argo.operationCopy(ArgoOperation(phase = "Succeeded", message = "successfully synced (all tasks run)")))
    assertEquals(null, Argo.operationCopy(ArgoOperation(phase = "Failed", message = " ")))
  }

  @Test
  fun theSyncResultsCopyOnlyWhenSomeFailed() {
    val failed = Argo.syncResults(shop.status.operationState)
    assertEquals(Argo.resultsText(failed), Argo.resultsCopy(failed))
    assertEquals(null, Argo.resultsCopy(failed.filterNot(Argo::failed)))
  }

  @Test
  fun anImageCopiesPinnedToItsDigest() {
    val digest = "sha256:" + "e7".repeat(32)
    assertEquals("ghcr.io/acme/web:1.4.2@$digest", ArgoImage("ghcr.io/acme/web:1.4.2", digest).reference)
    assertEquals("ghcr.io/acme/web:1.4.2", ArgoImage("ghcr.io/acme/web:1.4.2", null).reference)
    // An image the manifest already pins keeps its own digest.
    assertEquals("ghcr.io/acme/web@$digest", ArgoImage("ghcr.io/acme/web@$digest", digest).reference)
  }

  @Test
  fun theDigestIsTheRepositoryDigestOfTheImageID() {
    val digest = "sha256:" + "e7".repeat(32)
    assertEquals(digest, Argo.digest("ghcr.io/acme/web@$digest"))
    assertEquals(digest, Argo.digest("docker-pullable://nginx@$digest"))
    // An image built on the node has only the ID of its config, which no registry serves.
    assertEquals(null, Argo.digest(digest))
    assertEquals(null, Argo.digest("docker://$digest"))
    assertEquals(null, Argo.digest(""))
  }

  private fun digestOf(c: Char) = "sha256:" + c.toString().repeat(64)

  private fun pod(name: String, owner: String, ownerName: String, image: String, imageID: String, namespace: String = "shop", ran: String = image, phase: String = "Running") =
    json.decodeFromString(
      casa.nerds.lookout.kube.KubePod.serializer(),
      """{"metadata":{"name":"$name","namespace":"$namespace","ownerReferences":[{"kind":"$owner","name":"$ownerName"}]},
      "spec":{"containers":[{"name":"main","image":"$image"}]},
      "status":{"phase":"$phase","containerStatuses":[{"name":"main","image":"$ran","imageID":"$imageID"}]}}""",
    )

  private val running =
    app(
      """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"destination":{"server":"https://kubernetes.default.svc","namespace":"shop"}},
      "status":{"summary":{"images":["nginx:1.25","ghcr.io/acme/worker:2.0","postgres:17"]},"resources":[
        {"group":"apps","kind":"Deployment","namespace":"shop","name":"web"},
        {"group":"apps","kind":"Deployment","namespace":"shop","name":"worker"},
        {"group":"apps","kind":"StatefulSet","namespace":"shop","name":"db"},
        {"group":"batch","kind":"CronJob","namespace":"shop","name":"backup"},
        {"kind":"Service","namespace":"edge","name":"web"},
        {"kind":"ConfigMap","namespace":"shop","name":"web-config"}]}}"""
    )

  @Test
  fun theImagesOfAnAppCarryTheDigestsItsPodsRun() {
    val pods =
      listOf(
        // The runtime names the image in full; the manifest's name is the one shown and copied.
        pod("web-6f4cf88dd8-hlnsb", "ReplicaSet", "web-6f4cf88dd8", "nginx:1.25", "docker.io/library/nginx@${digestOf('a')}", ran = "docker.io/library/nginx:1.25"),
        pod("web-6f4cf88dd8-v9lgj", "ReplicaSet", "web-6f4cf88dd8", "nginx:1.25", "docker.io/library/nginx@${digestOf('a')}"),
        // A rollout under way: the tag moved, the new pod runs another digest.
        pod("web-7d669cd878-gfmz7", "ReplicaSet", "web-7d669cd878", "nginx:1.25", "docker.io/library/nginx@${digestOf('b')}"),
        pod("db-0", "StatefulSet", "db", "postgres:17", "docker.io/library/postgres@${digestOf('c')}"),
        pod("backup-29944351-hb2dr", "Job", "backup-29944351", "ghcr.io/restic/restic:0.18.1", "ghcr.io/restic/restic@${digestOf('d')}"),
        // Not the app's: another app's pod on the same image, a pod that has not pulled yet.
        pod("webhook-5c97c8978b-8gmqh", "ReplicaSet", "webhook-5c97c8978b", "nginx:1.25", "docker.io/library/nginx@${digestOf('e')}"),
        pod("db-1", "StatefulSet", "db", "postgres:17", ""),
      )
    assertEquals(
      listOf(
        "ghcr.io/acme/worker:2.0",
        "ghcr.io/restic/restic:0.18.1@${digestOf('d')}",
        "nginx:1.25@${digestOf('a')}",
        "nginx:1.25@${digestOf('b')}",
        "postgres:17@${digestOf('c')}",
      ),
      Argo.images(running, pods).map { it.reference },
    )
    assertEquals(listOf("ghcr.io/acme/worker:2.0", "nginx:1.25", "postgres:17"), Argo.images(running, emptyList()).map { it.reference })
  }

  @Test
  fun anImageTheManifestPinsShowsOnceWhateverItsNodesReport() {
    val pinned = "ghcr.io/acme/worker@${digestOf('f')}"
    val pods =
      listOf(
        // A node that also pulled the image by its tag reports the digest of its index.
        pod("worker-55dbdbbf89-lm2zp", "ReplicaSet", "worker-55dbdbbf89", pinned, "ghcr.io/acme/worker@${digestOf('f')}"),
        pod("worker-55dbdbbf89-q9bg6", "ReplicaSet", "worker-55dbdbbf89", pinned, "ghcr.io/acme/worker@${digestOf('0')}"),
      )
    assertEquals(listOf(ArgoImage(pinned, null)), Argo.images(running, pods).filter { it.image == pinned })
  }

  @Test
  fun aPodThatEndedTellsADigestOnlyForAnImageNoLivePodRuns() {
    val pods =
      listOf(
        pod("web-6f4cf88dd8-hlnsb", "ReplicaSet", "web-6f4cf88dd8", "nginx:1.25", "docker.io/library/nginx@${digestOf('a')}"),
        // Evicted before the tag moved.
        pod("web-6f4cf88dd8-x2x2x", "ReplicaSet", "web-6f4cf88dd8", "nginx:1.25", "docker.io/library/nginx@${digestOf('9')}", phase = "Failed"),
        // The only pods of the CronJob's image are of Jobs that ended.
        pod("backup-29944351-hb2dr", "Job", "backup-29944351", "ghcr.io/restic/restic:0.18.1", "ghcr.io/restic/restic@${digestOf('d')}", phase = "Succeeded"),
      )
    assertEquals(
      listOf("ghcr.io/acme/worker:2.0", "ghcr.io/restic/restic:0.18.1@${digestOf('d')}", "nginx:1.25@${digestOf('a')}", "postgres:17"),
      Argo.images(running, pods).map { it.reference },
    )
    // A new pod still pulls the image: the digest an ended pod ran may no longer be the one.
    val pulling =
      listOf(
        pod("db-0", "StatefulSet", "db", "postgres:17", ""),
        pod("db-1", "StatefulSet", "db", "postgres:17", "docker.io/library/postgres@${digestOf('c')}", phase = "Failed"),
      )
    assertEquals(listOf(ArgoImage("postgres:17", null)), Argo.images(running, pulling).filter { it.image == "postgres:17" })
  }

  @Test
  fun podsAreReadWhereTheAppRunsWorkloadsOnThisCluster() {
    assertEquals(listOf("shop"), Argo.podNamespaces(running))
    val remote = running.copy(spec = running.spec.copy(destination = ArgoDestination(server = "https://edge.example:6443", namespace = "shop")))
    assertEquals(emptyList<String>(), Argo.podNamespaces(remote))
    val named = running.copy(spec = running.spec.copy(destination = ArgoDestination(name = "in-cluster", namespace = "shop")))
    assertEquals(listOf("shop"), Argo.podNamespaces(named))
  }

  @Test
  fun theHeadlineOfAnAppIsBrokenWhenDegradedALookWhenOutOfSyncAndARingWhileProgressing() {
    assertEquals(PageHealth.FAIL, Argo.pageHealth(named("a", "p", "Synced", "Degraded")))
    assertEquals(PageHealth.WARN, Argo.pageHealth(named("a", "p", "OutOfSync", "Healthy")))
    assertEquals(PageHealth.PENDING, Argo.pageHealth(named("a", "p", "Synced", "Progressing")))
    assertNull(Argo.pageHealth(named("a", "p", "Synced", "Healthy")))
    // An error condition is told by a red notice: the headline is red too, whatever the app's states.
    assertEquals(PageHealth.FAIL, Argo.pageHealth(unreadable))
  }
}
