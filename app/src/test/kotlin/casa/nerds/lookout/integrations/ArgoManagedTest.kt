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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    assertEquals(mapOf(ManagedFilter.ALL to 1, ManagedFilter.LOOK to 0, ManagedFilter.OUT_OF_SYNC to 0, ManagedFilter.SYNC_FAILED to 1, ManagedFilter.CHANGED to 0, ManagedFilter.HOOKS to 2, ManagedFilter.ORPHANED to 0), m.counts)
  }

  @Test
  fun whatTheLastSyncChangedIsAFilter() {
    fun result(kind: String, name: String, message: String, more: String = "") = """{"kind":"$kind","namespace":"shop","name":"$name","status":"Synced","message":"$message"$more}"""
    val names = listOf("made", "changed", "kept", "sent", "warned", "role", "role-kept", "tried", "tried-there", "replaced")
    val synced =
      app(
        """{"metadata":{"name":"shop"},"status":{"resources":[${names.joinToString(",") { """{"kind":"ConfigMap","namespace":"shop","name":"$it","status":"Synced"}""" }}],
        "operationState":{"phase":"Succeeded","syncResult":{"resources":[
          ${result("ConfigMap", "made", "configmap/made created")},
          ${result("ConfigMap", "changed", "configmap/changed configured")},
          ${result("ConfigMap", "kept", "configmap/kept unchanged")},
          ${result("ConfigMap", "sent", "configmap/sent serverside-applied")},
          ${result("ConfigMap", "warned", "configmap/warned configured. Warning: a field is deprecated")},
          ${result("ConfigMap", "role", "role.rbac.authorization.k8s.io/role reconciled. role.rbac.authorization.k8s.io/role configured")},
          ${result("ConfigMap", "tried", "configmap/tried configured (dry run)")},
          ${result("ConfigMap", "tried-there", "configmap/tried-there created (server dry run)")},
          ${result("ConfigMap", "replaced", "configmap/replaced replaced")},
          ${result("ConfigMap", "role-kept", "role.rbac.authorization.k8s.io/role-kept reconciled. role.rbac.authorization.k8s.io/role-kept unchanged")},
          ${result("Job", "migrate", "job.batch/migrate created", ""","hookType":"PreSync","hookPhase":"Succeeded"""")}]}}}}"""
      )
    val m = ArgoManaged.of(synced, Argo.view(synced))
    assertEquals(setOf("made", "changed", "warned", "role"), m.shown(ManagedFilter.CHANGED).map { it.name }.toSet())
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
    assertEquals(mapOf(ManagedFilter.ALL to 6, ManagedFilter.LOOK to 3, ManagedFilter.OUT_OF_SYNC to 3, ManagedFilter.SYNC_FAILED to 2, ManagedFilter.CHANGED to 0, ManagedFilter.HOOKS to 1, ManagedFilter.ORPHANED to 0), managed.counts)
    assertEquals(ManagedFilter.entries - ManagedFilter.ORPHANED - ManagedFilter.CHANGED, managed.filters)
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
  fun aPickedKindHidesTheChipsThatKeepNoneOfItButAllAndTheSelectedOne() {
    val deployments = ManagedKind("apps", "Deployment")
    assertEquals(managed.filters, managed.chips(null, ManagedFilter.ALL))
    assertEquals(managed.filters.filter { managed.count(it, deployments) > 0 || it == ManagedFilter.ALL }, managed.chips(deployments, ManagedFilter.ALL))
    assertTrue(ManagedFilter.HOOKS !in managed.chips(deployments, ManagedFilter.ALL))
    assertTrue(ManagedFilter.HOOKS in managed.chips(deployments, ManagedFilter.HOOKS))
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
      // As Search's index has them: no group for a kind Lookout knows.
      IndexedObject("Deployment", "shop", "kuma"),
      IndexedObject("ConfigMap", "shop", "kube-root-ca.crt"),
      IndexedObject("ServiceAccount", "shop", "default"),
      IndexedObject("ReplicaSet", "shop", "kuma-6f4cf88dd8", owners = listOf("u1")),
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
    // An entry without a group is the core group: Argo CD still counts the Deployment.
    assertEquals(listOf("kuma"), ArgoManaged.orphans(warned, listOf(warned, other), index, listOf(OrphanIgnore("", "Secret", ""))).map { it.name })
    assertEquals(listOf("leftover", "sh.helm.release.v1.kuma.v3", "kuma"), ArgoManaged.orphans(warned, listOf(warned, other), index, listOf(OrphanIgnore("", "Deployment", ""))).map { it.name })
    // An app that deploys to another cluster has none Lookout can read.
    val remote = warned.copy(spec = warned.spec.copy(destination = ArgoDestination(server = "https://edge.example:6443", namespace = "shop")))
    assertEquals(emptyList<IndexedObject>(), ArgoManaged.orphans(remote, listOf(remote), index, emptyList()))
  }

  @Test
  fun onlyWhatAnAppManagesOnThisClusterInTheSameGroupIsNoOrphan() {
    // Another cluster's app and a kind of the same name in another group manage nothing here.
    val remote = app("""{"metadata":{"name":"edge"},"spec":{"destination":{"server":"https://edge.example:6443","namespace":"shop"}},"status":{"resources":[{"kind":"Secret","namespace":"shop","name":"leftover"}]}}""")
    val knative = app("""{"metadata":{"name":"kn"},"spec":{"destination":{"name":"in-cluster","namespace":"shop"}},"status":{"resources":[{"group":"serving.knative.dev","kind":"Deployment","namespace":"shop","name":"kuma"}]}}""")
    assertEquals(listOf("leftover", "sh.helm.release.v1.kuma.v3", "kuma"), ArgoManaged.orphans(warned, listOf(warned, other, remote, knative), index, emptyList()).map { it.name })
    // The Service the API server keeps in default is none, as Argo CD has it.
    val inDefault = warned.copy(spec = warned.spec.copy(destination = ArgoDestination(server = "https://kubernetes.default.svc", namespace = "default")))
    assertEquals(emptyList<IndexedObject>(), ArgoManaged.orphans(inDefault, listOf(inDefault), listOf(IndexedObject("Service", "default", "kubernetes")), emptyList()))
  }

  @Test
  fun anOrphanThatIsAHookIsTheHookRowAlone() {
    val hooked = app(
      """{"metadata":{"name":"shop","namespace":"argocd"},"spec":{"destination":{"server":"https://kubernetes.default.svc","namespace":"shop"}},
      "status":{"conditions":[{"type":"OrphanedResourceWarning","message":"Application has 1 orphaned resources"}],"resources":[],
        "operationState":{"phase":"Succeeded","syncResult":{"resources":[{"kind":"ConfigMap","namespace":"shop","name":"seed","hookType":"PreSync","hookPhase":"Succeeded"}]}}}}"""
    )
    val m = ArgoManaged.of(hooked, Argo.view(hooked), ArgoOrphans(listOf(IndexedObject("ConfigMap", "shop", "seed"), IndexedObject("Secret", "shop", "leftover")), ignoresRead = true))
    assertEquals(m.rows.size, m.rows.map { it.id }.toSet().size)
    assertEquals(listOf("leftover"), m.shown(ManagedFilter.ORPHANED).map { it.name })
  }

  @Test
  fun orphansAreTheirOwnFilterOutOfAllWithArgoCdsCount() {
    val m = ArgoManaged.of(warned, Argo.view(warned), ArgoOrphans(ArgoManaged.orphans(warned, listOf(warned, other), index, emptyList()), ignoresRead = true))
    assertEquals(listOf("web"), m.shown(ManagedFilter.ALL).map { it.name })
    assertEquals(1, m.counts[ManagedFilter.ALL])
    assertEquals(3, m.counts[ManagedFilter.ORPHANED])
    assertEquals(0, m.look)
    assertFalse("the tab has their count", m.told)
    assertEquals(listOf("Orphaned"), m.shown(ManagedFilter.ORPHANED).first().states.map { it.en() })
    // A Deployment found as an orphan is of its group, as the managed ones are.
    assertEquals(ManagedKind("apps", "Deployment"), m.shown(ManagedFilter.ORPHANED).single { it.name == "kuma" }.type)
    assertEquals(3, m.reportedOrphans)
    assertEquals(null, m.orphanGap)
    // Lookout finds another count than Argo CD's: the tab says which way, and why it may be.
    val fewer = ArgoManaged.of(warned, Argo.view(warned), ArgoOrphans(emptyList(), ignoresRead = true))
    assertEquals("Argo CD counts 3. It also reads kinds Lookout does not read here.", fewer.orphanGap?.en())
    val four = ArgoOrphans(listOf("a", "b", "c", "d").map { IndexedObject("Secret", "shop", it) }, ignoresRead = true)
    assertEquals("Argo CD counts 3. Its settings can leave out more, such as resource exclusions.", ArgoManaged.of(warned, Argo.view(warned), four).orphanGap?.en())
    assertEquals("Argo CD counts 3. Lookout could not read the project's ignore list.", ArgoManaged.of(warned, Argo.view(warned), four.copy(ignoresRead = false)).orphanGap?.en())
    assertEquals(true, ArgoManaged.warnsOfOrphans(warned))
    assertEquals(false, ArgoManaged.warnsOfOrphans(shop))
  }
}
