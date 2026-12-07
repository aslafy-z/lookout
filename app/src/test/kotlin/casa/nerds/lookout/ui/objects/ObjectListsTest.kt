package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KindName
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.navigation.ObjectKey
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
  fun endpointsAndEntriesPutWhatIsWrongFirstAndKeepTheirOrderOtherwise() {
    val eps = listOf(Endpoint("10.0.0.1", true, "a"), Endpoint("10.0.0.2", false, "b"), Endpoint("10.0.0.3", true, "c"))
    assertEquals(listOf("b", "a", "c"), ObjectLists.endpoints(eps).map { it.pod })
    val entries = listOf(Entry("job-3", ok = true), Entry("job-2", ok = false), Entry("job-1"))
    assertEquals(listOf("job-2", "job-3", "job-1"), ObjectLists.entries(entries).map { it.title })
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
  fun seeAllOfAClaimOrACronJobNamesThemAndOtherListsStayInThePage() {
    assertEquals("uses:pvc/data ns:media ", ObjectLists.entriesQuery(ObjectKey("PersistentVolumeClaim", "media", "data")))
    assertEquals("kind:job of:cronjob/backup ns:media ", ObjectLists.entriesQuery(ObjectKey("CronJob", "media", "backup")))
    assertNull(ObjectLists.entriesQuery(ObjectKey("Ingress", "media", "web")))
    assertNull(ObjectLists.entriesQuery(ObjectKey("Cluster", "db", "pg", "postgresql.cnpg.io")))
  }
}
