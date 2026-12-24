package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KindName
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodCondition
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObjectListsTest {

  private fun pod(name: String, state: ContainerState, ready: Boolean) =
    KubePod(PodMeta(name = name, namespace = "media"), status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("app", ready = ready, state = state))))

  private val running = ContainerState(running = StateRunning())

  @Test
  fun podsGoWorstFirstSoTheCapNeverHidesAFailingOne() {
    val pods =
      listOf(
        pod("web-a", running, ready = true),
        pod("web-b", ContainerState(waiting = StateWaiting("CrashLoopBackOff")), ready = false),
        pod("web-c", running, ready = false),
        pod("web-d", running, ready = true),
        pod("web-0", ContainerState(waiting = StateWaiting("ImagePullBackOff")), ready = false),
      )
    assertEquals(listOf("web-0", "web-b", "web-c", "web-a", "web-d"), ObjectLists.pods(pods).map { it.metadata.name })
  }

  @Test
  fun aPodSaysHowItIsThenWhichMachineItIsOn() {
    fun line(p: KubePod, machine: String?) = ObjectLists.line(p.copy(spec = p.spec.copy(nodeName = machine)))
    assertEquals("Running · worker-1", line(pod("web-a", running, ready = true), "worker-1"))
    assertEquals("CrashLoopBackOff · worker-2", line(pod("web-b", ContainerState(waiting = StateWaiting("CrashLoopBackOff")), ready = false), "worker-2"))
    assertEquals("one that no machine has yet", "Pending", line(KubePod(PodMeta(name = "web"), status = PodStatus(phase = "Pending")), null))
  }

  @Test
  fun onlyAPodThatRunsReadyIsAsExpected() {
    fun health(phase: String, condition: PodCondition? = null) = ObjectLists.health(KubePod(PodMeta(name = "web"), status = PodStatus(phase = phase, conditions = listOfNotNull(condition))))
    assertEquals(Health.WARN, health("Pending", PodCondition("PodScheduled", "False", reason = "Unschedulable")))
    assertEquals(Health.PENDING, health("Pending"))
    assertEquals(Health.OK, health("Succeeded"))
    assertEquals(Health.OK, ObjectLists.health(pod("web", running, ready = true)))
    assertEquals(Health.PENDING, ObjectLists.health(pod("web", running, ready = false)))
  }

  @Test
  fun entriesPutWhatIsWrongFirstAndKeepTheirOrderOtherwise() {
    val entries = listOf(Entry("job-3", ok = true), Entry("job-2", ok = false), Entry("look", look = true), Entry("job-1"))
    assertEquals(listOf("job-2", "look", "job-3", "job-1"), ObjectLists.entries(entries).map { it.title })
  }

  @Test
  fun seeAllOfAWorkloadListsInSearchExactlyItsPods() {
    val q = ObjectLists.podsQuery(ObjectKey("Deployment", "media", "web"))
    assertEquals("kind:pod of:deploy/web ns:media ", q)
    val parsed = Search.parse(q)
    assertEquals(KindName("Deployment", "web"), parsed.owner)
    val index =
      listOf(
        IndexedObject("Deployment", "media", "web", uid = "d"),
        IndexedObject("ReplicaSet", "media", "web-1", uid = "r", owners = listOf("d")),
        IndexedObject("Pod", "media", "web-1-a", uid = "p", owners = listOf("r")),
        IndexedObject("Pod", "media", "web-2-b", uid = "q", owners = listOf("other")),
      )
    assertEquals(listOf("web-1-a"), Search.search(index, parsed).map { it.obj.name })
    assertEquals("kind:pod of:ds/node-exporter ns:monitoring ", ObjectLists.podsQuery(ObjectKey("DaemonSet", "monitoring", "node-exporter")))
    assertEquals("kind:pod of:job/backup-1 ns:media ", ObjectLists.podsQuery(ObjectKey("Job", "media", "backup-1")))
  }

  @Test
  fun seeAllOfAServiceListsInSearchThePodsOfItsLabels() {
    val service = Json.parseToJsonElement("""{"spec":{"selector":{"app.kubernetes.io/name":"web","tier":"front"}}}""").jsonObject
    val q = ObjectLists.pickedQuery(ObjectKey("Service", "media", "web"), service)
    assertEquals("kind:pod ns:media app.kubernetes.io/name=web tier=front ", q)
    val labels = mapOf("app.kubernetes.io/name" to "web", "tier" to "front")
    assertEquals(labels, Search.parse(q).labels)
    val index = listOf(IndexedObject("Pod", "media", "web-1", labels, uid = "p"), IndexedObject("Pod", "media", "api-1", labels - "tier", uid = "q"), IndexedObject("Pod", "other", "web-2", labels, uid = "r"))
    assertEquals(listOf("web-1"), Search.search(index, Search.parse(q)).map { it.obj.name })
  }

  @Test
  fun seeAllOfAClaimOrACronJobNamesThemAndOtherListsStayInThePage() {
    assertEquals("uses:pvc/data ns:media ", ObjectLists.entriesQuery(ObjectKey("PersistentVolumeClaim", "media", "data")))
    assertEquals("kind:job of:cronjob/backup ns:media ", ObjectLists.entriesQuery(ObjectKey("CronJob", "media", "backup")))
    assertNull(ObjectLists.entriesQuery(ObjectKey("Ingress", "media", "web")))
    assertNull(ObjectLists.entriesQuery(ObjectKey("Cluster", "db", "pg", "postgresql.cnpg.io")))
  }
}
