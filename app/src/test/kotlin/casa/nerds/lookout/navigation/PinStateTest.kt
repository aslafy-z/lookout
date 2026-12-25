package casa.nerds.lookout.navigation

import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.CloudNativePgModule
import casa.nerds.lookout.integrations.FluxModule
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.AlertInstance
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.NowList
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.talos.DiskFault
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.now.NowPart
import org.junit.Assert.assertEquals
import org.junit.Test

class PinStateTest {

  private val crash = AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", "immich"), "CrashLoopBackOff", 6, listOf(KubePod(PodMeta(name = "immich-1", namespace = "media"))))
  private val expiring = CertManagerModule.item("home", "mqtt", raw("Expires in 2 d"), failing = false)
  private val cordoned = AttentionItem.NodeCordoned("worker-2", "2026-12-07T16:30:00Z")
  private val database = CloudNativePgModule.item("databases", "pg", raw("1 of 3 ready"), failing = true)
  private val alert = AttentionItem.Alert("VolumeFillingUp", listOf(AlertInstance("a1", target = Subject("PersistentVolumeClaim", "logs", "data"))))

  private fun list(vararg items: AttentionItem) = NowList(items.map { AttentionEntry.One(it) }, emptyList(), items.size)

  private val now = list(crash, expiring, cordoned, database, alert)

  private fun pin(kind: String, namespace: String?, name: String, group: String? = null, list: NowList? = now, read: Set<NowPart> = NowPart.all) = PinState.of(ObjectKey(kind, namespace, name, group), list, read = read)

  @Test
  fun anObjectHasTheStateOfItsItem() {
    assertEquals(PinState.FAIL, pin("Deployment", "media", "immich"))
    assertEquals("a pod of the workload too", PinState.FAIL, pin("Pod", "media", "immich-1"))
    assertEquals(PinState.LOOK, pin("Certificate", "home", "mqtt", "cert-manager.io"))
    assertEquals(PinState.LOOK, pin("Node", null, "worker-2"))
    assertEquals("what an alert is about", PinState.FAIL, pin("PersistentVolumeClaim", "logs", "data"))
    assertEquals(PinState.CALM, pin("Deployment", "home", "immich"))
    assertEquals(PinState.CALM, pin("Node", null, "worker-1"))
  }

  @Test
  fun anAlertOfTheNodeExporterIsAboutItsMachine() {
    val disk = list(AttentionItem.Alert("NodeFilesystemAlmostOutOfSpace", listOf(AlertInstance("a2", target = Subject("Pod", "monitoring", "node-exporter-1"), machine = "10.7.0.21"))))
    assertEquals(PinState.FAIL, PinState.of(ObjectKey("Node", null, "worker-1"), disk, setOf("worker-1", "10.7.0.21"), read = NowPart.all))
    assertEquals(PinState.CALM, PinState.of(ObjectKey("Node", null, "worker-2"), disk, setOf("worker-2", "10.7.0.22"), read = NowPart.all))
    assertEquals("the pod that measured it is fine", PinState.CALM, PinState.of(ObjectKey("Namespace", null, "monitoring"), disk, read = NowPart.all))
  }

  @Test
  fun aMachineAmberInMachinesIsAmberAsAPin() {
    val pin = ObjectKey("Node", null, "worker-1")
    assertEquals(PinState.LOOK, PinState.of(pin, now, look = true, read = emptySet()))
    assertEquals("not ready is worse", PinState.FAIL, PinState.of(pin, list(AttentionItem.Alert("NodeDown", listOf(AlertInstance("a3", target = Subject("Node", "", "worker-1"))))), look = true, read = emptySet()))
  }

  @Test
  fun anObjectNoLongerInTheClusterIsGoneUnlessNowStillListsIt() {
    fun gone(kind: String, namespace: String?, name: String, list: NowList? = now) = PinState.of(ObjectKey(kind, namespace, name), list, read = NowPart.all, gone = true)
    assertEquals(PinState.GONE, gone("Deployment", "home", "immich"))
    assertEquals("a kind Now does not watch", PinState.GONE, gone("Secret", "home", "token"))
    assertEquals("before Now is read", PinState.GONE, gone("Secret", "home", "token", list = null))
    assertEquals(PinState.FAIL, gone("Deployment", "media", "immich"))
  }

  @Test
  fun anObjectOfARefusedListIsNotKnownToBeFine() {
    fun state(key: ObjectKey, refused: Set<Listed>, namespaces: List<String> = emptyList(), inPart: Set<Listed> = emptySet()) =
      PinState.of(key, now, read = NowPart.all, access = AccessView(everyNamespace = namespaces.isEmpty(), namespaces = namespaces, nodes = true, refused = refused, inPart = inPart))
    val certificates = Listed("cert-manager.io", "certificates")
    val web = ObjectKey("Certificate", "home", "web", "cert-manager.io")
    assertEquals(PinState.CALM, state(web, emptySet()))
    assertEquals(PinState.UNKNOWN, state(web, setOf(certificates)))
    assertEquals("another list", PinState.CALM, state(web, setOf(Listed("cert-manager.io", "issuers"))))
    assertEquals("read in its namespace", PinState.CALM, state(web, setOf(certificates), listOf("home")))
    assertEquals("refused there too", PinState.UNKNOWN, state(web, setOf(certificates), listOf("home"), setOf(certificates)))
    assertEquals("another namespace is read", PinState.UNKNOWN, state(web, setOf(certificates), listOf("media")))
    assertEquals("what is listed is told", PinState.LOOK, state(ObjectKey("Certificate", "home", "mqtt", "cert-manager.io"), setOf(certificates)))
    assertEquals(PinState.UNKNOWN, state(ObjectKey("Deployment", "home", "web"), setOf(Listed("apps", "deployments"))))
    assertEquals("the pods of a namespace", PinState.CALM, state(ObjectKey("Namespace", null, "argocd"), setOf(Listed.PODS), listOf("argocd")))
    assertEquals(PinState.UNKNOWN, state(ObjectKey("Namespace", null, "argocd"), setOf(Listed.PODS), listOf("media")))
  }

  /** Each kind a module watches is found in one of the lists it reads, by its plural. */
  @Test
  fun eachWatchedKindIsInAListItsModuleReads() {
    val without =
      IntegrationModules.all.flatMap { m ->
        m.watched.flatMap { (group, kinds) -> kinds.map { ObjectKey(it, "home", "web", group) } }
          .filter { key -> m.lists.any { it.group == key.group } && PinState.of(key, list(), read = NowPart.all, access = AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true, refused = m.lists)) != PinState.UNKNOWN }
          .map { "${it.group}/${it.kind}" }
      }
    assertEquals(emptyList<String>(), without)
  }

  @Test
  fun aNamespaceHasTheWorstOfWhatIsInIt() {
    assertEquals(PinState.FAIL, pin("Namespace", null, "media"))
    assertEquals(PinState.LOOK, pin("Namespace", null, "home"))
    assertEquals(PinState.FAIL, pin("Namespace", null, "home", list = list(expiring, crash.copy(workload = WorkloadRef("Deployment", "home", "web")))))
    assertEquals(PinState.CALM, pin("Namespace", null, "argocd"))
  }

  @Test
  fun aKindOfAnotherGroupWithTheSameNameIsNotIt() {
    assertEquals(PinState.FAIL, pin("Cluster", "databases", "pg", "postgresql.cnpg.io"))
    assertEquals(PinState.UNKNOWN, pin("Cluster", "databases", "pg", "cluster.x-k8s.io"))
  }

  @Test
  fun whatNowDoesNotWatchOrHasNotReadSaysNothing() {
    assertEquals(PinState.UNKNOWN, pin("Secret", "media", "token"))
    assertEquals(PinState.UNKNOWN, pin("TCPRoute", "media", "mqtt", "gateway.networking.k8s.io"))
    assertEquals("its routes over HTTP are read", PinState.CALM, pin("HTTPRoute", "media", "immich", "gateway.networking.k8s.io"))
    assertEquals(PinState.UNKNOWN, pin("Namespace", null, "media", list = null))
  }

  @Test
  fun aSnoozedItemIsToldByNoPin() {
    assertEquals(PinState.CALM, pin("Namespace", null, "media", list = NowList(emptyList(), emptyList(), 0)))
    // Similar items are one row of the list, and each still tells its pin.
    val group = AttentionEntry.Group("failing", "crash", listOf(crash, crash.copy(workload = WorkloadRef("Deployment", "media", "radarr"))))
    assertEquals(PinState.FAIL, pin("Deployment", "media", "radarr", list = NowList(listOf(group), emptyList(), 2)))
  }

  @Test
  fun aTalosMachineIsKnownByItsNameNotItsAddress() {
    val items =
      listOf(
        TalosItem.Services("cp-1", "10.7.0.11", listOf("etcd")),
        TalosItem.Time("cp-1", "10.7.0.11", null),
        TalosItem.Disk("cp-1", "10.7.0.11", listOf(DiskFault("sda"))),
        TalosItem.Stage("cp-1", "10.7.0.11", "upgrading", "2026-12-07T16:30:00Z"),
      )
    items.forEach { assertEquals("$it", PinState.LOOK, pin("Node", null, "cp-1", list = list(it))) }
  }

  @Test
  fun whatStoppedAtAFluxSourceIsToldByItsSource() {
    val source = FluxModule.item("GitRepository", "flux-system", "homelab", raw("authentication required"), failing = true).copy(holds = 2, standsFor = listOf(Subject("Kustomization", "flux-system", "apps")))
    fun state(name: String) = pin("Kustomization", "flux-system", name, "kustomize.toolkit.fluxcd.io", list(source))
    assertEquals(PinState.FAIL, state("apps"))
    assertEquals("one that only gets no change", PinState.CALM, state("infra"))
  }

  @Test
  fun aKindNowReadsNothingOfOrCouldNotReadSaysNothing() {
    assertEquals("another kind of the group", PinState.UNKNOWN, pin("CertificateRequest", "home", "mqtt-1", "cert-manager.io"))
    assertEquals("a group two integrations share", PinState.UNKNOWN, pin("AnalysisRun", "shop", "web-1", "argoproj.io"))
    assertEquals(PinState.CALM, pin("Rollout", "shop", "web", "argoproj.io"))
    assertEquals(PinState.CALM, pin("Application", "argocd", "web", "argoproj.io"))
    assertEquals("off, refused or not read yet", PinState.UNKNOWN, pin("Application", "argocd", "web", "argoproj.io", read = emptySet()))
    assertEquals("what is listed is told all the same", PinState.LOOK, pin("Certificate", "home", "mqtt", "cert-manager.io", read = emptySet()))
    assertEquals(PinState.CALM, pin("Deployment", "home", "immich", read = emptySet()))
  }
}
