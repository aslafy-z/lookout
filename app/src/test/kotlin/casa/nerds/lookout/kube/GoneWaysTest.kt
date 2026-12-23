package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoneWaysTest {
  private fun pod(name: String, owner: String = "ReplicaSet/web-7d9f8c6b5", namespace: String = "shop", deleting: Boolean = false, phase: String = "Running", made: String = "2026-12-22T09:00:00Z") =
    KubePod(
      PodMeta(name = name, namespace = namespace, creationTimestamp = made, ownerReferences = listOf(OwnerReference(kind = owner.substringBefore('/'), name = owner.substringAfter('/'))), labels = mapOf("pod-template-hash" to "7d9f8c6b5"), deletionTimestamp = "2026-12-22T10:00:00Z".takeIf { deleting }),
      status = PodStatus(phase = phase),
    )

  private val web = WorkloadRef("Deployment", "shop", "web")
  private val before = "2026-12-22T08:00:00Z"

  @Test
  fun theOnePodLeftOfAWorkloadTookItsPlace() {
    val now = pod("web-7d9f8c6b5-new")
    assertEquals(now, GoneWays.replacement(web, "web-7d9f8c6b5-old", before, listOf(now, pod("web-7d9f8c6b5-old"), pod("web-7d9f8c6b5-ends", deleting = true), pod("web-7d9f8c6b5-evicted", phase = "Failed"))))
    assertNull("nothing says which of two did", GoneWays.replacement(web, "web-7d9f8c6b5-old", before, listOf(now, pod("web-7d9f8c6b5-other"))))
    assertNull("a pod of another workload is none", GoneWays.replacement(web, "web-7d9f8c6b5-old", before, listOf(pod("web-7d9f8c6b5-x", namespace = "blog"))))
  }

  @Test
  fun aPodThatWasThereAlreadyTookNoPlace() {
    assertNull("older", GoneWays.replacement(web, "web-7d9f8c6b5-old", before, listOf(pod("web-7d9f8c6b5-new", made = "2026-12-15T08:00:00Z"))))
    assertNull("not known when it was made", GoneWays.replacement(web, "web-7d9f8c6b5-old", null, listOf(pod("web-7d9f8c6b5-new"))))
    assertNull(GoneWays.replacement(WorkloadRef("StatefulSet", "shop", "db"), "db-1", before, listOf(pod("db-0", owner = "StatefulSet/db"))))
  }

  @Test
  fun aPodNeverSeenNamesItsWorkload() {
    val pods = listOf(pod("web-7d9f8c6b5-new"), pod("web-api-0", owner = "StatefulSet/web-api"), pod("lone", owner = "ReplicaSet/lone-7d9f8c6b5", namespace = "blog"))
    assertEquals(web, GoneWays.workload("shop", "web-6c5b4a3f2-old", pods))
    assertEquals("the longest name", WorkloadRef("StatefulSet", "shop", "web-api"), GoneWays.workload("shop", "web-api-3", pods))
    assertNull(GoneWays.workload("shop", "db-0", pods))
    assertNull("another namespace", GoneWays.workload("shop", "lone-7d9f8c6b5-a", pods))
  }

  @Test
  fun aJobOrAReplicaSetNamesItsMaker() {
    val objects = listOf(IndexedObject("CronJob", "shop", "backup"), IndexedObject("Deployment", "shop", "web"), IndexedObject("Deployment", "shop", "backup"))
    assertEquals("CronJob", GoneWays.maker("Job", "shop", "backup-29364000", objects)?.kind)
    assertEquals("web", GoneWays.maker("ReplicaSet", "shop", "web-7d9f8c6b5", objects)?.name)
    assertNull(GoneWays.maker("Job", "shop", "migrate-1", objects))
    assertNull(GoneWays.maker("Job", "blog", "backup-29364000", objects))
    assertNull(GoneWays.maker("ConfigMap", "shop", "web-1", objects))
  }
}
