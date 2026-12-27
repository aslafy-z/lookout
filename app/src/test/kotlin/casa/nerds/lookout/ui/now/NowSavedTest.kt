package casa.nerds.lookout.ui.now

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.TalosRead
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.SavedOwner
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowSavedTest {
  private val full = AttentionItem.VolumeFilling("media", "data", 93, null, 93, 100, listOf("db-0"))

  /** A cold start on a snapshot of 14:02 with a nearly full volume and three etcd members. */
  private val snapshot =
    NowUiState.Ready("lab", "https://10.5.0.2:6443", core = emptyList(), volumes = listOf(full), summary = NowSummary(etcdMembers = 3), savedAt = SAVED, saved = NowPart.all)

  @Test
  fun aStateIsOfTheClusterItWasReadFromAndNoNamesake() {
    fun stored(file: String) = StoredCluster(file, "lab", server = "https://10.5.0.2:6443", problem = null)
    val admin = snapshot.copy(key = stored("admin").key)
    assertTrue(admin.isOf(stored("admin")))
    assertFalse("the same context of the same server, with other credentials", admin.isOf(stored("viewer")))
  }

  @Test
  fun aSnapshotShownWhileTheClusterFailsIsNotNow() {
    assertNull(snapshot.notReadSince)
    assertEquals(SAVED, snapshot.copy(problem = ReadFailure.of(java.net.ConnectException("refused"))).notReadSince)
  }

  @Test
  fun whatWasReadInThisRunIsNotNowOnceTheClusterFails() {
    val live = snapshot.assessed(emptyList(), READ, failedMeanwhile = false)
    assertNull(live.notReadSince)
    assertEquals(READ, live.copy(problem = ReadFailure.of(java.net.ConnectException("refused"))).notReadSince)
  }

  @Test
  fun whatTheAppReadBeforeKeepsItsTimeUntilItIsReadAgain() {
    val held = snapshot.copy(appReadAt = READ - 1).assessed(emptyList(), READ, failedMeanwhile = false)
    assertEquals("the volume is still the one of the snapshot", READ - 1, held.heldSince)
    assertNull(held.copy(volumes = emptyList()).read(NowPart.OfCluster.VOLUMES).heldSince)
    assertNull("the other parts have nothing to tell", held.copy(volumes = emptyList()).heldSince)
  }

  @Test
  fun aColdStartKeepsTheSavedPartsUntilTheirReadsAnswer() {
    val live = snapshot.assessed(emptyList(), READ, failedMeanwhile = false)
    assertEquals(listOf<AttentionItem>(full), live.volumes)
    assertEquals(3, live.summary.etcdMembers)
    assertNull(live.savedAt)
  }

  @Test
  fun backFromAFailureWhatAWatchedListSavedGoesUntilItAnswers() {
    val stuck = listOf(AttentionItem.StuckNamespace("old-shop", "2026-12-24T10:00:00Z"))
    ClusterWatch.entries.forEach { watch ->
      val cold = snapshot.copy(watches = mapOf(watch to stuck))
      assertEquals(stuck, cold.assessed(emptyList(), READ, failedMeanwhile = false).watches[watch])
      assertNull(cold.assessed(emptyList(), READ, failedMeanwhile = true).watches[watch])
      assertEquals(stuck, cold.read(NowPart.OfWatch(watch)).assessed(emptyList(), READ, failedMeanwhile = true).watches[watch])
    }
  }

  @Test
  fun backFromAFailureTheSavedPartsNotReadSinceGo() {
    val etcdRead = snapshot.copy(summary = NowSummary(etcdMembers = 2)).read(NowPart.OfTalos(TalosRead.ETCD))
    val back = etcdRead.assessed(emptyList(), READ, failedMeanwhile = true)
    assertTrue(back.volumes.isEmpty())
    // etcd answered through Talos meanwhile: what it told stays.
    assertEquals(2, back.summary.etcdMembers)
    assertTrue(back.saved.isEmpty())
  }

  @Test
  fun backFromAFailureWhatAModuleToldGoesUnlessItWasReadAgain() {
    val failing = listOf(AttentionItem.OfModule(IntegrationKind.CROSSPLANE, "Website", "platform.example.com", "web", "blog", raw("not ready"), failing = true, Reason.FAILING))
    val cold = snapshot.copy(modules = IntegrationModules.all.associate { it.kind to failing }, summary = NowSummary(firingAlerts = 4, criticalAlerts = 2))
    val back = cold.read(NowPart.OfModule(IntegrationKind.CROSSPLANE)).assessed(emptyList(), READ, failedMeanwhile = true)
    assertEquals(mapOf(IntegrationKind.CROSSPLANE to failing), back.modules)
    assertNull(back.summary.firingAlerts)
    assertEquals(0, back.summary.criticalAlerts)
    assertEquals(4, cold.read(NowPart.ALERTS).assessed(emptyList(), READ, failedMeanwhile = true).summary.firingAlerts)
  }

  @Test
  fun aSnapshotKeepsTheTilesItHoldsAReadingFor() {
    val tiles = snapshot.withSavedTiles()
    assertTrue(tiles.etcd != null)
    assertFalse("nothing read, no tile", NowUiState.Ready("lab", "https://10.5.0.2:6443").withSavedTiles().etcd != null)
    assertTrue("etcd waits for the nodes, not the integrations", snapshot.copy(integrationsFound = true).withSavedTiles().etcd != null)
  }

  private companion object {
    const val SAVED = 1_000_000L
    const val READ = 2_000_000L
  }

  @Test
  fun aFailingWorkloadNamesItsSavedOwnerUntilArgoCdIsReadAgain() {
    val web = WorkloadRef("Deployment", "shop", "web")
    val failing = AttentionItem.FailingWorkload(web, "CrashLoopBackOff", 4, emptyList())
    val app = ObjectKey("Application", "argocd", "shop", Argo.GROUP)
    val owner = IntegrationModules.ownerAt(app)!!
    val read = NowUiState.Ready("lab", "https://10.5.0.2:6443", core = listOf(failing), owners = mapOf(web to owner, WorkloadRef("Deployment", "shop", "fine") to owner))
    assertEquals("only the failing workloads' owners are kept", listOf(SavedOwner(web, app)), read.ownersToSave())
    val cold = snapshot.copy(core = listOf(failing), savedOwners = mapOf(web to owner))
    assertEquals(owner, cold.withSavedOwners().owners[web])
    assertTrue("read again: the apps say", cold.read(NowPart.OfModule(IntegrationKind.ARGO_CD)).withSavedOwners().owners.isEmpty())
    assertTrue("Argo CD found gone", cold.copy(integrationsFound = true).withSavedOwners().owners.isEmpty())
    assertEquals("found again: it stands until the apps are read", owner, cold.copy(integrationsFound = true, modulesOn = setOf(IntegrationKind.ARGO_CD)).withSavedOwners().owners[web])
  }

  @Test
  fun aSaveBeforeArgoCdAnswersAgainKeepsTheSnapshotsOwners() {
    val web = WorkloadRef("Deployment", "shop", "web")
    val failing = AttentionItem.FailingWorkload(web, "CrashLoopBackOff", 4, emptyList())
    val app = ObjectKey("Application", "argocd", "shop", Argo.GROUP)
    val owner = IntegrationModules.ownerAt(app)!!
    val cold = NowUiState.Ready("lab", "https://10.5.0.2:6443", core = listOf(failing), savedOwners = mapOf(web to owner), savedAt = 1_000_000L, saved = NowPart.all)
    val coreRead = cold.assessed(listOf(failing), 2_000_000L, failedMeanwhile = false)
    assertEquals(listOf(SavedOwner(web, app)), coreRead.ownersToSave())
    assertTrue("read again without an owner: none kept", coreRead.read(NowPart.OfModule(IntegrationKind.ARGO_CD)).ownersToSave().isEmpty())
  }

  @Test
  fun aPodsTableLineKeepsTheSchedulersMessageShownUntilThePodIsReadWhole() {
    val frigate = WorkloadRef("Deployment", "home", "frigate")
    val said = AttentionItem.Unschedulable(frigate, "0/6 nodes are available: 6 node(s) didn't match Pod's node affinity/selector.", emptyList(), asked = raw("disktype=ssd"))
    val cold = NowUiState.Ready("lab", "https://10.5.0.2:6443", core = listOf(said), savedAt = 1_000_000L, saved = NowPart.all)
    val lines = cold.assessed(listOf(said.copy(message = null, asked = null)), 2_000_000L, failedMeanwhile = false)
    assertEquals("the table lines", listOf(said), lines.core)
    val whole = lines.assessed(listOf(said.copy(message = "0/6 nodes are available: 6 Insufficient memory.", asked = null)), 2_001_000L, failedMeanwhile = false)
    assertEquals("the pod read whole", "0/6 nodes are available: 6 Insufficient memory.", (whole.core?.single() as AttentionItem.Unschedulable).message)
    val other = AttentionItem.Unschedulable(WorkloadRef("Deployment", "home", "other"), null, emptyList())
    assertEquals("another workload has nothing to keep", listOf(other), whole.assessed(listOf(other), 2_002_000L, failedMeanwhile = false).core)
  }

  @Test
  fun aPodsTableLineKeepsTheSchedulerThatHasNotLookedAtIt() {
    val unseen = AttentionItem.Unschedulable(WorkloadRef("Deployment", "home", "frigate"), null, emptyList(), unseen = "volcano")
    val shown = NowUiState.Ready("lab", "https://10.5.0.2:6443", core = listOf(unseen), readAt = 1_000_000L)
    assertEquals(listOf(unseen), shown.assessed(listOf(unseen.copy(unseen = null)), 2_000_000L, failedMeanwhile = false).core)
    val looked = unseen.copy(message = "0/6 nodes are available: 6 Insufficient cpu.", unseen = null)
    assertEquals(listOf(looked), shown.assessed(listOf(looked), 2_000_000L, failedMeanwhile = false).core)
  }

  @Test
  fun aReplacedPodDoesNotKeepTheMessageOfThePodBefore() {
    val frigate = WorkloadRef("Deployment", "home", "frigate")
    val old = KubePod(PodMeta(name = "frigate-6d9f-abcde", namespace = "home"))
    val replaced = KubePod(PodMeta(name = "frigate-7c41-fghij", namespace = "home"))
    val said = AttentionItem.Unschedulable(frigate, "0/6 nodes are available: 6 Insufficient cpu.", listOf(old))
    val shown = NowUiState.Ready("lab", "https://10.5.0.2:6443", core = listOf(said), readAt = 1_000_000L)
    val next = shown.assessed(listOf(AttentionItem.Unschedulable(frigate, null, listOf(replaced))), 2_000_000L, failedMeanwhile = false)
    assertNull((next.core?.single() as AttentionItem.Unschedulable).message)
  }
}
