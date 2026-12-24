package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.LogQueries
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodEndsTest {
  private fun event(reason: String, message: String, pod: String = "web-7d9f8c6b5-old42", uid: String = "old", at: String = "2026-12-25T00:10:00Z", kind: String = "Pod") =
    KubeEvent(ObjectMeta(name = "$pod.$reason.$at", namespace = "shop", uid = "$pod/$reason/$at"), ObjectReference(kind = kind, name = pod, namespace = "shop", uid = uid), reason = reason, message = message, type = "Normal", lastTimestamp = at)

  private val train = PodMeta(name = "train-0", namespace = "batch", uid = "f3a1")
  private val room = event("Preempted", "Preempted by pod f3a1 on node worker-1")

  private fun said(vararg events: KubeEvent, uid: String? = "old") = PodEnds.of(events.toList(), uid, listOf(train))?.said?.en()

  @Test
  fun aPodThatMadeRoomNamesTheOneThatTookIt() {
    val end = PodEnds.of(listOf(room), "old", listOf(train))
    assertEquals("It made room on worker-1 for train-0, of a higher priority", end?.said?.en())
    assertEquals(train, end?.by)
    assertEquals(Instant.parse("2026-12-25T00:10:00Z"), end?.at)
    val gone = PodEnds.of(listOf(room), "old", emptyList())
    assertEquals("the other one is not known", "It made room on worker-1 for a pod of a higher priority", gone?.said?.en())
    assertNull(gone?.by)
    assertEquals("other words are told as they are", "Preempted by a workload on node worker-1", said(event("Preempted", "Preempted by a workload on node worker-1")))
  }

  @Test
  fun whatThePodWasPutOutForIsSaid() {
    assertEquals("Its machine got a taint that it does not tolerate", said(event("TaintManagerEviction", "Marking for deletion Pod shop/web-7d9f8c6b5-old42")))
    assertEquals("It made room on its machine for a critical pod", said(event("Preempting", "Preempted in order to admit critical pod")))
    assertEquals("The machine was short of memory", said(event("Evicted", "The node was low on resource: memory. ")))
    assertNull("nothing says why", said(event("Killing", "Stopping container web"), event("Scheduled", "Successfully assigned shop/web-7d9f8c6b5-old42 to worker-1")))
  }

  @Test
  fun theLastWordCounts() {
    val marked = event("TaintManagerEviction", "Marking for deletion Pod shop/web-7d9f8c6b5-old42", at = "2026-12-25T00:12:00Z")
    val stays = event("TaintManagerEviction", "Cancelling deletion of Pod shop/web-7d9f8c6b5-old42", at = "2026-12-25T00:13:00Z")
    assertEquals("Its machine got a taint that it does not tolerate", said(room, marked))
    assertNull("its taint went", said(marked, stays))
  }

  @Test
  fun anotherPodOfTheSameNameHasItsOwn() {
    val later = event("Evicted", "The node was low on resource: memory. ", uid = "new", at = "2026-12-25T00:20:00Z")
    assertEquals("It made room on worker-1 for train-0, of a higher priority", said(room, later))
    assertEquals("the page never showed it", "The machine was short of memory", said(room, later, uid = null))
  }

  @Test
  fun aWorkloadHasTheEndsOfItsPodsThatAreGone() {
    val names = Regex(LogQueries.podPattern("Deployment", "web"))
    val there = event("Evicted", "The node was low on resource: memory. ", pod = "web-7d9f8c6b5-here2", uid = "here")
    val other = event("Preempted", "Preempted by pod f3a1 on node worker-1", pod = "web-api-7d9f8c6b5-old42", uid = "other")
    val stays = event("TaintManagerEviction", "Cancelling deletion of Pod shop/web-7d9f8c6b5-old42")
    val killed = event("Killing", "Stopping container web")
    assertEquals(listOf(room), PodEnds.among(listOf(room, there, other, stays, killed), names, setOf("here")))
  }

  @Test
  fun itIsLookedForOnlyWhileThePodThatFollowedIsYoung() {
    val now = Instant.parse("2026-12-25T01:00:00Z")
    fun made(at: String) = KubePod(PodMeta(name = "web", creationTimestamp = at))
    assertTrue(PodEnds.recent(listOf(made("2026-12-20T00:00:00Z"), made("2026-12-25T00:30:00Z")), now))
    assertFalse(PodEnds.recent(listOf(made("2026-12-20T00:00:00Z")), now))
    assertTrue("none took its place", PodEnds.recent(emptyList(), now))
  }

  @Test
  fun theEventNamesThePodInPlaceOfItsUid() {
    assertEquals("Preempted by pod train-0 on node worker-1", PodEnds.named(room, listOf(train)).message)
    assertEquals(room, PodEnds.named(room, emptyList()))
    val killed = event("Killing", "Stopping container web")
    assertEquals(killed, PodEnds.named(killed, listOf(train)))
  }
}
