package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A workload whose pods machines evict one after the other. */
class EvictionsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** The sentences of the kubelet, as `evictionMessage` writes them. */
  private val disk =
    "The node was low on resource: ephemeral-storage. Threshold quantity: 1Gi, available: 900Mi. Container app was using 12884901888, request is 0, has larger consumption of ephemeral-storage. "

  private fun pod(name: String, made: String, reason: String? = "Evicted", owner: String = "ReplicaSet", message: String? = disk, app: String = "web") =
    KubePod(
      metadata = PodMeta(name = name, namespace = "shop", labels = mapOf("pod-template-hash" to "7d9f"), ownerReferences = listOf(OwnerReference(owner, "$app-7d9f", controller = true)), creationTimestamp = made),
      spec = PodSpec(nodeName = "n1"),
      status = PodStatus(phase = if (reason == null) "Running" else "Failed", reason = reason, message = message),
    )

  private val day = listOf(pod("a", "2026-12-24T03:00:00Z"), pod("b", "2026-12-24T06:00:00Z"), pod("c", "2026-12-24T09:00:00Z"))
  private val runs = pod("d", "2026-12-24T11:00:00Z", reason = null)

  @Test
  fun thePodsMadeInADayAndEvictedCountTheNewestFirst() {
    val old = pod("old", "2026-12-20T03:00:00Z")
    val shut = pod("shut", "2026-12-24T08:00:00Z", reason = "Terminated")
    val job = pod("job", "2026-12-24T08:00:00Z", owner = "Job")
    assertEquals(listOf("c", "b", "a"), Evictions.ofDay(day + old + runs + shut + job, now).map { it.metadata.name })
  }

  @Test
  fun aWorkloadEvictedThreeTimesInADayIsListedThoughAPodRuns() {
    val item = Attention.items(day + runs, emptyList(), now).single() as AttentionItem.EvictedAgain
    assertEquals(AttentionItem.EvictedAgain(WorkloadRef("Deployment", "shop", "web"), 3), item)
    assertEquals(Severity.WARN, item.severity)
    assertEquals(emptyList<AttentionItem>(), Attention.items(day.drop(1) + runs, emptyList(), now))
  }

  @Test
  fun theLinesOfThePodTableAreEnough() {
    val lines = day.map { PodSummary("shop", it.metadata.name, "n1", "Evicted", 0, 1, 0, meta = it.metadata, ended = true).asPod() }
    assertEquals(listOf(3), Evictions.again(lines, now).map { it.count })
  }

  @Test
  fun theCauseIsWhatTheMachineLackedAndWhoUsedIt() {
    assertEquals("The machine was short of disk space · app used 12Gi and asks for none", Evictions.cause(disk)!!.en())
    assertEquals(
      "The machine was short of memory · web used 2Gi and asks for 128Mi",
      Evictions.cause("The node was low on resource: memory. Container web was using 2097152Ki, request is 128Mi, has larger consumption of memory. ")!!.en(),
    )
    assertEquals("The machine was short of memory", Evictions.cause("The node was low on resource: memory. ")!!.en())
    assertEquals("The machine was short of process IDs", Evictions.cause("The node had condition: [PIDPressure]. ")!!.en())
    assertEquals("app went past its limit of 1Gi of disk space", Evictions.cause("Container app exceeded its local ephemeral storage limit \"1Gi\". ")!!.en())
    assertEquals("The pod went past its limit of 1Gi of disk space", Evictions.cause("Pod ephemeral local storage usage exceeds the total limit of containers 1Gi. ")!!.en())
    assertEquals("The volume cache went past its limit of 500Mi", Evictions.cause("Usage of EmptyDir volume \"cache\" exceeds the limit \"500Mi\". ")!!.en())
    assertEquals("words of another kubelet", Evictions.cause("words of another kubelet")!!.en())
    assertNull(Evictions.cause(" "))
  }

  @Test
  fun thePageOfTheWorkloadSaysHowManyAndWhy() {
    val state = ObjectStates.lasting(day + runs, null, emptyList(), now)!!
    assertEquals(PageHealth.WARN, state.health)
    assertEquals("3 pods evicted in a day\nThe machine was short of disk space · app used 12Gi and asks for none", state.problem!!.en())
    assertNull(ObjectStates.lasting(day.take(2) + runs, null, emptyList(), now))
  }
}
