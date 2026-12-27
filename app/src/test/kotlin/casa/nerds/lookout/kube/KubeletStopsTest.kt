package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the events of a pod tell of a container its kubelet stopped for a probe or for a hook. */
class KubeletStopsTest {
  private val pod =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"web-1","namespace":"shop","uid":"p1"},"spec":{"containers":[{"name":"web"},{"name":"proxy"}]},
        "status":{"phase":"Running","containerStatuses":[
          {"name":"web","restartCount":4,"state":{"waiting":{"reason":"CrashLoopBackOff"}},
           "lastState":{"terminated":{"exitCode":137,"reason":"Error","startedAt":"2026-12-24T10:00:00Z","finishedAt":"2026-12-24T10:02:30Z"}}},
          {"name":"proxy","restartCount":0,"state":{"running":{"startedAt":"2026-12-24T09:00:00Z"}}}]}}""",
    )

  private fun event(reason: String, message: String, at: String, uid: String = "p1") =
    KubeEvent(
      ObjectMeta(name = "$reason-$at", namespace = "shop", uid = "$reason-$at"),
      ObjectReference(kind = "Pod", name = "web-1", namespace = "shop", uid = uid),
      reason,
      message,
      if (reason == "Unhealthy") "Warning" else "Normal",
      lastTimestamp = "2026-12-24T$at",
    )

  private val stopped = event("Killing", "Container web failed liveness probe, will be restarted", "10:02:00Z")

  private fun said(vararg events: KubeEvent): String? = KubeletStops.of(listOf(pod), events.toList())["web-1"]?.en()

  @Test
  fun theProbeThatStoppedTheLastRunIsNamedWithItsAnswer() {
    val answer = event("Unhealthy", "Liveness probe failed: HTTP probe failed with statuscode: 500", "10:02:00Z")
    val ready = event("Unhealthy", "Readiness probe failed: connection refused", "10:02:20Z")
    assertEquals("Stopped by its liveness probe: HTTP probe failed with statuscode: 500", said(ready, answer, stopped))
    assertEquals("without its answer", "Stopped by its liveness probe", said(ready, stopped))
    assertEquals("Stopped by its startup probe", said(event("Killing", "Container web failed startup probe, will be restarted", "10:02:00Z")))
    fun of(container: String) = answer.copy(involvedObject = answer.involvedObject.copy(fieldPath = "spec.containers{$container}"))
    assertEquals("the answer of the other container", "Stopped by its liveness probe", said(of("proxy"), stopped))
    assertEquals("Stopped by its liveness probe: HTTP probe failed with statuscode: 500", said(of("web"), stopped))
  }

  /** The events of a hook that fails 4 s after the start of a run, and the pod whose run [ended] with [code] then. */
  private fun hooked(code: Int, ended: String, waiting: String = """{"reason":"CrashLoopBackOff"}""", container: String = "web", failed: String = "10:00:04Z"): String? {
    val hook =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"web-1","namespace":"shop","uid":"p1"},"spec":{"containers":[{"name":"web"},{"name":"proxy"}]},
          "status":{"phase":"Running","containerStatuses":[
            {"name":"web","restartCount":4,"state":{"waiting":$waiting},"lastState":{"terminated":{"exitCode":$code,"startedAt":"2026-12-24T10:00:00Z","finishedAt":"2026-12-24T$ended"}}},
            {"name":"proxy","restartCount":0,"state":{"running":{"startedAt":"2026-12-24T09:00:00Z"}}}]}}""",
      )
    val event = event("FailedPostStartHook", "PostStartHook failed", failed)
    return KubeletStops.of(listOf(hook), listOf(event.copy(involvedObject = event.involvedObject.copy(fieldPath = "spec.containers{$container}")), event("Killing", "FailedPostStartHook", failed)))["web-1"]?.en()
  }

  @Test
  fun aHookThatFailedIsWhatStoppedItsContainer() {
    assertEquals("Stopped as its postStart hook failed", hooked(0, "10:00:05Z"))
    assertEquals("over in the same second: by the stop, or by itself", "Its postStart hook failed", hooked(0, "10:00:04Z"))
    assertEquals("an app that ends in error when it is told to stop", "Stopped as its postStart hook failed", hooked(1, "10:00:06Z"))
    assertEquals("a crash takes its hook with it", null, hooked(1, "10:00:04Z"))
    assertEquals("a crash before the kubelet saw the hook fail", null, hooked(1, "10:00:03Z"))
    assertEquals("of the other container", null, hooked(0, "10:00:05Z", container = "proxy"))
  }

  @Test
  fun nowNamesWhatStoppedTheContainerOfAFailingWorkload() {
    val answer = event("Unhealthy", "Liveness probe failed: HTTP probe failed with statuscode: 500", "10:02:00Z")
    val noise =
      listOf(
        event("Pulled", "Container image already present", "10:02:31Z"),
        event("Unhealthy", "Readiness probe failed: connection refused", "10:02:20Z"),
        event("Killing", "Stopping container web", "10:02:00Z"),
        event("Unhealthy", "Liveness probe failed: once, and nothing was stopped", "10:02:00Z", uid = "p2"),
        stopped.copy(involvedObject = ObjectReference(kind = "Node", name = "n1", uid = "n1")),
      )
    assertEquals(emptyMap<String, List<KubeEvent>>(), KubeletStops.byPod(noise))
    val stops = KubeletStops.byPod(noise + answer + stopped)
    assertEquals(mapOf("p1" to listOf(answer, stopped)), stops)
    fun stop(told: Map<String, List<KubeEvent>>) = Attention.items(listOf(pod), emptyList(), Instant.parse("2026-12-24T10:03:00Z"), stops = told).filterIsInstance<AttentionItem.FailingWorkload>().map { it.stop?.en() }
    assertEquals(listOf<String?>("Stopped by its liveness probe: HTTP probe failed with statuscode: 500"), stop(stops))
    assertEquals(listOf<String?>(null), stop(emptyMap()))
  }

  @Test
  fun whatTheHookAnsweredIsRead() {
    fun waiting(says: String) = """{"reason":"PostStartHookError","message":${JsonPrimitive(says)}}"""
    val ran = """Exec lifecycle hook ([sh -c /warm.sh --token s3cr3t]) for Container "web" in Pod "web-1_shop(p1)" failed - error: command 'sh -c /warm.sh --token s3cr3t' exited with 7: , message: "warming\ncurl: (7) Failed to connect to \"cache\"\n""""
    assertEquals("Stopped as its postStart hook failed: curl: (7) Failed to connect to \"cache\"", hooked(0, "10:00:05Z", waiting(ran)))
    val silent = """Exec lifecycle hook ([false]) for Container "web" in Pod "web-1_shop(p1)" failed - error: command 'false' exited with 1: , message: """""
    assertEquals("Stopped as its postStart hook failed: command 'false' exited with 1", hooked(0, "10:00:05Z", waiting(silent)))
    val asked = """HTTP lifecycle hook (/warm) for Container "web" in Pod "web-1_shop(p1)" failed - error: Get "http://10.0.0.5:8080/warm": dial tcp 10.0.0.5:8080: connect: connection refused"""
    assertEquals("Stopped as its postStart hook failed: Get \"http://10.0.0.5:8080/warm\": dial tcp 10.0.0.5:8080: connect: connection refused", hooked(0, "10:00:05Z", waiting(asked)))
  }

  @Test
  fun aRunThatEndedByItselfNamesNoProbe() {
    assertEquals("of a run before", null, said(stopped.copy(lastTimestamp = "2026-12-24T09:58:00Z")))
    assertEquals("of the run after, which it stops now", null, said(stopped.copy(lastTimestamp = "2026-12-24T10:06:00Z")))
    assertEquals("of the other container", null, said(event("Killing", "Container proxy failed liveness probe, will be restarted", "10:02:00Z")))
    assertEquals("of an earlier pod of that name", null, said(event("Killing", "Container web failed liveness probe, will be restarted", "10:02:00Z", uid = "p0")))
    assertEquals("a pod asked to go", null, said(event("Killing", "Stopping container web", "10:02:00Z")))
  }
}
