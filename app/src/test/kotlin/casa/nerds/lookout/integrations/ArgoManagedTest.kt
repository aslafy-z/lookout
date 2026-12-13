package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedKind
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ArgoManagedTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun app(text: String) = json.decodeFromString(ArgoApp.serializer(), text)

  private val shop =
    app(
      """{"metadata":{"name":"shop","namespace":"argocd"},
      "status":{"sync":{"status":"OutOfSync"},"health":{"status":"Degraded"},
        "resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"worker","status":"Synced","health":{"status":"Progressing","message":"Waiting for rollout"}},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"OutOfSync","health":{"status":"Degraded","message":"exceeded its progress deadline"}},
          {"kind":"Service","namespace":"shop","name":"web","status":"OutOfSync","health":{"status":"Healthy"}},
          {"kind":"ConfigMap","namespace":"shop","name":"old","status":"OutOfSync","requiresPruning":true},
          {"kind":"Namespace","name":"shop","status":"Synced"}],
        "operationState":{"phase":"Failed","syncResult":{"resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced","message":"unchanged"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"migrate","status":"Synced","message":"Job has reached the specified backoff limit","hookType":"PreSync","hookPhase":"Failed"},
          {"group":"apps","kind":"Deployment","namespace":"shop","name":"web","status":"SyncFailed","message":"field is immutable"}]}}}}"""
    )

  private val managed = ArgoManaged.of(shop, Argo.view(shop))

  @Test
  fun resourcesAndTheLastSyncAreOneListWorstFirst() {
    // Failing (by kind), then out of sync, then under way, then the rest.
    assertEquals(listOf("web", "migrate", "old", "web", "worker", "web-config", "shop"), managed.rows.map { it.name })
    assertEquals(listOf("Deployment", "Job", "ConfigMap", "Service", "Deployment", "ConfigMap", "Namespace"), managed.rows.map { it.kind })
    assertEquals(listOf(RowHealth.FAIL, RowHealth.FAIL, RowHealth.WARN, RowHealth.WARN, RowHealth.PENDING, RowHealth.OK, RowHealth.OK), managed.rows.map { it.health })
  }

  @Test
  fun aFailedSyncSaysWhyOverTheHealthMessage() {
    val web = managed.rows.first()
    assertEquals(listOf("OutOfSync", "Degraded", "Failed last sync"), web.states.map { it.en() })
    assertEquals("field is immutable", web.message?.en())
    assertEquals(setOf(ManagedFilter.LOOK, ManagedFilter.OUT_OF_SYNC, ManagedFilter.SYNC_FAILED), web.tags)
    assertEquals(ObjectKey("Deployment", "shop", "web", "apps"), web.target)
  }

  @Test
  fun aHookThatIsNoResourceGetsItsOwnRowOutOfTheCount() {
    val hook = managed.rows.single { it.kind == "Job" }
    assertEquals(listOf("PreSync hook", "Failed"), hook.states.map { it.en() })
    assertEquals("Job has reached the specified backoff limit", hook.message?.en())
    assertEquals(setOf(ManagedFilter.HOOKS, ManagedFilter.SYNC_FAILED), hook.tags)
    assertEquals(6, managed.owned.size)
    assertEquals(listOf("migrate"), managed.shown(ManagedFilter.HOOKS).map { it.name })
  }

  private val hooked =
    app(
      """{"metadata":{"name":"hooked","namespace":"argocd"},
      "status":{"sync":{"status":"Synced"},"health":{"status":"Healthy"},
        "resources":[
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"migrate","hook":true,"health":{"status":"Healthy"}}],
        "operationState":{"phase":"Failed","syncResult":{"resources":[
          {"group":"batch","kind":"Job","namespace":"shop","name":"notify","status":"Synced","hookType":"PreSync","hookPhase":"Succeeded","syncPhase":"PreSync"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"notify","status":"Synced","message":"Job has reached the specified backoff limit","hookType":"PostSync","hookPhase":"Failed","syncPhase":"PostSync"},
          {"group":"batch","kind":"Job","namespace":"shop","name":"migrate","status":"Synced","hookType":"PreSync","hookPhase":"Succeeded","syncPhase":"PreSync"},
          {"kind":"ConfigMap","namespace":"shop","name":"gone","status":"Pruned","message":"pruned"},
          {"kind":"ConfigMap","namespace":"shop","name":"web-config","status":"Synced","message":"unchanged"}]}}}}"""
    )

  @Test
  fun aHookOfTwoPhasesIsOneRowWithItsWorstRun() {
    val m = ArgoManaged.of(hooked, Argo.view(hooked))
    // One row per object: the keys of the list stay unique.
    assertEquals(m.rows.size, m.rows.map { it.id }.toSet().size)
    val notify = m.rows.single { it.name == "notify" }
    assertEquals(listOf("PreSync, PostSync hook", "Failed"), notify.states.map { it.en() })
    assertEquals("Job has reached the specified backoff limit", notify.message?.en())
    assertEquals(RowHealth.FAIL, notify.health)
  }

  @Test
  fun onlyManagedResourcesAreCountedAndPrunedResultsLeave() {
    val m = ArgoManaged.of(hooked, Argo.view(hooked))
    // The hook Argo CD lists among the resources is the hook row, not a resource.
    assertEquals(listOf("web-config"), m.owned.map { it.name })
    assertEquals(listOf("notify", "migrate"), m.shown(ManagedFilter.HOOKS).map { it.name })
    assertEquals(listOf("PreSync hook", "Succeeded"), m.rows.single { it.name == "migrate" }.states.map { it.en() })
    assertEquals(null, m.rows.firstOrNull { it.name == "gone" })
    assertEquals(mapOf(ManagedFilter.ALL to 1, ManagedFilter.LOOK to 0, ManagedFilter.OUT_OF_SYNC to 0, ManagedFilter.SYNC_FAILED to 1, ManagedFilter.HOOKS to 2, ManagedFilter.ORPHANED to 0), m.counts)
  }

  @Test
  fun aHealthyRowSaysNothingAndAClusterWideOneHasNoNamespace() {
    val config = managed.rows.single { it.name == "web-config" }
    assertEquals(emptyList<String>(), config.states.map { it.en() })
    assertEquals(null, config.message)
    assertEquals(null, managed.rows.single { it.kind == "Namespace" }.namespace)
    assertEquals(listOf("To prune"), managed.rows.single { it.name == "old" }.states.drop(1).map { it.en() })
  }

  @Test
  fun filtersCountTheirRowsAndOnlyThoseThatKeepOneGetAChip() {
    assertEquals(mapOf(ManagedFilter.ALL to 6, ManagedFilter.LOOK to 3, ManagedFilter.OUT_OF_SYNC to 3, ManagedFilter.SYNC_FAILED to 2, ManagedFilter.HOOKS to 1, ManagedFilter.ORPHANED to 0), managed.counts)
    assertEquals(ManagedFilter.entries - ManagedFilter.ORPHANED, managed.filters)
    assertEquals(listOf(ManagedKind("", "ConfigMap") to 2, ManagedKind("apps", "Deployment") to 2, ManagedKind("", "Namespace") to 1, ManagedKind("", "Service") to 1), managed.kinds(ManagedFilter.ALL))
    assertEquals(listOf("web", "worker"), managed.shown(ManagedFilter.ALL, ManagedKind("apps", "Deployment")).map { it.name })
    val synced = app("""{"metadata":{"name":"ok"},"status":{"resources":[{"kind":"ConfigMap","namespace":"a","name":"b","status":"Synced"}]}}""")
    assertEquals(listOf(ManagedFilter.ALL), ArgoManaged.of(synced, Argo.view(synced)).filters)
  }

  @Test
  fun chipCountsFollowTheKindChosen() {
    val deployments = ManagedKind("apps", "Deployment")
    assertEquals(1, managed.count(ManagedFilter.OUT_OF_SYNC, deployments))
    assertEquals(2, managed.count(ManagedFilter.ALL, deployments))
    assertEquals(0, managed.count(ManagedFilter.HOOKS, deployments))
    assertEquals(3, managed.count(ManagedFilter.OUT_OF_SYNC, null))
  }

  @Test
  fun kindsOfTheSameNameInTwoGroupsStayApart() {
    val two =
      app(
        """{"metadata":{"name":"two"},"status":{"resources":[
          {"kind":"Service","namespace":"a","name":"web","status":"Synced"},
          {"group":"serving.knative.dev","kind":"Service","namespace":"a","name":"web","status":"Synced"}]}}"""
      )
    val m = ArgoManaged.of(two, Argo.view(two))
    assertEquals(listOf(ManagedKind("", "Service") to 1, ManagedKind("serving.knative.dev", "Service") to 1), m.kinds(ManagedFilter.ALL))
    assertEquals(listOf("serving.knative.dev"), m.shown(ManagedFilter.ALL, ManagedKind("serving.knative.dev", "Service")).map { it.group })
  }

  @Test
  fun rowsCopyAsTabSeparatedLines() {
    assertEquals("Deployment\tshop\tweb\tOutOfSync\tDegraded\tFailed last sync\tfield is immutable", Managed.text(managed.rows.take(1)) { it.en() })
    assertEquals("Namespace\t\tshop", Managed.text(managed.rows.takeLast(1)) { it.en() })
  }

  private val warned =
    app(
      """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"project":"homelab","destination":{"server":"https://kubernetes.default.svc","namespace":"shop"}},
      "status":{"conditions":[{"type":"OrphanedResourceWarning","message":"Application has 3 orphaned resources"}],
        "resources":[{"kind":"Service","namespace":"shop","name":"web","status":"Synced"}]}}"""
    )

  private val other =
    app("""{"metadata":{"name":"cache","namespace":"argocd"},"status":{"resources":[{"kind":"Service","namespace":"shop","name":"cache"}]}}""")

  private val index =
    listOf(
      IndexedObject("Service", "shop", "web"),
      IndexedObject("Service", "shop", "cache"),
      IndexedObject("Secret", "shop", "leftover"),
      IndexedObject("Secret", "shop", "sh.helm.release.v1.kuma.v3"),
      IndexedObject("Deployment", "shop", "kuma", group = "apps"),
      IndexedObject("ConfigMap", "shop", "kube-root-ca.crt"),
      IndexedObject("ServiceAccount", "shop", "default"),
      IndexedObject("ReplicaSet", "shop", "kuma-6f4cf88dd8", group = "apps", owners = listOf("u1")),
      IndexedObject("ConfigMap", "shop", "owned", owners = listOf("u2")),
      IndexedObject("Secret", "edge", "elsewhere"),
    )

  @Test
  fun orphansAreTopLevelObjectsOfTheNamespaceNoAppManages() {
    val found = ArgoManaged.orphans(warned, listOf(warned, other), index, emptyList())
    assertEquals(listOf("leftover", "sh.helm.release.v1.kuma.v3", "kuma"), found.map { it.name })
    // The project's ignore list: a name glob, a kind in a group.
    val ignore = listOf(OrphanIgnore("", "Secret", "sh.helm.release.*"), OrphanIgnore("apps", "Deployment", ""))
    assertEquals(listOf("leftover"), ArgoManaged.orphans(warned, listOf(warned, other), index, ignore).map { it.name })
    // An app that deploys to another cluster has none Lookout can read.
    val remote = warned.copy(spec = warned.spec.copy(destination = ArgoDestination(server = "https://edge.example:6443", namespace = "shop")))
    assertEquals(emptyList<IndexedObject>(), ArgoManaged.orphans(remote, listOf(remote), index, emptyList()))
  }

  @Test
  fun orphansAreTheirOwnFilterOutOfAllWithArgoCdsCount() {
    val m = ArgoManaged.of(warned, Argo.view(warned), ArgoManaged.orphans(warned, listOf(warned, other), index, emptyList()))
    assertEquals(listOf("web"), m.shown(ManagedFilter.ALL).map { it.name })
    assertEquals(1, m.counts[ManagedFilter.ALL])
    assertEquals(3, m.counts[ManagedFilter.ORPHANED])
    assertEquals(0, m.look)
    assertEquals(listOf("Orphaned"), m.shown(ManagedFilter.ORPHANED).first().states.map { it.en() })
    assertEquals(3, m.reportedOrphans)
    assertEquals(true, m.orphansAgree)
    // Lookout finds another count than Argo CD's: the tab says so.
    assertEquals(false, ArgoManaged.of(warned, Argo.view(warned), emptyList()).orphansAgree)
    assertEquals(true, ArgoManaged.warnsOfOrphans(warned))
    assertEquals(false, ArgoManaged.warnsOfOrphans(shop))
  }
}
